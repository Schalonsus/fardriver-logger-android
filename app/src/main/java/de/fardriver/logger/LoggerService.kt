package de.fardriver.logger

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONObject
import java.io.File
import java.util.Locale

class LoggerService : Service() {

    companion object {
        const val ACTION_CONNECT = "connect"
        const val ACTION_RECORD = "record"
        const val ACTION_RECORD_STOP = "record_stop"
        const val ACTION_STOP = "stop"
        private const val CH = "logger"
        private const val NID = 1

        @Volatile var instance: LoggerService? = null
        @Volatile var lastSaved: String = ""

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, LoggerService::class.java).setAction(action)
            if (action == ACTION_STOP || action == ACTION_RECORD_STOP) {
                if (instance == null) return
                ctx.startService(i)
            } else ctx.startForegroundService(i)
        }

        fun logsDir(ctx: Context): File =
            File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs").apply { mkdirs() }

        /** Nicht abgeschlossene Aufnahmen (z. B. nach Absturz) in CSV umwandeln. */
        fun recoverOrphans(ctx: Context) {
            val dir = logsDir(ctx)
            val active = instance?.recorder?.tmpFile
            File(dir, ".tmp").listFiles()?.filter { it.name.endsWith(".rec") && it != active }?.forEach {
                try { Recorder.finalize(it, dir) } catch (_: Exception) {}
            }
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private val fd = FardriverDecoder()
    private val bms = JkBmsDecoder()
    private var fdLink: BleLink? = null
    private var bmsLink: BleLink? = null
    @Volatile var recorder: Recorder? = null; private set
    private var wake: PowerManager.WakeLock? = null
    private var lm: LocationManager? = null
    @Volatile private var loc: Location? = null
    @Volatile private var locMs = 0L
    private var lastOpenSent = 0L
    private var lastBmsReq = 0L
    private var fdReadyMs = 0L
    @Volatile var stateJson: String = "{}"; private set
    private var lastNotif = 0L
    private val fdTag = "FD_Fardriver_"
    private val bmsTag = "BMS_JKBMS_"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        thread = HandlerThread("logger").apply { start() }
        h = Handler(thread.looper)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Logger", NotificationManager.IMPORTANCE_LOW))
        goForeground("Starte …")
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fardriver:logger").apply { setReferenceCounted(false); acquire(12 * 3600_000L) }
        connectAll()
        h.post(tick)
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun goForeground(text: String) {
        val n = buildNotif(text)
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (has(Manifest.permission.ACCESS_FINE_LOCATION)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            try { startForeground(NID, n, type) } catch (e: Exception) {
                startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }
        } else startForeground(NID, n)
    }

    private fun buildNotif(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, LoggerService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CH)
        return b.setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(if (recorder != null) "Fardriver Logger – Aufnahme läuft" else "Fardriver Logger – verbunden")
            .setContentText(text).setContentIntent(pi).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Beenden", stop).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RECORD -> h.post { startRecording() }
            ACTION_RECORD_STOP -> h.post { stopRecording() }
            ACTION_STOP -> h.post { stopRecording(); stopSelf() }
            else -> {}
        }
        return START_NOT_STICKY
    }

    private fun connectAll() {
        val p = Prefs(this)
        fd.fallbackCircumferenceM = p.wheelCircumference
        val ffe0 = BleLink.uuid16(0xFFE0)
        p.fdMac.takeIf { it.isNotEmpty() }?.let { mac ->
            fdLink = BleLink(this, "FD", h, ffe0, BleLink.uuid16(0xFFEC), BleLink.uuid16(0xFFEC), { fd.feed(it) }) {
                fdReadyMs = System.currentTimeMillis()
            }.also { it.start(mac) }
        }
        p.bmsMac.takeIf { it.isNotEmpty() }?.let { mac ->
            bmsLink = BleLink(this, "BMS", h, ffe0, BleLink.uuid16(0xFFE1), BleLink.uuid16(0xFFE1), { bms.feed(it) }) {
                bmsLink?.write(JkBmsDecoder.command(JkBmsDecoder.CMD_DEVICE_INFO))
                h.postDelayed({ bmsLink?.write(JkBmsDecoder.command(JkBmsDecoder.CMD_CELL_INFO)); lastBmsReq = System.currentTimeMillis() }, 500)
            }.also { it.start(mac) }
        }
        startGps()
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (!Prefs(this).gps || !has(Manifest.permission.ACCESS_FINE_LOCATION)) return
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try { lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 200L, 0f, locListener, thread.looper) } catch (_: Exception) {}
    }

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) { loc = l; locMs = System.currentTimeMillis() }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    private fun startRecording() {
        if (recorder != null) return
        val p = Prefs(this)
        val meta = JSONObject().apply {
            put("v", 1); put("deviceName", p.fdName.ifEmpty { "Fardriver" }); put("deviceType", "Fardriver")
            put("bmsName", p.bmsName); put("startedMs", System.currentTimeMillis())
            put("app", "FardriverLogger"); put("appVersion", BuildConfig.VERSION_NAME)
            put("sampleIntervalMs", 1000 / p.sampleHz)
        }.toString()
        val r = Recorder(logsDir(this), meta)
        recorder = r
        if (p.rawLog) startRaw(File(logsDir(this), r.baseName + "_roh.fdraw"))
        goForeground("Aufnahme gestartet")
    }

    private fun stopRecording() {
        val r = recorder ?: return
        recorder = null
        stopRaw()
        try { r.finish()?.let { lastSaved = it.name } } catch (e: Exception) { lastSaved = "Fehler: ${e.message}" }
        goForeground("Aufnahme beendet")
    }

    // ---- Diagnose: alle Controller-Pakete roh mitschreiben (Zeit ms, Adresse, 12 Bytes hex) ----
    @Volatile private var rawW: java.io.BufferedWriter? = null
    private var rawT0 = 0L
    private fun startRaw(f: File) {
        try {
            val w = java.io.BufferedWriter(java.io.FileWriter(f), 1 shl 16)
            w.write("#FDRAW1 ms,addr,b0..b11 (hex)\n"); rawT0 = System.currentTimeMillis(); rawW = w
            fd.rawSink = { addr, b ->
                val sb = StringBuilder(48)
                sb.append(System.currentTimeMillis() - rawT0).append(',').append(String.format("%02X", addr)).append(',')
                for (x in b) sb.append(String.format("%02X", x.toInt() and 0xFF))
                sb.append('\n')
                synchronized(this) { try { rawW?.write(sb.toString()) } catch (_: Exception) {} }
            }
        } catch (_: Exception) {}
    }
    private fun stopRaw() {
        fd.rawSink = null
        synchronized(this) { try { rawW?.close() } catch (_: Exception) {}; rawW = null }
    }

    private val values = LinkedHashMap<String, Double>()
    private val tmp = LinkedHashMap<String, Double>()

    private val tick = object : Runnable {
        override fun run() {
            val p = Prefs(this@LoggerService)
            val period = (1000 / p.sampleHz.coerceIn(1, 50)).toLong()
            h.postDelayed(this, period)
            val now = System.currentTimeMillis()
            keepAlive(now)

            values.clear()
            val fdLive = fd.hasLive && now - fd.lastFrameMs < 5000
            val bmsLive = bms.cellFrames > 0 && now - bms.lastCellMs < 15000
            if (fd.hasLive) { tmp.clear(); fd.snapshot(tmp); for ((k, v) in tmp) values[fdTag + k] = v }
            if (bms.cellFrames > 0) { tmp.clear(); bms.snapshot(tmp); for ((k, v) in tmp) values[bmsTag + k] = v }
            val l = loc
            if (l != null) {
                values["gps_lat"] = l.latitude; values["gps_lng"] = l.longitude
                values["gps_speed"] = if (l.hasSpeed()) l.speed * 3.6 else 0.0
                values["gps_alt"] = if (l.hasAltitude()) l.altitude else 0.0
                values["gps_accuracy"] = if (l.hasAccuracy()) l.accuracy.toDouble() else 0.0
            }
            val r = recorder
            if (r != null && (fdLive || bmsLive)) r.add(now, values)
            if (rawW != null && now % 1000 < period) synchronized(this@LoggerService) { try { rawW?.flush() } catch (_: Exception) {} }
            buildState(now, fdLive, bmsLive)
            if (now - lastNotif > 5000) {
                lastNotif = now
                val txt = if (r != null) "${r.rows} Zeilen · ${fmtDur((now - r.startMs) / 1000)}" else
                    "Controller: ${if (fdLive) "Daten" else fdLink?.detail ?: "–"} · BMS: ${if (bmsLive) "Daten" else bmsLink?.detail ?: "–"}"
                getSystemService(NotificationManager::class.java).notify(NID, buildNotif(txt))
            }
        }
    }

    private fun keepAlive(now: Long) {
        val l = fdLink
        if (l != null && l.state == BleLink.State.READY && now - fdReadyMs > 1500) {
            val silent = !fd.hasLive || now - fd.lastFrameMs > 2500
            if (silent && now - lastOpenSent > 3000) {
                l.write(if (fd.frames == 0L) FardriverDecoder.CMD_OPEN else FardriverDecoder.CMD_KEEPALIVE)
                lastOpenSent = now
            }
        }
        val b = bmsLink
        if (b != null && b.state == BleLink.State.READY && now - bms.lastCellMs > 5000 && now - lastBmsReq > 5000) {
            b.write(JkBmsDecoder.command(JkBmsDecoder.CMD_CELL_INFO)); lastBmsReq = now
        }
    }

    private fun fmtDur(s: Long) = String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)

    private fun buildState(now: Long, fdLive: Boolean, bmsLive: Boolean) {
        val o = JSONObject()
        val r = recorder
        o.put("running", true)
        o.put("recording", r != null)
        if (r != null) { o.put("file", r.baseName); o.put("rows", r.rows); o.put("dur", (now - r.startMs) / 1000) }
        o.put("lastSaved", lastSaved)
        fun link(l: BleLink?, live: Boolean, frames: Long, bad: Long) = JSONObject().apply {
            put("configured", l != null)
            put("state", l?.state?.name ?: "NONE"); put("detail", l?.detail ?: ""); put("rssi", l?.rssi ?: 0)
            put("live", live); put("frames", frames); put("bad", bad)
        }
        o.put("fd", link(fdLink, fdLive, fd.frames, fd.badFrames))
        o.put("bms", link(bmsLink, bmsLive, bms.cellFrames, bms.badFrames).apply {
            put("model", bms.model); put("sw", bms.software); put("p32", bms.protocol32S == true)
        })
        val g = JSONObject()
        val l = loc
        g.put("on", lm != null); g.put("fix", l != null && now - locMs < 5000)
        if (l != null) g.put("acc", l.accuracy.toDouble())
        o.put("gps", g)
        val v = JSONObject()
        for ((k, x) in values) if (!x.isNaN() && !x.isInfinite()) v.put(k.removePrefix(fdTag).let { if (k.startsWith(bmsTag)) "bms_" + k.removePrefix(bmsTag) else it }, x)
        o.put("v", v)
        stateJson = o.toString()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        stopRaw()
        try { recorder?.finish()?.let { lastSaved = it.name } } catch (_: Exception) {}
        recorder = null
        fdLink?.stop(); bmsLink?.stop()
        try { lm?.removeUpdates(locListener) } catch (_: Exception) {}
        try { wake?.release() } catch (_: Exception) {}
        h.postDelayed({ thread.quitSafely() }, 500)
        instance = null
        super.onDestroy()
    }
}


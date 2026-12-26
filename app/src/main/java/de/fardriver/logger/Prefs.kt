package de.fardriver.logger

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("fardriver", Context.MODE_PRIVATE)
    var fdMac: String get() = sp.getString("fdMac", "")!!; set(v) = sp.edit().putString("fdMac", v).apply()
    var fdName: String get() = sp.getString("fdName", "")!!; set(v) = sp.edit().putString("fdName", v).apply()
    var bmsMac: String get() = sp.getString("bmsMac", "")!!; set(v) = sp.edit().putString("bmsMac", v).apply()
    var bmsName: String get() = sp.getString("bmsName", "")!!; set(v) = sp.edit().putString("bmsName", v).apply()
    var sampleHz: Int get() = sp.getInt("sampleHz", 10); set(v) = sp.edit().putInt("sampleHz", v).apply()
    var wheelCircumference: Double get() = sp.getFloat("wheelCirc", 0f).toDouble(); set(v) = sp.edit().putFloat("wheelCirc", v.toFloat()).apply()
    var gps: Boolean get() = sp.getBoolean("gps", true); set(v) = sp.edit().putBoolean("gps", v).apply()
    var rawLog: Boolean get() = sp.getBoolean("rawLog", false); set(v) = sp.edit().putBoolean("rawLog", v).apply()
    var keepScreen: Boolean get() = sp.getBoolean("keepScreen", false); set(v) = sp.edit().putBoolean("keepScreen", v).apply()

    fun toJson(): JSONObject = JSONObject().apply {
        put("fdMac", fdMac); put("fdName", fdName); put("bmsMac", bmsMac); put("bmsName", bmsName)
        put("sampleHz", sampleHz); put("wheelCirc", wheelCircumference); put("gps", gps); put("keepScreen", keepScreen); put("rawLog", rawLog)
    }
}

/** BLE-Suche fuer die Geraeteauswahl. */
@SuppressLint("MissingPermission")
class Scanner(private val ctx: Context) {
    private val found = LinkedHashMap<String, JSONObject>()
    @Volatile var scanning = false; private set
    @Volatile var error = ""; private set
    private val main = Handler(Looper.getMainLooper())

    private val cb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: try { r.device.name } catch (_: Exception) { null } ?: ""
            val uuids = r.scanRecord?.serviceUuids?.map { it.uuid.toString().substring(4, 8) } ?: emptyList()
            val lname = name.lowercase()
            val guess = when {
                lname.startsWith("jk") || lname.contains("jk-b") || lname.contains("jk_b") -> "bms"
                lname.contains("fardriver") || lname.startsWith("fd") || lname.contains("yjcan") || lname.contains("controldm") -> "fd"
                uuids.contains("ffe0") -> "?"
                else -> ""
            }
            synchronized(found) {
                found[r.device.address] = JSONObject().apply {
                    put("mac", r.device.address); put("name", name); put("rssi", r.rssi); put("guess", guess)
                    put("uuids", JSONArray(uuids))
                }
            }
        }
        override fun onScanFailed(errorCode: Int) { error = "Suche fehlgeschlagen ($errorCode)"; scanning = false }
    }

    fun start() {
        val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (ad == null || !ad.isEnabled) { error = "Bluetooth ist ausgeschaltet"; return }
        val sc = ad.bluetoothLeScanner ?: run { error = "BLE nicht verfügbar"; return }
        stop()
        synchronized(found) { found.clear() }
        error = ""
        try {
            sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            scanning = true
            main.postDelayed({ stop() }, 12_000)
        } catch (e: Exception) { error = "Suche nicht möglich: ${e.message}" }
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        if (!scanning) return
        scanning = false
        try { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {}
    }

    fun json(): JSONObject = JSONObject().apply {
        put("scanning", scanning); put("error", error)
        val arr = JSONArray()
        synchronized(found) {
            found.values.sortedWith(compareBy({ if (it.optString("guess").isEmpty()) 1 else 0 }, { -it.optInt("rssi") }))
                .filter { it.optString("name").isNotEmpty() || it.optString("guess").isNotEmpty() }
                .forEach { arr.put(it) }
        }
        put("devices", arr)
    }
}

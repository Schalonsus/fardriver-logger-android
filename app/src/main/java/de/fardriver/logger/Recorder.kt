package de.fardriver.logger

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nimmt Messwerte crash-sicher in eine Zwischendatei (*.rec, nur Aenderungen je Zeile) auf und erzeugt
 * beim Beenden eine WLOG1-CSV, die der Log-Viewer und das Overlay-Tool unveraendert lesen koennen.
 */
class Recorder(private val dir: File, private val meta: String) {

    val startMs = System.currentTimeMillis()
    val baseName = "FardriverLog_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startMs))
    val tmpFile = File(File(dir, ".tmp").apply { mkdirs() }, "$baseName.rec")
    private val w = BufferedWriter(FileWriter(tmpFile), 1 shl 16)
    private val last = HashMap<String, String>()
    @Volatile var rows = 0L; private set
    @Volatile var lastRowMs = 0L; private set
    private var lastFlush = 0L

    init {
        w.write("#META$meta\n")
        w.flush()
    }

    @Synchronized
    fun add(nowMs: Long, values: Map<String, Double>) {
        val sb = StringBuilder(256)
        sb.append(nowMs)
        for ((k, v) in values) {
            if (v.isNaN() || v.isInfinite()) continue
            val s = fmt(k, v)
            if (last[k] != s) { last[k] = s; sb.append('\t').append(k).append('=').append(s) }
        }
        sb.append('\n')
        w.write(sb.toString())
        rows++
        lastRowMs = nowMs
        if (nowMs - lastFlush > 1000) { w.flush(); lastFlush = nowMs }
    }

    /** Beendet die Aufnahme und liefert die fertige CSV (oder null, wenn zu kurz). */
    @Synchronized
    fun finish(): File? {
        try { w.flush(); w.close() } catch (_: Exception) {}
        return finalize(tmpFile, dir)
    }

    companion object {
        private val FD_ORDER = listOf(
            "rpm", "speed", "voltage", "current", "power", "phaseA", "phaseC", "motorTemp", "ctrlTemp",
            "throttle", "modulation", "gear", "soc", "brakeActive", "fieldWeakening", "reversing", "xsControl",
            "hasError", "errorCode", "throttleRaw", "throttleV"
        )
        private val BMS_ORDER = listOf(
            "voltage", "current", "power", "soc", "avgTemp", "cellDelta", "remainCap", "totalCap", "minCellV",
            "maxCellV", "mosfetTemp", "chargeFet", "dischargeFet", "cycles", "cellCount", "balancing", "soh",
            "balanceCurrent"
        )
        private val GPS_ORDER = listOf("gps_lat", "gps_lng", "gps_speed", "gps_alt", "gps_accuracy")

        fun fmt(k: String, v: Double): String {
            if (k == "gps_lat" || k == "gps_lng") return String.format(Locale.US, "%.7f", v)
            if (v == Math.rint(v) && Math.abs(v) < 1e12) return v.toLong().toString()
            var s = String.format(Locale.US, "%.4f", v)
            s = s.trimEnd('0').trimEnd('.')
            return if (s == "-0") "0" else s
        }

        private fun rank(k: String): Long {
            // Gruppen: 1 = FD, 2 = FD cfg, 3 = BMS, 4 = BMS Zellen, 5 = BMS Temps, 6 = GPS, 9 = sonstiges
            val p = k.split('_', limit = 3)
            if (k.startsWith("gps_")) return 6_000L + GPS_ORDER.indexOf(k).let { if (it < 0) 99 else it }
            if (p.size == 3 && p[0] == "FD") {
                val n = p[2]
                if (n.startsWith("cfg_")) return 2_000L + n.hashCode().toLong().and(0xFFF)
                return 1_000L + FD_ORDER.indexOf(n).let { if (it < 0) 99 else it }
            }
            if (p.size == 3 && p[0] == "BMS") {
                val n = p[2]
                Regex("^cell(\\d+)$").find(n)?.let { return 4_000L + it.groupValues[1].toLong() }
                Regex("^temp(\\d+)$").find(n)?.let { return 5_000L + it.groupValues[1].toLong() }
                return 3_000L + BMS_ORDER.indexOf(n).let { if (it < 0) 99 else it }
            }
            return 9_000L
        }

        /** Wandelt eine *.rec-Datei in eine WLOG1-CSV um. Loescht die *.rec danach. */
        fun finalize(rec: File, outDir: File): File? {
            var meta = "{}"
            val keys = LinkedHashSet<String>()
            val first = HashMap<String, String>()
            var rows = 0
            BufferedReader(FileReader(rec), 1 shl 16).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("#META")) { meta = line.substring(5); continue }
                    if (line.isEmpty() || line.startsWith("#")) continue
                    val parts = line.split('\t')
                    if (parts[0].toLongOrNull() == null) continue
                    rows++
                    for (i in 1 until parts.size) {
                        val e = parts[i].indexOf('='); if (e <= 0) continue
                        val k = parts[i].substring(0, e)
                        if (keys.add(k)) first[k] = parts[i].substring(e + 1)
                    }
                }
            }
            if (rows < 5 || keys.isEmpty()) { rec.delete(); return null }
            val cols = keys.sortedWith(compareBy({ rank(it) }, { it }))
            val idx = HashMap<String, Int>(); cols.forEachIndexed { i, k -> idx[k] = i }
            val cur = Array(cols.size) { first[cols[it]] ?: "" }
            val out = File(outDir, rec.name.removeSuffix(".rec") + ".csv")
            val tmpOut = File(outDir, out.name + ".part")
            var t0 = -1L
            BufferedWriter(FileWriter(tmpOut), 1 shl 16).use { w ->
                w.write("#WLOG1\n#META$meta\n")
                w.write("timestamp,elapsed_s")
                for (c in cols) { w.write(","); w.write(c) }
                w.write("\n")
                BufferedReader(FileReader(rec), 1 shl 16).use { r ->
                    val sb = StringBuilder(1024)
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty() || line.startsWith("#")) continue
                        val parts = line.split('\t')
                        val ts = parts[0].toLongOrNull() ?: continue
                        if (t0 < 0) t0 = ts
                        for (i in 1 until parts.size) {
                            val e = parts[i].indexOf('='); if (e <= 0) continue
                            val j = idx[parts[i].substring(0, e)] ?: continue
                            cur[j] = parts[i].substring(e + 1)
                        }
                        sb.setLength(0)
                        sb.append(ts).append(',').append(String.format(Locale.US, "%.3f", (ts - t0) / 1000.0))
                        for (v in cur) sb.append(',').append(v)
                        sb.append('\n')
                        w.write(sb.toString())
                    }
                }
            }
            if (out.exists()) out.delete()
            tmpOut.renameTo(out)
            rec.delete()
            return out
        }
    }
}

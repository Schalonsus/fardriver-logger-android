package de.fardriver.logger

/**
 * JK-BMS (JK02-Protokoll, BLE-Characteristic FFE1). Nach syssi/esphome-jk-bms.
 * Antworten beginnen mit 55 AA EB 90, sind >= 300 Byte lang, Pruefsumme = Summe der Bytes 0..298 in Byte 299.
 */
class JkBmsDecoder {

    companion object {
        const val CMD_CELL_INFO = 0x96
        const val CMD_DEVICE_INFO = 0x97
        private val PRE = byteArrayOf(0x55, 0xAA.toByte(), 0xEB.toByte(), 0x90.toByte())
        private const val FRAME = 300

        fun command(cmd: Int): ByteArray {
            val f = ByteArray(20)
            f[0] = 0xAA.toByte(); f[1] = 0x55; f[2] = 0x90.toByte(); f[3] = 0xEB.toByte()
            f[4] = cmd.toByte(); f[5] = 0
            var s = 0
            for (i in 0 until 19) s += f[i].toInt() and 0xFF
            f[19] = s.toByte()
            return f
        }
    }

    private var buf = ByteArray(1024)
    private var n = 0

    @Volatile var protocol32S: Boolean? = null   // null = noch unbekannt (Annahme 24S)
    @Volatile var model = ""; private set
    @Volatile var software = ""; private set
    @Volatile var cellFrames = 0L; private set
    @Volatile var lastCellMs = 0L; private set
    @Volatile var badFrames = 0L; private set

    private var vals: Map<String, Double> = emptyMap()

    @Synchronized
    fun feed(data: ByteArray) {
        val p = indexOf(data, PRE)
        if (p != 0) {
            val end = if (p < 0) data.size else p
            if (n > 0) { append(data, 0, end); tryDecode() }
        }
        if (p < 0) return
        n = 0
        append(data, p, data.size - p)
        tryDecode()
    }

    private fun append(d: ByteArray, off: Int, len: Int) {
        if (n + len > buf.size) { if (n + len > 4096) { n = 0; return }; buf = buf.copyOf(maxOf(buf.size * 2, n + len)) }
        System.arraycopy(d, off, buf, n, len); n += len
    }

    private fun indexOf(d: ByteArray, pat: ByteArray): Int {
        outer@ for (i in 0..d.size - pat.size) {
            for (j in pat.indices) if (d[i + j] != pat[j]) continue@outer
            return i
        }
        return -1
    }

    private fun tryDecode() {
        if (n < FRAME) return
        var s = 0
        for (i in 0 until FRAME - 1) s += buf[i].toInt() and 0xFF
        if ((s and 0xFF) != (buf[FRAME - 1].toInt() and 0xFF)) { badFrames++; n = 0; return }
        when (buf[4].toInt() and 0xFF) {
            0x02 -> decodeCells()
            0x03 -> decodeDevice()
        }
        n = 0
    }

    private fun u8(i: Int) = buf[i].toInt() and 0xFF
    private fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
    private fun s16(i: Int) = u16(i).toShort().toInt()
    private fun u32(i: Int) = (u16(i).toLong()) or (u16(i + 2).toLong() shl 16)
    private fun s32(i: Int) = u32(i).toInt()

    private fun str(off: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in off until off + len) { val c = u8(i); if (c == 0) break; sb.append(c.toChar()) }
        return sb.toString().trim()
    }

    private fun decodeDevice() {
        model = str(6, 16)
        software = str(30, 8)
        val major = software.takeWhile { it.isDigit() }.toIntOrNull()
        if (major != null && major > 0) protocol32S = major >= 11
    }

    private fun temp(raw: Int): Double = if (raw == -2000) -200.0 else raw / 10.0

    private fun decodeCells() {
        val is32 = protocol32S == true
        val o1 = if (is32) 16 else 0
        val o2 = o1 * 2
        val maxCells = if (is32) 32 else 24
        val m = LinkedHashMap<String, Double>()
        // nur die zusammenhaengend belegten Zellen ab Zelle 1
        var count = 0
        while (count < maxCells && u16(6 + count * 2) > 500) count++
        var mn = 100.0; var mx = -100.0
        for (i in 0 until count) { val v = u16(6 + i * 2) / 1000.0; if (v < mn) mn = v; if (v > mx) mx = v }
        val volt = u32(118 + o2) / 1000.0
        val chargeCurrent = s32(126 + o2) / 1000.0
        // Vorzeichen wie das BMS (Laden = positiv), so wie Worthless es loggt. Der Viewer dreht es fuer die Anzeige um.
        val current = chargeCurrent
        val t1 = temp(s16(130 + o2)); val t2 = temp(s16(132 + o2))
        val mos = if (is32) temp(s16(112 + o2)) else temp(s16(134 + o2))
        m["voltage"] = volt
        m["current"] = current
        m["power"] = volt * current
        m["soc"] = u8(141 + o2).toDouble()
        if (count > 0) {
            m["minCellV"] = mn; m["maxCellV"] = mx
            m["cellDelta"] = (mx - mn) * 1000.0
        }
        val temps = arrayListOf(t1, t2)
        if (is32) { temps.add(temp(s16(226 + o2))); temps.add(temp(s16(224 + o2))); temps.add(temp(s16(222 + o2))) }
        val real = temps.filter { it > -100 }
        m["avgTemp"] = if (real.isNotEmpty()) real.average() else -200.0
        m["mosfetTemp"] = mos
        m["remainCap"] = u32(142 + o2) / 1000.0
        m["totalCap"] = u32(146 + o2) / 1000.0
        m["cycles"] = u32(150 + o2).toDouble()
        m["soh"] = u8(158 + o2).toDouble()
        m["chargeFet"] = u8(166 + o2).toDouble()
        m["dischargeFet"] = u8(167 + o2).toDouble()
        m["balancing"] = if (u8(140 + o2) != 0) 1.0 else 0.0
        m["balanceCurrent"] = s16(138 + o2) / 1000.0
        m["cellCount"] = count.toDouble()
        for (i in 0 until count) m["cell${i + 1}"] = u16(6 + i * 2) / 1000.0
        temps.forEachIndexed { i, t -> m["temp${i + 1}"] = t }
        vals = m
        cellFrames++
        lastCellMs = System.currentTimeMillis()
    }

    @Synchronized
    fun snapshot(out: MutableMap<String, Double>) { out.putAll(vals) }
}

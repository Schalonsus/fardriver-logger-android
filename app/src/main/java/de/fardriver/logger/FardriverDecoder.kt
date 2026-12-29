package de.fardriver.logger

import kotlin.math.sqrt

/**
 * Dekodiert den 16-Byte-Statusstrom eines Fardriver-Controllers (BLE-Characteristic FFEC).
 *
 * Paketformat (reverse engineered, siehe jackhumbert/fardriver-controllers):
 *   B0 = 0xAA, B1 = Flags(2 Bit) + Index(6 Bit), B2..B13 = 12 Nutzbytes, B14/B15 = CRC16
 * Der Index wird ueber ADDR_TABLE in eine Speicheradresse uebersetzt. Jede Adresse liefert 6 Woerter.
 */
class FardriverDecoder {

    companion object {
        val ADDR_TABLE = intArrayOf(
            0xE2, 0xE8, 0xEE, 0x00, 0x06, 0x0C, 0x12,
            0xE2, 0xE8, 0xEE, 0x18, 0x1E, 0x24, 0x2A,
            0xE2, 0xE8, 0xEE, 0x30, 0x5D, 0x63, 0x69,
            0xE2, 0xE8, 0xEE, 0x7C, 0x82, 0x88, 0x8E,
            0xE2, 0xE8, 0xEE, 0x94, 0x9A, 0xA0, 0xA6,
            0xE2, 0xE8, 0xEE, 0xAC, 0xB2, 0xB8, 0xBE,
            0xE2, 0xE8, 0xEE, 0xC4, 0xCA, 0xD0,
            0xE2, 0xE8, 0xEE, 0xD6, 0xDC, 0xF4, 0xFA
        )

        fun crc16(d: ByteArray, off: Int, len: Int): Int {
            var crc = 0x7F3C
            for (i in off until off + len) {
                crc = crc xor (d[i].toInt() and 0xFF)
                repeat(8) { crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
            }
            return crc and 0xFFFF
        }

        /** "Alte" 8-Byte-Kommandos (AA cmd ~cmd sub v1 v2 sum ~sum), z. B. Initialisierung/Keepalive. */
        fun rs232Cmd(cmd: Int, sub: Int, v1: Int, v2: Int): ByteArray {
            val b = IntArray(8)
            b[0] = 0xAA; b[1] = cmd and 0xFF; b[2] = cmd.inv() and 0xFF; b[3] = sub and 0xFF
            b[4] = v1 and 0xFF; b[5] = v2 and 0xFF
            b[6] = (b[0] + b[1] + b[2] + b[3] + b[4] + b[5]) and 0xFF
            b[7] = b[6].inv() and 0xFF
            return ByteArray(8) { b[it].toByte() }
        }

        val CMD_OPEN = rs232Cmd(0x13, 0x07, 0x01, 0xF1)
        val CMD_KEEPALIVE = rs232Cmd(0x13, 0x07, 0x5F, 0x5F)
    }

    private val stream = ByteArray(512)
    private var sn = 0
    private val blocks = HashMap<Int, ByteArray>()

    @Volatile var frames = 0L; private set
    @Volatile var badFrames = 0L; private set
    @Volatile var lastFrameMs = 0L; private set
    @Volatile var hasLive = false; private set   // E8 (Spannung/Strom) mindestens einmal empfangen

    /** Fallback-Radumfang (m) und Uebersetzung, falls der Controller keine Radparameter liefert. */
    @Volatile var fallbackCircumferenceM = 0.0

    /** Diagnose: bekommt jedes gueltige Paket (Adresse + 12 Nutzbytes). */
    @Volatile var rawSink: ((Int, ByteArray) -> Unit)? = null

    @Synchronized
    fun feed(data: ByteArray) {
        if (sn + data.size > stream.size) sn = 0
        System.arraycopy(data, 0, stream, sn, data.size)
        sn += data.size
        var i = 0
        while (sn - i >= 16) {
            if ((stream[i].toInt() and 0xFF) != 0xAA) { i++; continue }
            if (checkCrc(i)) {
                handle(i); i += 16
            } else {
                badFrames++; i++
            }
        }
        if (i > 0) { System.arraycopy(stream, i, stream, 0, sn - i); sn -= i }
    }

    private fun checkCrc(o: Int): Boolean {
        val c = crc16(stream, o, 14)
        val lo = c and 0xFF; val hi = (c shr 8) and 0xFF
        val a = stream[o + 14].toInt() and 0xFF; val b = stream[o + 15].toInt() and 0xFF
        return (a == lo && b == hi) || (a == hi && b == lo)
    }

    private fun handle(o: Int) {
        val id = stream[o + 1].toInt() and 0x3F
        if (id >= ADDR_TABLE.size) return
        val addr = ADDR_TABLE[id]
        val blk = blocks.getOrPut(addr) { ByteArray(12) }
        System.arraycopy(stream, o + 2, blk, 0, 12)
        frames++
        lastFrameMs = System.currentTimeMillis()
        if (addr == 0xE8) hasLive = true
        rawSink?.let { try { it(addr, blk.copyOf()) } catch (_: Exception) {} }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun s16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)).toShort().toInt()
    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun phase(b: ByteArray, i: Int): Double {
        val raw = (u8(b, i) shl 16) or (u8(b, i + 1) shl 8) or u8(b, i + 2)
        return 1.953125 * sqrt(raw.toDouble())
    }

    /** Schreibt die aktuellen Werte mit Worthless-kompatiblen Namen in [out]. */
    @Synchronized
    fun snapshot(out: MutableMap<String, Double>) {
        val e2 = blocks[0xE2]; val e8 = blocks[0xE8]; val ee = blocks[0xEE]
        val d6 = blocks[0xD6]; val f4 = blocks[0xF4]; val d0 = blocks[0xD0]
        val a06 = blocks[0x06]; val a12 = blocks[0x12]; val a18 = blocks[0x18]
        val a1e = blocks[0x1E]; val a24 = blocks[0x24]

        var rpm = Double.NaN
        if (e2 != null) {
            val d0b = u8(e2, 0)
            rpm = u16(e2, 6).toDouble()
            out["rpm"] = rpm
            out["gear"] = (((d0b shr 2) and 3) + 1).toDouble()
            out["reversing"] = ((d0b shr 1) and 1).toDouble()
            out["xsControl"] = (d0b and 3).toDouble()
            out["modulation"] = u8(e2, 4) / 128.0
            val err = u8(e2, 2) or ((u8(e2, 3) and 0x7F) shl 8)
            out["brakeActive"] = ((u8(e2, 3) shr 7) and 1).toDouble()
            out["errorCode"] = err.toDouble()
            out["hasError"] = if (err != 0) 1.0 else 0.0
        }
        // Geschwindigkeit: wie die Fardriver-App aus den Radparametern (Adresse 0xD0)
        if (!rpm.isNaN()) {
            var speed = Double.NaN
            if (d0 != null) {
                val ratio = u8(d0, 4); val radius = u8(d0, 5); val width = u8(d0, 7); val rate = u16(d0, 8)
                if (rate > 0 && radius > 0) speed = rpm * 0.00376991136 * (radius * 1270.0 + width * ratio) / rate
            }
            if (speed.isNaN() && fallbackCircumferenceM > 0) speed = rpm * fallbackCircumferenceM * 60.0 / 1000.0
            if (!speed.isNaN()) out["speed"] = speed
        }
        if (e8 != null) {
            val v = s16(e8, 0) / 10.0
            val i = s16(e8, 4) / 4.0
            out["voltage"] = v
            out["current"] = i
            out["power"] = v * i
        }
        // Gas: Spannung am Gasgriff steht in Adresse 0x82 (Wort 0, x 0,01 V). Per Rohdaten-Test bestaetigt
        // (0,86 V zu, 4,04 V voll). Der Controller schickt diese Adresse nur etwa alle 1,5 s.
        val a82 = blocks[0x82]
        if (a82 != null) {
            val raw = u16(a82, 0)
            val thrV = raw * 0.01
            out["throttleRaw"] = raw.toDouble()
            out["throttleV"] = thrV
            if (a06 != null) {
                val lo = u8(a06, 4) / 20.0; val hi = u8(a06, 5) / 20.0
                if (hi - lo > 0.2) out["throttle"] = ((thrV - lo) / (hi - lo) * 100.0).coerceIn(0.0, 100.0)
            }
        }
        if (ee != null) {
            out["phaseA"] = phase(ee, 4)
            out["phaseC"] = phase(ee, 7)
        }
        if (d6 != null) {
            out["ctrlTemp"] = s16(d6, 10).toDouble()
            out["fieldWeakening"] = ((u8(d6, 4) shr 3) and 1).toDouble()
        }
        if (f4 != null) {
            out["motorTemp"] = s16(f4, 0).toDouble()
            out["soc"] = u8(f4, 3).toDouble()
        }
        // Konfiguration (konstant, landet im Viewer unter "Konstante Werte")
        if (a12 != null) {
            out["cfg_polePairs"] = u8(a12, 4).toDouble()
            out["cfg_maxSpeed"] = u16(a12, 6).toDouble()
            out["cfg_ratedPower"] = u16(a12, 8).toDouble()
            out["cfg_ratedVoltage"] = u16(a12, 10) / 10.0
        }
        if (a18 != null) {
            out["cfg_maxLineCurr"] = u16(a18, 2) / 4.0
            out["cfg_battRatedCap"] = u16(a18, 8).toDouble()
        }
        if (a1e != null) out["cfg_lowVolProtect"] = u16(a1e, 2) / 10.0
        if (a24 != null) {
            out["cfg_highVolProtect"] = u16(a24, 2) / 10.0
            out["cfg_maxPhaseCurr"] = u16(a24, 6) / 4.0
        }
    }
}

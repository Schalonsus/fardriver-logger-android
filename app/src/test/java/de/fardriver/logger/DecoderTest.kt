package de.fardriver.logger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DecoderTest {

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Baut ein gueltiges 16-Byte-Fardriver-Paket fuer Paketindex [id]. */
    private fun fdFrame(id: Int, payload: IntArray): ByteArray {
        val b = ByteArray(16)
        b[0] = 0xAA.toByte(); b[1] = (0x80 or id).toByte()
        for (i in 0 until 12) b[2 + i] = payload[i].toByte()
        val c = FardriverDecoder.crc16(b, 0, 14)
        b[14] = (c and 0xFF).toByte(); b[15] = (c shr 8).toByte()
        return b
    }

    private fun le(v: Int) = intArrayOf(v and 0xFF, (v shr 8) and 0xFF)

    @Test fun fardriver() {
        val d = FardriverDecoder()
        // E8 (Index 1): 72.4 V, Gas-roh 600, Strom 50 A (=200/4)
        val e8 = intArrayOf(*le(724), *le(600), *le(200), 0, 0, 0, 0, 0, 0)
        // E2 (Index 0): Gang-Bits = 2 (-> Gang 3), Bremse, Modulation 64, Drehzahl 3000
        val e2 = intArrayOf(0b1000, 0, 0, 0x80, 64, 0, *le(3000), 0, 0, 0, 0)
        // D0 (Index 47): WheelRatio 70, WheelRadius 10, WheelWidth 90, RateRatio 1000
        val d0 = intArrayOf(0, 0, 0, 0, 70, 10, 0, 90, *le(1000), 0, 0)
        // F4 (Index 53): Motor 45 Grad, SOC 77
        val f4 = intArrayOf(*le(45), 0, 77, 0, 0, 0, 0, 0, 0, 0, 0)
        // D6 (Index 51): Regler 38 Grad
        val d6 = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, *le(38))
        // EE (Index 2): Phase A raw 0x010000 -> 1.953125*256 = 500 A
        val ee = intArrayOf(0, 0, 0, 0, 0x01, 0x00, 0x00, 0, 0, 0, 0, 0)
        // zerstueckelt + mit Muell davor einspeisen
        val all = byteArrayOf(0x12, 0xAA.toByte(), 0x00) + fdFrame(1, e8) + fdFrame(0, e2) + fdFrame(47, d0) +
                fdFrame(53, f4) + fdFrame(51, d6) + fdFrame(2, ee)
        var i = 0
        while (i < all.size) { val n = minOf(7, all.size - i); d.feed(all.copyOfRange(i, i + n)); i += n }
        val m = HashMap<String, Double>(); d.snapshot(m)
        assertEquals(6L, d.frames)
        assertEquals(72.4, m["voltage"]!!, 1e-9)
        assertEquals(50.0, m["current"]!!, 1e-9)
        assertEquals(3620.0, m["power"]!!, 1e-6)
        assertEquals(3000.0, m["rpm"]!!, 1e-9)
        assertEquals(3.0, m["gear"]!!, 1e-9)
        assertEquals(1.0, m["brakeActive"]!!, 1e-9)
        assertEquals(0.5, m["modulation"]!!, 1e-9)
        assertEquals(45.0, m["motorTemp"]!!, 1e-9)
        assertEquals(38.0, m["ctrlTemp"]!!, 1e-9)
        assertEquals(77.0, m["soc"]!!, 1e-9)
        assertEquals(500.0, m["phaseA"]!!, 1e-9)
        // 3000 * 0.00376991136 * (12700 + 6300) / 1000 = 214.9 km/h
        assertEquals(214.885, m["speed"]!!, 0.01)
        println("FD: $m")
    }

    /** Echte Pakete aus einem Rohdaten-Test (Gas voll): 0x82 = 4,04 V, 0x06 = Gas-Schwelle 1,0 V .. 3,75 V. */
    @Test fun throttleFrom82() {
        val d = FardriverDecoder()
        fun frame(id: Int, hex: String): ByteArray {
            val b = ByteArray(16); b[0] = 0xAA.toByte(); b[1] = (0x80 or id).toByte()
            val p = hex(hex); for (i in 0 until 12) b[2 + i] = p[i]
            val c = FardriverDecoder.crc16(b, 0, 14); b[14] = (c and 0xFF).toByte(); b[15] = (c shr 8).toByte(); return b
        }
        d.feed(frame(1, "FE0201000A00000068000000"))      // E8
        d.feed(frame(4, "0000090A144B80003100E0C3"))      // 0x06
        d.feed(frame(25, "94017703A08C645000484156"))     // 0x82
        val m = HashMap<String, Double>(); d.snapshot(m)
        assertEquals(4.04, m["throttleV"]!!, 1e-9)
        assertEquals(100.0, m["throttle"]!!, 1e-9)
        d.feed(frame(25, "60017703A08C645000484156"))     // 3,52 V
        m.clear(); d.snapshot(m)
        assertEquals((3.52 - 1.0) / 2.75 * 100.0, m["throttle"]!!, 1e-6)
    }

    @Test fun jkbms() {
        val d = JkBmsDecoder()
        val f = hex("55AAEB90028CFF0C010D010DFF0C010D010DFF0C010D010D010D010DFF0C010D010D010D010D00000000000000000000000000000000FFFF0000000D000000009D0196018C0187018401840183018401850181018301860182018201830185010000000000000000000000000000000000000000000003D000000000000000000000BE00BF00D2000000000000548E0B0100683C0100000000003D04000064007904CA0310000101AA06000000000000000000000000070001000000D50200000000AED63B400000000058AAFDFF0000000100020000ECE64F00000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000CD")
        var i = 0
        while (i < f.size) { val n = minOf(20, f.size - i); d.feed(f.copyOfRange(i, i + n)); i += n }
        val m = HashMap<String, Double>(); d.snapshot(m)
        assertEquals(1L, d.cellFrames)
        assertEquals(16.0, m["cellCount"]!!, 1e-9)
        assertEquals(53.251, m["voltage"]!!, 1e-6)
        assertEquals(84.0, m["soc"]!!, 1e-9)
        assertEquals(19.0, m["temp1"]!!, 1e-9)
        assertEquals(21.0, m["mosfetTemp"]!!, 1e-9)
        assertEquals(68.494, m["remainCap"]!!, 1e-6)
        assertEquals(3.327, m["minCellV"]!!, 1e-9)
        assertEquals(3.329, m["maxCellV"]!!, 1e-9)
        println("JK: $m")
    }

    @Test fun recorder() {
        val dir = File("build/test-out").apply { deleteRecursively(); mkdirs() }
        val r = Recorder(dir, "{\"v\":1}")
        val t0 = 1_780_000_000_000L
        for (k in 0 until 50) {
            val v = LinkedHashMap<String, Double>()
            v["FD_Fardriver_speed"] = k * 1.5; v["FD_Fardriver_voltage"] = 80.0 - k * 0.01
            v["FD_Fardriver_cfg_polePairs"] = 20.0
            if (k > 10) { v["BMS_JKBMS_voltage"] = 79.9; v["BMS_JKBMS_cell2"] = 3.9; v["BMS_JKBMS_cell10"] = 3.91; v["BMS_JKBMS_cell1"] = 3.95 }
            v["gps_lat"] = 48.1 + k * 1e-5; v["gps_lng"] = 11.5
            r.add(t0 + k * 100, v)
        }
        val out = r.finish()!!
        val lines = out.readLines()
        println(lines.take(5).joinToString("\n"))
        assertEquals("#WLOG1", lines[0])
        assertTrue(lines[2].startsWith("timestamp,elapsed_s,FD_Fardriver_speed,FD_Fardriver_voltage,FD_Fardriver_cfg_polePairs,BMS_JKBMS_voltage,BMS_JKBMS_cell1,BMS_JKBMS_cell2,BMS_JKBMS_cell10,gps_lat,gps_lng"))
        assertEquals(53, lines.size)
        // BMS-Werte vor dem ersten Empfang mit dem ersten Wert aufgefuellt
        assertEquals("79.9", lines[3].split(",")[5])
        File("build/test-out/sample-copy.csv").writeText(out.readText())
    }
}

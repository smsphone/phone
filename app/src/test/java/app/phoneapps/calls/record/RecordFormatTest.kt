package app.phoneapps.calls.record

import app.phoneapps.calls.data.REC_ALL
import app.phoneapps.calls.data.REC_BUTTON
import app.phoneapps.calls.data.REC_OFF
import app.phoneapps.calls.data.REC_UNKNOWN
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.ZoneId

/** Запись разговоров: имена файлов, правила «когда сама», сведение сторон. Номера выдуманные. */
class RecordFormatTest {
    private val msk = ZoneId.of("Europe/Moscow")
    private val at = 1_797_961_612_000L // 2026-12-22 20:46:52 MSK

    @Test fun nameRoundTrip() {
        val n = RecordName(at, true, "+70000000001", 73)
        assertEquals("2026-12-22_20-46-52_in_+70000000001_73s.m4a", n.fileName(msk))
        assertEquals(n, RecordName.parse(n.fileName(msk), msk))
        val out = RecordName(at, false, "900", 5)
        assertEquals(out, RecordName.parse(out.fileName(msk), msk))
    }

    @Test fun hiddenNumberAndUnsafeCharacters() {
        assertEquals("2026-12-22_20-46-52_in_hidden_1s.m4a", RecordName(at, true, "", 1).fileName(msk))
        assertEquals("", RecordName.parse("2026-12-22_20-46-52_in_hidden_1s.m4a", msk)!!.number)
        // Номер приходит из сети: путь из него не собрать.
        assertEquals("2026-12-22_20-46-52_out_8000_1s.m4a", RecordName(at, false, "../8 (000)/", 1).fileName(msk))
    }

    @Test fun foreignFilesAreSkipped() {
        for (s in listOf("1797961612000.part", "x.m4a", "2026-13-40_20-46-52_in_900_1s.m4a", "2026-12-22_20-46-52_in_900_1s.m4a.part")) assertNull(s, RecordName.parse(s, msk))
    }

    @Test fun autoRules() {
        for (c in listOf(true, false, null)) {
            assertFalse(RecordRules.auto(REC_OFF, c, false))
            assertFalse(RecordRules.auto(REC_BUTTON, c, false))
            assertTrue(RecordRules.auto(REC_ALL, c, false))
            assertFalse(RecordRules.auto(REC_ALL, c, true))
        }
        assertTrue(RecordRules.auto(REC_UNKNOWN, false, false))
        assertFalse(RecordRules.auto(REC_UNKNOWN, true, false))
        assertFalse("номер ещё не опознан", RecordRules.auto(REC_UNKNOWN, null, false))
    }

    @Test fun mixDoesNotOverflow() {
        val a = shortArrayOf(30_000, -30_000, 100, 7)
        RecordFormat.mix(a, shortArrayOf(30_000, -30_000, -40, 9), 3)
        assertArrayEquals(shortArrayOf(32_767, -32_768, 60, 7), a)
        assertEquals(32_768, RecordFormat.peak(a, 3))
        assertEquals(0, RecordFormat.peak(a, 0))
    }

    @Test fun pipeChunksKeepWholeSamples() {
        // Канал может отдать нечётное число байтов: отсчёты не должны съехать на байт.
        val src = ByteArray(1_001) { it.toByte() }
        val odd = object : InputStream() {
            val s = ByteArrayInputStream(src)
            override fun read() = s.read()
            override fun read(b: ByteArray, off: Int, len: Int) = s.read(b, off, minOf(len, 7))
        }
        val got = java.io.ByteArrayOutputStream(); val buf = ByteArray(64)
        while (true) { val n = Recordings.readEven(odd, buf); if (n == 0) break; assertEquals(0, n % 2); got.write(buf, 0, n) }
        assertArrayEquals(src.copyOf(1_000), got.toByteArray())
    }
}

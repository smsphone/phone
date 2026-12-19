package app.phoneapps.calls

import app.phoneapps.calls.smart.NumPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class NumPlanTest {
    companion object {
        @JvmStatic @BeforeClass fun loadAsset() {
            val f = File("src/main/assets/numplan.bin")
            assertTrue("asset ≤ 2 MB", f.length() in 1..2L * 1024 * 1024)
            val t0 = System.nanoTime()
            f.inputStream().use { NumPlan.load(it) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            println("numplan: ${NumPlan.size} ranges, data ${NumPlan.dataDate}, ${f.length()} bytes, loaded in $ms ms")
            assertTrue("loads in $ms ms", ms < 1500) // JVM, холодный старт; на телефоне меряется отдельно
        }
    }

    @Test fun metadata() {
        assertTrue(NumPlan.size > 100_000)
        assertNotNull(NumPlan.dataDate)
    }

    @Test fun moscowLandline() {
        val a = NumPlan.lookup("+7 495 123-45-67")!!
        assertFalse(a.mobile)
        assertEquals("Москва", a.region)
        val b = NumPlan.lookup("8 (499) 123-45-67")!!
        assertFalse(b.mobile)
        assertEquals("Москва", b.region)
    }

    @Test fun spbLandline() {
        val a = NumPlan.lookup("+78123123456")!!
        assertFalse(a.mobile)
        assertEquals("Санкт-Петербург", a.region)
    }

    @Test fun bigThreeMobile() {
        val mts = NumPlan.lookup("+79160000000")!!
        assertEquals("МТС", mts.operator)
        assertEquals("Москва и Московская область", mts.region)
        assertTrue(mts.mobile)
        assertEquals("МегаФон", NumPlan.lookup("89260000000")?.operator)
        assertEquals("Билайн", NumPlan.lookup("79030000000")?.operator)
        assertEquals("T2 (Tele2)", NumPlan.lookup("9771000000")?.operator)
    }

    @Test fun allFormatsSame() {
        val want = NumPlan.lookup("+7 916 000-00-00")
        for (s in listOf("+79160000000", "89160000000", "79160000000", "9160000000", "8 916 000 00 00", "(916) 000-00-00")) {
            assertEquals(s, want, NumPlan.lookup(s))
        }
    }

    @Test fun freephone() {
        val a = NumPlan.lookup("8 800 555-35-35")
        assertNotNull(a)
        assertFalse(a!!.mobile)
    }

    @Test fun shortForeignAndJunkAreNull() {
        for (s in listOf("", "900", "112", "0611", "+1 212 555 0100", "+380441234567", "+44 20 7946 0958",
            "+7 701 123 45 67", "87011234567", "1234567890", "Sber", "+7916000000", "+791600000000", "9160000000+")) {
            assertNull(s, NumPlan.lookup(s))
        }
    }

    @Test fun national() {
        assertEquals(9160000000L, NumPlan.national("+7 (916) 000-00-00"))
        assertEquals(4951234567L, NumPlan.national("84951234567"))
        assertNull(NumPlan.national("+8 916 000 00 00"))
        assertNull(NumPlan.national("900"))
    }
}

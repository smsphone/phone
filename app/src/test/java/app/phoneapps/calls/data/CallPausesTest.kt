package app.phoneapps.calls.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Номера выдуманные. */
class CallPausesTest {
    @Test fun ownTimeWinsOverCommon() {
        val s = AppSettings(callPause = 3, callPauseBy = mapOf("0000000001" to 8, "0000000002" to 0))
        assertEquals(8, CallPauses.seconds(s, "0000000001"))
        assertEquals("0 — сразу, а не «как у всех»", 0, CallPauses.seconds(s, "0000000002"))
        assertEquals(3, CallPauses.seconds(s, "0000000003"))
        assertEquals(3, CallPauses.seconds(s, ""))
    }

    @Test fun setsAllNumbersOfContact() {
        val by = CallPauses.set(mapOf("9" to 1), listOf("1", "2", ""), 7)
        assertEquals(mapOf("9" to 1, "1" to 7, "2" to 7), by)
        assertEquals(7, CallPauses.own(by, listOf("2")))
        assertEquals(mapOf("9" to 1), CallPauses.set(by, listOf("1", "2"), null))
        assertNull(CallPauses.own(by, listOf("")))
        assertEquals(CallPauses.MAX, CallPauses.set(emptyMap(), listOf("1"), 99)["1"])
    }

    @Test fun storedAsText() {
        val by = mapOf("0000000002" to 0, "0000000001" to 15)
        assertEquals(by, CallPauses.decode(CallPauses.encode(by)))
        assertEquals(emptyMap<String, Int>(), CallPauses.decode(""))
        assertEquals("мусор пропускается", mapOf("1" to 5), CallPauses.decode("1:5,2:99,3,:4,4:x"))
    }
}

package app.phoneapps.calls

import app.phoneapps.calls.data.VcfBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VcfMergeTest {
    private val own = "BEGIN:VCARD\r\nVERSION:2.1\r\nN:;Контакт;;;\r\nTEL;CELL:+7 999 000-11-22\r\nPHOTO;ENCODING=BASE64;JPEG:AAAA\r\n\r\nEND:VCARD\r\n"
    private val wa = "BEGIN:VCARD\r\nVERSION:2.1\r\nN:;Контакт;;;\r\nTEL;CELL:+79990001122\r\nTEL;HOME:+74950000000\r\nEND:VCARD\r\n"

    @Test fun oneCardPerContact() {
        val m = VcfBackup.merge(wa + own)!!
        assertEquals(1, Regex("BEGIN:VCARD").findAll(m).count())
        assertTrue(m.contains("PHOTO"))
        assertTrue(m.contains("+74950000000"))
        assertEquals(2, m.lines().count { it.startsWith("TEL") })
    }

    @Test fun singleUntouched() = assertEquals(own, VcfBackup.merge(own))
}

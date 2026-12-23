package app.phoneapps.calls.smart

import app.phoneapps.calls.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RingRulesTest {
    // 2026-12-14 — понедельник.
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 14 + day, h, m)
    private val night = AppSettings(quietMode = QUIET_SCHEDULE, quietFrom = 23 * 60, quietTo = 7 * 60)

    @Test fun overnightWindow() {
        assertTrue(RingRules.quietNow(night, at(0, 23, 30)))
        assertTrue(RingRules.quietNow(night, at(1, 6, 59)))
        assertFalse(RingRules.quietNow(night, at(1, 7, 0)))
        assertFalse(RingRules.quietNow(night, at(0, 22, 59)))
    }

    @Test fun overnightBelongsToStartDay() {
        // Только пятница (бит 4): ночь с пятницы на субботу тихая, с субботы на воскресенье — нет.
        val fri = night.copy(quietDays = 1 shl 4)
        assertTrue(RingRules.quietNow(fri, at(4, 23, 30)))
        assertTrue(RingRules.quietNow(fri, at(5, 3, 0)))
        assertFalse(RingRules.quietNow(fri, at(5, 23, 30)))
        assertFalse(RingRules.quietNow(fri, at(4, 3, 0)))
    }

    @Test fun dayWindowAndWholeDay() {
        val work = AppSettings(quietMode = QUIET_SCHEDULE, quietFrom = 9 * 60, quietTo = 18 * 60, quietDays = 0b0011111)
        assertTrue(RingRules.quietNow(work, at(2, 12)))
        assertFalse(RingRules.quietNow(work, at(5, 12)))
        assertFalse(RingRules.quietNow(work, at(2, 18)))
        val allDay = AppSettings(quietMode = QUIET_SCHEDULE, quietFrom = 0, quietTo = 0, quietDays = 1 shl 6)
        assertTrue(RingRules.quietNow(allDay, at(6, 15)))
        assertFalse(RingRules.quietNow(allDay, at(0, 15)))
    }

    @Test fun modesOffAndAlways() {
        assertFalse(RingRules.quietNow(AppSettings(), at(0, 3)))
        assertTrue(RingRules.quietNow(AppSettings(quietMode = QUIET_ALWAYS), at(0, 15)))
    }

    @Test fun exceptions() {
        val s = AppSettings(quietMode = QUIET_ALWAYS, quietContacts = true, quietRepeat = true)
        assertFalse(RingRules.quietSilences(s, at(0, 3), isContact = true, repeat = false))
        assertFalse(RingRules.quietSilences(s, at(0, 3), isContact = false, repeat = true))
        assertTrue(RingRules.quietSilences(s, at(0, 3), isContact = false, repeat = false))
        assertTrue(RingRules.quietSilences(s.copy(quietContacts = false), at(0, 3), isContact = true, repeat = false))
    }

    @Test fun alwaysScope() {
        val s = AppSettings(ringAlways = setOf("9990000001"))
        assertTrue(RingRules.always(s, "9990000001", isContact = false, starred = false))
        assertFalse(RingRules.always(s, "9990000002", isContact = true, starred = true))
        assertTrue(RingRules.always(s.copy(alwaysScope = ALWAYS_STARRED), "9990000002", isContact = true, starred = true))
        assertFalse(RingRules.always(s.copy(alwaysScope = ALWAYS_STARRED), "9990000002", isContact = true, starred = false))
        assertTrue(RingRules.always(s.copy(alwaysScope = ALWAYS_ALL_CONTACTS), "9990000002", isContact = true, starred = false))
        assertFalse(RingRules.always(s.copy(alwaysScope = ALWAYS_ALL_CONTACTS), "", isContact = false, starred = false))
    }

    @Test fun blockedByKey() {
        val s = RingRules.block(AppSettings(ringAlways = setOf("9990000001", "9990000002")), "9990000001")
        assertEquals(setOf("9990000001"), s.blocked)
        assertEquals("«всегда со звуком» снимается только с этого номера", setOf("9990000002"), s.ringAlways)
        // Один номер в любой записи; похожий иностранный и скрытый не попадают.
        for (n in listOf("+79990000001", "8 (999) 000-00-01", "79990000001")) assertTrue(n, RingRules.blocked(s, Numbers.key(n)))
        assertFalse(RingRules.blocked(s, Numbers.key("+89990000001")))
        assertFalse(RingRules.blocked(s, Numbers.key("")))
        assertEquals(AppSettings(), RingRules.block(AppSettings(), ""))
    }

    @Test fun blockInput() {
        assertEquals("9990000001", RingRules.blockKey("8 (999) 000-00-01"))
        assertEquals("375290000000", RingRules.blockKey("+375 29 000-00-00"))
        assertEquals("900", RingRules.blockKey("900"))
        for (bad in listOf("", "abc", "12", "*21*79990000001#", "+79990000001,,1")) assertEquals(bad, null, RingRules.blockKey(bad))
        for (n in listOf("+79990000001", "+375290000000", "+12025550123", "900")) assertEquals(n, Numbers.fromKey(Numbers.key(n)))
    }

    @Test fun statusText() {
        assertEquals("Сейчас тихо до 07:00", RingRules.statusText(night, at(0, 23, 30)))
        assertEquals("Тихий режим выключен", RingRules.statusText(AppSettings(), at(0, 12)))
    }
}

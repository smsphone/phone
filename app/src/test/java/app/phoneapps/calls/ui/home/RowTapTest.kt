package app.phoneapps.calls.ui.home

import app.phoneapps.calls.data.*
import org.junit.Assert.assertEquals
import org.junit.Test

class RowTapTest {
    private fun tap(mode: Int, withheld: Boolean = false, risky: Boolean = false, chat: Boolean = false) = rowTap(mode, withheld, risky, chat)

    @Test fun followsSetting() {
        assertEquals(TAP_DETAILS, tap(TAP_DETAILS))
        assertEquals(TAP_CALL, tap(TAP_CALL))
        assertEquals(TAP_SMS, tap(TAP_SMS))
    }

    @Test fun neverCallsRiskyOrWithheld() {
        for (m in TAP_DETAILS..TAP_TELEGRAM) {
            assertEquals(TAP_DETAILS, tap(m, risky = true, chat = true))
            assertEquals(TAP_DETAILS, tap(m, withheld = true, chat = true))
        }
    }

    @Test fun chatNeedsMessenger() {
        assertEquals(TAP_WHATSAPP, tap(TAP_WHATSAPP, chat = true))
        assertEquals(TAP_DETAILS, tap(TAP_WHATSAPP))
        assertEquals(TAP_DETAILS, tap(TAP_TELEGRAM))
    }

    @Test fun entryIdsDefaultToItself() {
        assertEquals(listOf(7L), LogEntry(7, "+79990000000", 0, 0, 1, false).ids)
    }
}

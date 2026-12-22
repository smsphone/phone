package app.phoneapps.calls.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Номера выдуманные. */
class PinsTest {
    private val rows = listOf("Анна" to listOf("1"), "Борис" to listOf("2", "22"), "Вера" to listOf("3"))

    @Test fun orderIsPinOrder() {
        assertEquals(listOf("Вера", "Анна"), Pins.pick(rows, listOf("3", "1")) { it.second }.map { it.first })
        assertTrue(Pins.pick(rows, emptyList()) { it.second }.isEmpty())
        assertTrue("номер удалён из контактов", Pins.pick(rows, listOf("9")) { it.second }.isEmpty())
    }

    @Test fun anyNumberOfContactCounts() {
        assertEquals(listOf("Борис"), Pins.pick(rows, listOf("22")) { it.second }.map { it.first })
        assertTrue(Pins.isPinned(listOf("22"), listOf("2", "22")))
        // Закрепили из журнала по второму номеру, откреплять можно по первому.
        assertEquals(listOf("1"), Pins.toggle(listOf("1", "22"), "2", listOf("2", "22")))
    }

    @Test fun toggle() {
        assertEquals(listOf("1", "2"), Pins.toggle(listOf("1"), "2", listOf("2", "22")))
        assertEquals(emptyList<String>(), Pins.toggle(listOf("1"), "1", emptyList()))
        assertEquals(listOf("1"), Pins.toggle(listOf("1"), "", emptyList()))
        assertFalse(Pins.isPinned(listOf("1"), listOf("")))
    }
}

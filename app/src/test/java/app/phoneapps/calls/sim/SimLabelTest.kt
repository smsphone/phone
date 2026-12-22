package app.phoneapps.calls.sim

import org.junit.Assert.assertEquals
import org.junit.Test

class SimLabelTest {
    @Test fun slotAndName() {
        assertEquals("SIM 1 · МТС", SimLabel.of(0, false, "МТС"))
        assertEquals("eSIM 2 · Tele2", SimLabel.of(1, true, " Tele2 "))
        assertEquals("SIM 3 · МТС", SimLabel.of(2, false, "МТС"))
    }

    @Test fun systemNameIsNotRepeated() {
        assertEquals("SIM 1", SimLabel.of(0, false, "SIM 1"))
        assertEquals("SIM 2", SimLabel.of(1, false, "CARD 2"))
        assertEquals("eSIM 2", SimLabel.of(1, true, ""))
        assertEquals("SIM", SimLabel.of(-1, false, ""))
    }

    @Test fun ownNameStays() = assertEquals("SIM 1 · SIM рабочая", SimLabel.of(0, false, "SIM рабочая"))
}

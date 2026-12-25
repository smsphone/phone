package app.phoneapps.calls.ui

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPauseTest {
    @After fun clear() = CallPause.cancel()

    @Test fun cancelledCallIsNeverDialed() {
        CallPause.start("+70000000001", null, 0, 3)
        val p = CallPause.state.value!!
        CallPause.cancel()
        assertFalse(CallPause.take(p))
        assertNull(CallPause.state.value)
    }

    @Test fun callIsDialedOnce() {
        CallPause.start("+70000000001", null, 0, 3)
        val p = CallPause.state.value!!
        assertTrue(CallPause.take(p))
        assertFalse(CallPause.take(p))
    }

    @Test fun oldCountdownDoesNotDialNewCall() {
        CallPause.start("+70000000001", null, 0, 3)
        val old = CallPause.state.value!!
        CallPause.start("+70000000001", null, 500, 3)
        assertFalse(CallPause.take(old))
        assertTrue(CallPause.take(CallPause.state.value!!))
    }

    @Test fun closingOtherScreenKeepsCountdown() {
        CallPause.start("+70000000001", null, 0, 3, own = true)
        CallPause.leave(own = false)
        assertTrue(CallPause.state.value != null)
        CallPause.leave(own = true)
        assertNull(CallPause.state.value)
    }

    @Test fun secondsAreRoundedUp() {
        assertEquals(3, CallPause.secondsLeft(3000, 0))
        assertEquals(3, CallPause.secondsLeft(3000, 999))
        assertEquals(2, CallPause.secondsLeft(3000, 1000))
        assertEquals(1, CallPause.secondsLeft(3000, 2999))
        assertEquals(0, CallPause.secondsLeft(3000, 3500))
    }
}

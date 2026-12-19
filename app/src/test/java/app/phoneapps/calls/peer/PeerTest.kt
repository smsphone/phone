package app.phoneapps.calls.peer

import app.phoneapps.calls.ui.sharedSourceAllowed
import app.phoneapps.calls.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerTest {
    @Test fun dialableNumbersOnly() {
        assertEquals("+70000000101", Dialable.normalize("+7 (000) 000-01-01"))
        assertEquals("112", Dialable.normalize("112"))
        assertEquals("80000000101", Dialable.normalize("8 000 000 01 01"))
        assertNull(Dialable.normalize("*#06#"))
        assertNull(Dialable.normalize("*100#"))
        assertNull(Dialable.normalize("12"))
        assertNull(Dialable.normalize("+1234567890123456"))
        assertNull(Dialable.normalize("+7000,1"))
        assertNull(Dialable.normalize("tel:+70000000101"))
        assertNull(Dialable.normalize("++70000000101"))
        assertNull(Dialable.normalize(""))
        assertNull(Dialable.normalize(null))
    }

    @Test fun emergencyNumbersKnown() {
        assertTrue(Dialable.knownEmergency("112"))
        assertTrue(Dialable.knownEmergency("+112"))
        assertTrue(Dialable.knownEmergency("911"))
        assertFalse(Dialable.knownEmergency("+70000000101"))
        assertFalse(Dialable.knownEmergency("1120"))
    }

    @Test fun dialRateLimited() {
        val g = RateGate(30_000)
        assertTrue(g.pass(1_000))
        assertFalse(g.pass(1_001))
        assertFalse(g.pass(30_999))
        assertTrue(g.pass(31_000))
        assertFalse(g.pass(31_000))
        assertTrue(RateGate(30_000).pass(0))
    }

    @Test fun signersFailClosed() {
        assertTrue(Updater.sameSigners(setOf("ab"), setOf("ab")))
        assertFalse(Updater.sameSigners(setOf("ab"), setOf("cd")))
        assertFalse(Updater.sameSigners(setOf("ab"), setOf("ab", "cd")))
        assertFalse(Updater.sameSigners(null, setOf("ab")))
        assertFalse(Updater.sameSigners(setOf("ab"), null))
        assertFalse(Updater.sameSigners(emptySet(), emptySet()))
    }

    @Test fun avatarImportOnlyForeignContent() {
        val own = "app.phoneapps.calls"
        assertTrue(sharedSourceAllowed("content", "com.android.providers.media.documents", own))
        assertFalse(sharedSourceAllowed("file", null, own))
        assertFalse(sharedSourceAllowed("file", "", own))
        assertFalse(sharedSourceAllowed("http", "example.invalid", own))
        assertFalse(sharedSourceAllowed("content", "app.phoneapps.calls.numberinfo", own))
        assertFalse(sharedSourceAllowed("content", "App.PhoneApps.Calls.Dial", own))
        assertFalse(sharedSourceAllowed("content", "10@app.phoneapps.calls.numberinfo", own))
        assertFalse(sharedSourceAllowed("content", "app.phoneapps.calls", own))
        assertTrue(sharedSourceAllowed("content", "app.phoneapps.callsx", own))
        assertFalse(sharedSourceAllowed("content", null, own))
    }
}

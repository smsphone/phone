package app.phoneapps.calls.incall

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardTest {
    private val now = 1_800_000_000_000L

    @Test fun noMarkIsNormal() = assertFalse(CrashGuard.fresh(now, 0))
    @Test fun markFromCallThatJustDied() { assertTrue(CrashGuard.fresh(now, now - 2_000)); assertTrue(CrashGuard.fresh(now, now - CrashGuard.BEAT_MS)) }
    @Test fun oldMarkIsIgnored() = assertFalse(CrashGuard.fresh(now, now - 10 * 60_000))
    @Test fun markFromTheFutureIsIgnored() = assertFalse(CrashGuard.fresh(now, now + 60_000))
}

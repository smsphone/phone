package app.phoneapps.calls.tg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TgCachePolicyTest {
    private val now = 1_800_000_000_000L
    private val day = TgCachePolicy.DAY

    @Test fun answersLiveSevenDays() {
        for (s in listOf(TgStatus.FOUND, TgStatus.NOT_FOUND)) {
            assertTrue(TgCachePolicy.isFresh(TgResult(s, null, null, now - 6 * day), now))
            assertTrue(TgCachePolicy.isFresh(TgResult(s, null, null, now - 7 * day + 1), now))
            assertFalse(TgCachePolicy.isFresh(TgResult(s, null, null, now - 7 * day), now))
        }
    }

    @Test fun errorsRetryAfterAnHour() {
        assertTrue(TgCachePolicy.isFresh(TgResult(TgStatus.ERROR, null, null, now - 59 * 60_000L), now))
        assertFalse(TgCachePolicy.isFresh(TgResult(TgStatus.ERROR, null, null, now - 60 * 60_000L), now))
        assertTrue(TgCachePolicy.isFresh(TgResult(TgStatus.RATE_LIMITED, null, null, now - 14 * 60_000L), now))
        assertFalse(TgCachePolicy.isFresh(TgResult(TgStatus.RATE_LIMITED, null, null, now - 15 * 60_000L), now))
    }

    @Test fun pendingAndUnknownNeverCached() {
        assertFalse(TgCachePolicy.isFresh(TgResult(TgStatus.PENDING, null, null, now), now))
        assertFalse(TgCachePolicy.isFresh(TgResult("WHATEVER", null, null, now), now))
    }

    @Test fun clockMovedBack() {
        assertTrue(TgCachePolicy.isFresh(TgResult(TgStatus.FOUND, null, null, now + 60_000L), now))
        assertFalse(TgCachePolicy.isFresh(TgResult(TgStatus.FOUND, null, null, now + 2 * day), now))
    }

    @Test fun onlyRealAnswersPersisted() {
        assertTrue(TgCachePolicy.persist(TgStatus.FOUND))
        assertTrue(TgCachePolicy.persist(TgStatus.NOT_FOUND))
        assertTrue(TgCachePolicy.persist(TgStatus.ERROR))
        assertFalse(TgCachePolicy.persist(TgStatus.RATE_LIMITED))
        assertFalse(TgCachePolicy.persist(TgStatus.PENDING))
    }
}

class TgRateLimiterTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    @Test fun twentyPerHourSliding() {
        val l = TgRateLimiter()
        repeat(20) { assertTrue(l.tryAcquire(t0 + it * min)) }
        assertFalse(l.tryAcquire(t0 + 20 * min))
        assertEquals(t0 + 60 * min, l.blockedUntil(t0 + 20 * min))
        // Через час после первого запроса освобождается ровно одно место.
        assertTrue(l.tryAcquire(t0 + 60 * min))
        assertFalse(l.tryAcquire(t0 + 60 * min + 1))
        assertEquals(20, l.usedInWindow(t0 + 60 * min + 1))
    }

    @Test fun floodWaitBlocksEverything() {
        val l = TgRateLimiter()
        l.onFloodWait(t0, 300)
        assertFalse(l.tryAcquire(t0 + 299_000))
        assertEquals(t0 + 300_000, l.blockedUntil(t0))
        assertTrue(l.tryAcquire(t0 + 300_000))
    }

    @Test fun floodWaitAtLeastAMinuteAndNeverShortened() {
        val l = TgRateLimiter()
        l.onFloodWait(t0, 3)
        assertEquals(t0 + 60_000, l.floodUntil)
        l.onFloodWait(t0, 600)
        l.onFloodWait(t0 + 1000, 5)
        assertEquals(t0 + 600_000, l.floodUntil)
    }

    @Test fun restoredFromDisk() {
        val l = TgRateLimiter(maxPerWindow = 3)
        l.load(listOf(t0 - 61 * min, t0 - 10 * min, t0 - 5 * min, t0 - min), 0L)
        assertEquals(3, l.usedInWindow(t0))
        assertFalse(l.tryAcquire(t0))
        assertEquals(t0 + 50 * min, l.blockedUntil(t0))
    }

    @Test fun clockJumpsDoNotLockForever() {
        val l = TgRateLimiter(maxPerWindow = 1)
        assertTrue(l.tryAcquire(t0))
        // Часы перевели на сутки назад: старая отметка «из будущего» не держит лимит.
        assertTrue(l.tryAcquire(t0 - TgCachePolicy.DAY))
        l.onFloodWait(t0, 1000)
        // Пауза FLOOD_WAIT, которая «длиннее двух суток» от текущих часов, сбрасывается.
        assertEquals(0L, l.blockedUntil(t0 - 3 * TgCachePolicy.DAY))
    }

    @Test fun reset() {
        val l = TgRateLimiter(maxPerWindow = 1)
        l.tryAcquire(t0); l.onFloodWait(t0, 100)
        l.reset()
        assertTrue(l.tryAcquire(t0))
    }
}

class TgErrorsTest {
    @Test fun classify() {
        assertEquals(TgErrors.Kind.Flood(42), TgErrors.classify(429, "Too Many Requests: retry after 42"))
        assertEquals(TgErrors.Kind.Flood(3600), TgErrors.classify(420, "FLOOD_WAIT_3600"))
        assertEquals(TgErrors.Kind.Flood(60), TgErrors.classify(429, "Too Many Requests"))
        assertEquals(TgErrors.Kind.NotFound, TgErrors.classify(404, "Not Found"))
        assertEquals(TgErrors.Kind.NotFound, TgErrors.classify(400, "PHONE_NOT_OCCUPIED"))
        assertEquals(TgErrors.Kind.NotFound, TgErrors.classify(400, "User not found"))
        assertEquals(TgErrors.Kind.AuthLost, TgErrors.classify(401, "Unauthorized"))
        assertEquals(TgErrors.Kind.AuthLost, TgErrors.classify(400, "SESSION_REVOKED"))
        assertEquals(TgErrors.Kind.Transient, TgErrors.classify(500, "Request aborted"))
        assertEquals(TgErrors.Kind.Transient, TgErrors.classify(400, null))
    }

    @Test fun humanMessages() {
        assertEquals("Неверный код.", TgErrors.human(400, "PHONE_CODE_INVALID"))
        assertEquals("Неверный пароль.", TgErrors.human(400, "PASSWORD_HASH_INVALID"))
        assertEquals("Слишком много попыток. Подождите 3 мин.", TgErrors.human(429, "Too Many Requests: retry after 150"))
        assertEquals("Слишком много попыток. Подождите 30 с.", TgErrors.human(420, "FLOOD_WAIT_30"))
        assertTrue(TgErrors.human(400, "API_ID_INVALID").startsWith("api_id"))
    }
}

class TgTextTest {
    @Test fun joinsAndTrims() {
        assertEquals("Контакт Второй", TgText.displayName(" Контакт ", "Второй"))
        assertEquals("Контакт", TgText.displayName("Контакт", ""))
        assertEquals("Контакт", TgText.displayName("Контакт", null))
        assertNull(TgText.displayName("  ", null))
        assertNull(TgText.displayName(null, null))
    }

    @Test fun stripsBidiAndControls() {
        assertEquals("Сбербанк", TgText.displayName("\u202EСбер\u200Fбанк\u0007", null))
        assertEquals("a b", TgText.displayName("a\n\t b", null))
        // Эмодзи с ZWJ сохраняются.
        assertEquals("Контакт 👩\u200D💻", TgText.displayName("Контакт", "👩\u200D💻"))
    }

    @Test fun capsLengthWithoutBreakingSurrogates() {
        val long = "😀".repeat(100)
        val r = TgText.displayName(long, null)!!
        assertTrue(r.endsWith("…"))
        assertEquals(65, r.codePointCount(0, r.length))
    }

    @Test fun usernames() {
        assertEquals("durov", TgText.username("durov"))
        assertNull(TgText.username("ab"))
        assertNull(TgText.username("bad name"))
        assertNull(TgText.username(null))
    }
}

package app.phoneapps.calls.tg

/** Статусы ответа (те же строки отдаёт ContentProvider). */
object TgStatus {
    const val FOUND = "FOUND"
    const val NOT_FOUND = "NOT_FOUND"
    const val PENDING = "PENDING"
    const val NOT_LOGGED_IN = "NOT_LOGGED_IN"
    const val DISABLED = "DISABLED"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val ERROR = "ERROR"
}

/** Ответ по номеру. [checkedAt] — когда спрашивали Telegram (мс эпохи). */
data class TgResult(val status: String, val name: String?, val username: String?, val checkedAt: Long)

/** Сколько живёт ответ в кеше. Пока он свежий, Telegram по этому номеру повторно не спрашиваем. */
object TgCachePolicy {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    /** Найден / не найден: один запрос на номер раз в 7 дней. */
    const val ANSWER_TTL = 7 * DAY
    /** Ошибка сети или Telegram: повтор не раньше чем через час. */
    const val ERROR_TTL = HOUR
    /** Упёрлись в лимит: ответ «RATE_LIMITED» держится только в памяти, чтобы клиенты не крутили запросы по кругу. */
    const val LIMITED_TTL = 15 * 60_000L

    fun ttl(status: String): Long = when (status) {
        TgStatus.FOUND, TgStatus.NOT_FOUND -> ANSWER_TTL
        TgStatus.ERROR -> ERROR_TTL
        TgStatus.RATE_LIMITED -> LIMITED_TTL
        else -> 0L
    }

    /** Свежий ли ответ. Записи «из будущего» (часы перевели назад больше чем на сутки) считаются устаревшими. */
    fun isFresh(r: TgResult, now: Long): Boolean {
        val age = now - r.checkedAt
        return age >= -DAY && age < ttl(r.status)
    }

    /** Что пишем в SQLite (RATE_LIMITED — только память). */
    fun persist(status: String) = status == TgStatus.FOUND || status == TgStatus.NOT_FOUND || status == TgStatus.ERROR
}

/**
 * Общий лимит сетевых запросов: не больше [maxPerWindow] за скользящее окно [windowMs] (по умолчанию 20 в час)
 * и пауза на всё время FLOOD_WAIT, которое назвал Telegram. Время передаётся снаружи — легко проверить тестами.
 */
class TgRateLimiter(val maxPerWindow: Int = 20, val windowMs: Long = TgCachePolicy.HOUR) {
    private val stamps = ArrayDeque<Long>()
    var floodUntil = 0L
        private set

    @Synchronized fun load(saved: Collection<Long>, floodUntil: Long) {
        stamps.clear(); stamps.addAll(saved.sorted()); this.floodUntil = floodUntil
    }

    /** 0 — можно спрашивать; иначе момент, когда станет можно. */
    @Synchronized fun blockedUntil(now: Long): Long {
        prune(now)
        if (floodUntil > now) return floodUntil
        if (stamps.size >= maxPerWindow) return stamps.first() + windowMs
        return 0L
    }

    /** Занять место под один сетевой запрос. false — лимит, спрашивать нельзя. */
    @Synchronized fun tryAcquire(now: Long): Boolean {
        if (blockedUntil(now) != 0L) return false
        stamps.addLast(now); return true
    }

    /** Telegram ответил FLOOD_WAIT_X: ничего не спрашиваем X секунд (не меньше минуты, не больше двух суток). */
    @Synchronized fun onFloodWait(now: Long, seconds: Long) {
        val s = seconds.coerceIn(60L, 2 * 86_400L)
        floodUntil = maxOf(floodUntil, now + s * 1000L)
    }

    @Synchronized fun usedInWindow(now: Long): Int { prune(now); return stamps.size }
    @Synchronized fun snapshot(): List<Long> = stamps.toList()
    @Synchronized fun reset() { stamps.clear(); floodUntil = 0L }

    private fun prune(now: Long) {
        // Старше окна — выкидываем; «из будущего» больше чем на окно (часы перевели назад) — тоже.
        stamps.removeAll { now - it >= windowMs || it - now > windowMs }
        if (floodUntil - now > 2 * TgCachePolicy.DAY) floodUntil = 0L
    }
}

/** Разбор ошибок TDLib/Telegram. */
object TgErrors {
    sealed interface Kind {
        data object NotFound : Kind
        data class Flood(val seconds: Long) : Kind
        data object AuthLost : Kind
        data object Transient : Kind
    }

    private val FLOOD = Regex("""(?:FLOOD_WAIT_|retry after )(\d+)""", RegexOption.IGNORE_CASE)
    private val NOT_FOUND = setOf("USER_NOT_FOUND", "PHONE_NOT_OCCUPIED", "PHONE_NUMBER_INVALID", "PHONE_NUMBER_BANNED", "USER_DEACTIVATED")
    private val AUTH_LOST = setOf("AUTH_KEY_UNREGISTERED", "SESSION_REVOKED", "SESSION_EXPIRED", "AUTH_KEY_INVALID", "USER_DEACTIVATED_BAN")

    fun classify(code: Int, message: String?): Kind {
        val m = message.orEmpty()
        FLOOD.find(m)?.let { return Kind.Flood(it.groupValues[1].toLongOrNull() ?: 60L) }
        if (code == 429) return Kind.Flood(60L)
        if (code == 401 || AUTH_LOST.any { m.contains(it) }) return Kind.AuthLost
        if (code == 404 || NOT_FOUND.any { m.contains(it) } || m.contains("not found", ignoreCase = true)) return Kind.NotFound
        return Kind.Transient
    }

    /** Понятное сообщение для экрана входа. */
    fun human(code: Int, message: String?): String {
        val m = message.orEmpty()
        FLOOD.find(m)?.let {
            val s = it.groupValues[1].toLongOrNull() ?: 60L
            return "Слишком много попыток. Подождите " + (if (s < 120) "$s с" else "${(s + 59) / 60} мин") + "."
        }
        return when {
            m.contains("API_ID") -> "api_id или api_hash не подходят. Проверьте их на my.telegram.org."
            m.contains("PHONE_NUMBER_INVALID") -> "Неверный номер телефона."
            m.contains("PHONE_NUMBER_BANNED") -> "Этот номер заблокирован в Telegram."
            m.contains("PHONE_CODE_INVALID") || m.contains("CODE_INVALID") -> "Неверный код."
            m.contains("PHONE_CODE_EXPIRED") || m.contains("CODE_EXPIRED") -> "Код устарел. Запросите новый."
            m.contains("PASSWORD_HASH_INVALID") -> "Неверный пароль."
            m.contains("EMAIL_INVALID") -> "Неверный адрес почты."
            code == 429 -> "Слишком много попыток. Подождите."
            m.isBlank() -> "Ошибка Telegram ($code)."
            else -> "Ошибка Telegram: " + m.take(120)
        }
    }
}

/** Очистка того, что пришло из Telegram, перед показом. */
object TgText {
    private const val MAX = 64

    /** Имя «Имя Фамилия» без управляющих символов и знаков смены направления (ими подделывают имена), не длиннее 64 символов. */
    fun displayName(first: String?, last: String?): String? {
        val joined = listOf(first, last).map { clean(it) }.filter { it.isNotEmpty() }.joinToString(" ")
        if (joined.isEmpty()) return null
        if (joined.codePointCount(0, joined.length) <= MAX) return joined
        val end = joined.offsetByCodePoints(0, MAX)
        return joined.substring(0, end).trimEnd() + "…"
    }

    fun username(u: String?): String? = u?.takeIf { USERNAME.matches(it) }

    private val USERNAME = Regex("[A-Za-z][A-Za-z0-9_]{3,31}")

    private fun clean(s: String?): String {
        if (s == null) return ""
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> sb.append(' ')
                Character.getType(cp) == Character.CONTROL.toInt() -> {}
                cp in BIDI -> {}
                cp == 0xFEFF || cp == 0x200B -> {}
                else -> sb.appendCodePoint(cp)
            }
        }
        return sb.toString().replace(Regex(" {2,}"), " ").trim()
    }

    private val BIDI = setOf(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069)
}

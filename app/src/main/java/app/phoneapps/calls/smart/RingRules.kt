package app.phoneapps.calls.smart

import app.phoneapps.calls.data.ALWAYS_ALL_CONTACTS
import app.phoneapps.calls.data.ALWAYS_STARRED
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.QUIET_ALWAYS
import app.phoneapps.calls.data.QUIET_SCHEDULE
import java.time.LocalDateTime

/**
 * Режимы звонка, без Android (проверяется тестами).
 *
 * Порядок правил для входящего:
 * 0. Чёрный список — звонок сбрасывается. Только номера, которые человек добавил сам.
 * 1. «Всегда со звуком» (отмеченный номер, избранный или любой контакт — как выбрано) — звонит всегда:
 *    и в тихом режиме, и на беззвучном телефоне, и в «Не беспокоить» (тогда звук играет само приложение).
 * 2. «Звонить без звука» у номера, защита (похожие на банк, скрытые, спам), «незнакомые — без звука».
 * 3. Тихий режим для всех (всегда или по расписанию), кроме исключений: контакты, повторный звонок.
 * Правила 1–3 звонок никогда не сбрасывают: «тихий» приходит без звука и виден в «Тихих» и в журнале.
 */
object RingRules {
    /** Повторный звонок с того же номера в течение этого времени звонит и в тихом режиме (если так выбрано). */
    const val REPEAT_MS = 3 * 60_000L

    /** Номер в чёрном списке. У скрытого номера ключа нет — он сюда не попадает. */
    fun blocked(s: AppSettings, key: String): Boolean = key.isNotEmpty() && key in s.blocked

    /** Добавить в чёрный список: «всегда со звуком» с этого номера снимается. */
    fun block(s: AppSettings, key: String): AppSettings =
        if (key.isEmpty()) s else s.copy(blocked = s.blocked + key, ringAlways = s.ringAlways - key)

    /** Ключ номера, введённого для чёрного списка; null — это не номер (пусто, слишком коротко, служебный код). */
    fun blockKey(input: String): String? {
        val n = Numbers.cleanDial(input)
        if (Numbers.isServiceCode(n) || n.any { it == ',' || it == ';' }) return null
        return Numbers.key(n).takeIf { it.length in 3..15 }
    }

    fun always(s: AppSettings, key: String, isContact: Boolean, starred: Boolean): Boolean = when {
        key.isNotEmpty() && key in s.ringAlways -> true
        s.alwaysScope == ALWAYS_ALL_CONTACTS && isContact -> true
        s.alwaysScope >= ALWAYS_STARRED && starred -> true
        else -> false
    }

    /** Действует ли сейчас тихий режим для всех. */
    fun quietNow(s: AppSettings, now: LocalDateTime): Boolean = when (s.quietMode) {
        QUIET_ALWAYS -> true
        QUIET_SCHEDULE -> inSchedule(s.quietFrom, s.quietTo, s.quietDays, now)
        else -> false
    }

    /**
     * Расписание: с from до to (минуты от полуночи), по дням days (бит 0 — понедельник).
     * Через полночь (23:00–07:00) окно относится к дню, в который началось. from == to — весь день.
     */
    fun inSchedule(from: Int, to: Int, days: Int, now: LocalDateTime): Boolean {
        val m = now.hour * 60 + now.minute
        val today = now.dayOfWeek.value - 1
        val yesterday = (today + 6) % 7
        fun on(d: Int) = days and (1 shl d) != 0
        return when {
            from == to -> on(today)
            from < to -> m in from until to && on(today)
            m >= from -> on(today)
            m < to -> on(yesterday)
            else -> false
        }
    }

    /** Звонок глушится тихим режимом? Исключения: контакты и повторный звонок — если включены. */
    fun quietSilences(s: AppSettings, now: LocalDateTime, isContact: Boolean, repeat: Boolean): Boolean =
        quietNow(s, now) && !(s.quietContacts && isContact) && !(s.quietRepeat && repeat)

    /** Подпись для «Тихих». */
    fun quietReason(s: AppSettings): String = if (s.quietMode == QUIET_ALWAYS) "тихий режим" else "тихие часы"

    fun hhmm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

    /** Строка состояния для экрана настроек. */
    fun statusText(s: AppSettings, now: LocalDateTime): String = when (s.quietMode) {
        QUIET_ALWAYS -> "Сейчас тихо: тихий режим включён"
        QUIET_SCHEDULE -> if (quietNow(s, now)) "Сейчас тихо до " + hhmm(s.quietTo) else "Сейчас звонки со звуком; тихо с " + hhmm(s.quietFrom)
        else -> "Тихий режим выключен"
    }
}

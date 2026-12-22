package app.phoneapps.calls.record

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Общее для службы захвата (процесс shell) и приложения; без Android, проверяется обычными тестами. */
object RecordFormat {
    /** Телефонный голос: у VoLTE (AMR-WB) полоса до 7 кГц, 16 кГц хватает. */
    const val RATE = 16_000

    const val SRC_NONE = 0
    /** Обе стороны одним источником (VOICE_CALL). */
    const val SRC_CALL = 1
    /** Обе стороны двумя источниками (VOICE_UPLINK + VOICE_DOWNLINK), сведены вместе. */
    const val SRC_UP_DOWN = 2
    /** Только микрофон: собеседника слышно, лишь если включён динамик. */
    const val SRC_MIC = 3

    /** Тише этого (из 32767) — цифровая тишина: источник открылся, но звука не даёт. */
    const val SILENCE_PEAK = 4

    /** Громкость самого громкого отсчёта. */
    fun peak(pcm: ShortArray, n: Int): Int {
        var m = 0
        for (i in 0 until n) { val v = kotlin.math.abs(pcm[i].toInt()); if (v > m) m = v }
        return m
    }

    /** Сложить две стороны разговора в [a] без переполнения. */
    fun mix(a: ShortArray, b: ShortArray, n: Int) {
        for (i in 0 until n) a[i] = (a[i] + b[i]).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
}

/**
 * Запись одного разговора. Всё о ней — в имени файла, отдельного списка нет: файлы и список не могут разойтись.
 * 2026-12-22_20-46-52_in_+79990000000_73s.m4a; номер скрыт — «hidden».
 */
data class RecordName(val startedAt: Long, val incoming: Boolean, val number: String, val seconds: Int) {
    fun fileName(zone: ZoneId = ZoneId.systemDefault()): String {
        val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(startedAt), zone).format(TIME)
        val n = number.filterIndexed { i, c -> c in '0'..'9' || (c == '+' && i == 0) }.ifEmpty { HIDDEN }
        return "${t}_${if (incoming) "in" else "out"}_${n}_${seconds}s.m4a"
    }

    companion object {
        private const val HIDDEN = "hidden"
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
        private val NAME = Regex("""(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2})_(in|out)_(\+?\d+|hidden)_(\d+)s\.m4a""")

        fun parse(name: String, zone: ZoneId = ZoneId.systemDefault()): RecordName? {
            val (t, dir, num, sec) = NAME.matchEntire(name)?.destructured ?: return null
            val at = runCatching { LocalDateTime.parse(t, TIME).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: return null
            return RecordName(at, dir == "in", if (num == HIDDEN) "" else num, sec.toIntOrNull() ?: return null)
        }
    }
}

/** Когда запись начинается сама. */
object RecordRules {
    /**
     * [contact] — номер есть в контактах; null — ещё не опознан: в режиме «незнакомые» ждём ответа,
     * иначе записали бы и контакт. Конференцию сами не записываем: в ней могут быть и контакты.
     */
    fun auto(mode: Int, contact: Boolean?, conference: Boolean): Boolean = when {
        conference -> false
        mode == app.phoneapps.calls.data.REC_ALL -> true
        mode == app.phoneapps.calls.data.REC_UNKNOWN -> contact == false
        else -> false
    }
}

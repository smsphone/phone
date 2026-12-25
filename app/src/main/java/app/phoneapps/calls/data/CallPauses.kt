package app.phoneapps.calls.data

/**
 * Сколько секунд идёт отсчёт перед звонком: своё время человека (AppSettings.callPauseBy, ключи Numbers.key),
 * иначе общее (AppSettings.callPause). 0 — звонить сразу.
 */
object CallPauses {
    const val MAX = 15

    /** Своё время по любому из номеров контакта; null — как у всех. */
    fun own(by: Map<String, Int>, keys: Collection<String>): Int? = keys.firstNotNullOfOrNull { k -> if (k.isEmpty()) null else by[k] }

    fun seconds(s: AppSettings, key: String): Int = own(s.callPauseBy, listOf(key)) ?: s.callPause

    /** Задать своё время всем номерам контакта; null — вернуть «как у всех». */
    fun set(by: Map<String, Int>, keys: Collection<String>, seconds: Int?): Map<String, Int> {
        val ks = keys.filter { it.isNotEmpty() }.toSet()
        return if (seconds == null) by - ks else by + ks.associateWith { seconds.coerceIn(0, MAX) }
    }

    fun label(seconds: Int) = if (seconds == 0) "сразу" else "$seconds с"

    /** Хранение одной строкой: «ключ:секунды,ключ:секунды». */
    fun encode(by: Map<String, Int>) = by.toSortedMap().entries.joinToString(",") { it.key + ":" + it.value }
    fun decode(text: String): Map<String, Int> = text.split(',').mapNotNull { e ->
        val (k, v) = e.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        val n = v.toIntOrNull()?.takeIf { it in 0..MAX } ?: return@mapNotNull null
        if (k.isEmpty()) null else k to n
    }.toMap()
}

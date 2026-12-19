package app.phoneapps.calls.incall

import android.content.Context

/**
 * «Сброшенные сразу» входящие: звонящий положил трубку, а сеть всё равно довела звонок, и он
 * прозвенел меньше FLASH_MS. Для Android это пропущенный; мы не показываем о нём уведомление
 * и в журнале пишем «Сбросили сразу» серым. Так же выглядят «звонки на один гудок» от мошенников:
 * перезванивать незнакомым на такие не нужно.
 * Хранится только время и ключ номера, в памяти телефона, последние 200 записей.
 */
object FlashCalls {
    const val FLASH_MS = 2500L
    private const val PREFS = "flash_calls"
    private const val MAX = 200

    /**
     * Защита от ложного вызова: телефон начинает звонить на столько позже. Звонок, который звонящий
     * сбросил сразу, сеть снимает ещё до первого звука и вибрации (см. ScreeningService).
     */
    const val RING_DELAY_MS = 700L

    @Volatile private var cache: Map<String, List<Long>>? = null
    // Только в памяти, на секунды: когда входящий прошёл проверку и дошёл ли он до экрана звонка.
    private val screenedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val reachedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun screened(key: String) { screenedAt[key] = System.currentTimeMillis() }
    fun reachedUi(key: String) { reachedAt[key] = System.currentTimeMillis() }

    /** Время проверки, если звонок сбросили ещё до звонка: проверка была недавно, а до экрана звонка он не дошёл. */
    fun droppedBeforeRing(key: String, withinMs: Long = 30_000L): Long? {
        val s = screenedAt[key] ?: return null
        if (System.currentTimeMillis() - s !in 0..withinMs) return null
        val r = reachedAt[key]
        return if (r == null || r < s) s else null
    }

    fun mark(ctx: Context, key: String, at: Long) {
        if (key.isEmpty()) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = p.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it.split(',').mapNotNull(String::toLongOrNull) } }.toMap().toMutableMap()
        all[key] = ((all[key] ?: emptyList()) + at).takeLast(20)
        // Ограничение размера: выбрасываем самые старые номера.
        val keep = all.entries.sortedByDescending { it.value.maxOrNull() ?: 0 }.take(MAX)
        p.edit().clear().apply { for ((k, v) in keep) putString(k, v.joinToString(",")) }.apply()
        cache = keep.associate { it.key to it.value }
    }

    private fun load(ctx: Context): Map<String, List<Long>> = cache ?: ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        .mapNotNull { (k, v) -> (v as? String)?.let { k to it.split(',').mapNotNull(String::toLongOrNull) } }.toMap().also { cache = it }

    /** Был ли такой звонок с этого номера около времени at (запись журнала ставит время начала звонка). */
    fun isFlash(ctx: Context, key: String, at: Long, slackMs: Long = 15_000L): Boolean =
        load(ctx)[key]?.any { kotlin.math.abs(it - at) <= slackMs } == true

    fun recent(ctx: Context, key: String, withinMs: Long = 60_000L): Boolean =
        load(ctx)[key]?.any { System.currentTimeMillis() - it in 0..withinMs } == true
}

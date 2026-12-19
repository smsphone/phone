package app.phoneapps.calls.incall

import android.content.Context

/**
 * Заметка к номеру: пишется во время разговора («Заметка» на экране звонка) и показывается
 * при следующем звонке с этого номера. Только в памяти телефона, никуда не отправляется.
 */
object CallNotes {
    private const val PREFS = "call_notes"
    fun get(ctx: Context, key: String): String =
        if (key.isEmpty()) "" else ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "").orEmpty()
    fun set(ctx: Context, key: String, text: String) {
        if (key.isEmpty()) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (text.isBlank()) p.remove(key) else p.putString(key, text.trim())
        p.apply()
    }
}

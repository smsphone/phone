package app.phoneapps.calls.data

import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Имя человека из Telegram (вход в свой аккаунт, модуль tg). Здесь — тонкая прослойка: экраны и служба
 * звонков знают только её; сам модуль подключается в CallsApp. Нет входа — просто null.
 */
data class TgName(val status: String, val name: String?, val username: String?, val checkedAt: Long)

object TelegramNames {
    /** Ответ из кеша (без сети). На промахе и ask=true модуль ставит поиск в очередь в фоне; ask=false — только кеш. */
    @Volatile var cachedOrRequest: ((digits: String, ask: Boolean) -> TgName?)? = null
    private val _found = MutableSharedFlow<String>(extraBufferCapacity = 32)
    /** Номер (цифры), для которого появился ответ — экраны перечитывают сведения. */
    val found: SharedFlow<String> get() = _found
    fun notifyFound(digits: String) { _found.tryEmit(digits) }

    fun lookup(@Suppress("UNUSED_PARAMETER") ctx: Context, e164Digits: String, ask: Boolean = true): TgName? {
        val d = e164Digits.filter(Char::isDigit)
        if (d.length < 11) return null
        // Демо-сборка: имён из Telegram нет (без входа в Telegram и без сети).
        if (app.phoneapps.calls.BuildConfig.DEMO) return null
        return runCatching { cachedOrRequest?.invoke(d, ask) }.getOrNull()
    }
}

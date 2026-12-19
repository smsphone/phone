package app.phoneapps.calls.peer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import app.phoneapps.calls.BuildConfig

/**
 * «Позвонить с ПК»: «Сообщения» (у них связь с компьютером) просят звонилку набрать номер.
 *
 * call content://app.phoneapps.calls.dial  method "call", arg = номер → Bundle {ok: Boolean, error: String?}
 *
 * Доступ — разрешение NUMBER_INFO (signature) в манифесте и ещё раз проверка подписи звонящего здесь.
 * Набираются только обычные номера (3–15 цифр, можно с «+»): ни USSD, ни MMI-коды (*#…#) с ПК не проходят.
 */
class DialProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return result("нет контекста")
        if (!Peer.callerTrusted(ctx)) return result("чужое приложение")
        if (method != "call") return result("неизвестная команда")
        if (BuildConfig.DEMO) return result("демо-сборка не звонит")
        val number = Dialable.normalize(arg) ?: return result("это не номер телефона")
        return try {
            ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
            result(null)
        } catch (e: SecurityException) {
            result("«Телефон» не может звонить: нет разрешения или он не звонилка по умолчанию")
        } catch (e: Exception) {
            result(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun result(error: String?) = Bundle().apply { putBoolean("ok", error == null); if (error != null) putString("error", error) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/** Номер для звонка с ПК: без пробелов, скобок и дефисов ровно `^\+?\d{3,15}$`, иначе null. */
object Dialable {
    private val NUMBER = Regex("^\\+?\\d{3,15}$")
    fun normalize(raw: String?): String? = raw?.replace(Regex("[\\s()\\-]"), "")?.takeIf { NUMBER.matches(it) }
}

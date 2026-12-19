package app.phoneapps.calls.peer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import app.phoneapps.calls.BuildConfig

/**
 * «Позвонить с ПК»: «Сообщения» (у них связь с компьютером) просят звонилку набрать номер.
 *
 * call content://app.phoneapps.calls.dial  method "call", arg = номер → Bundle {ok: Boolean, error: String?}
 *
 * Доступ — разрешение NUMBER_INFO (signature) в манифесте и ещё раз проверка подписи звонящего здесь.
 * Набираются только обычные номера (3–15 цифр, можно с «+»): ни USSD, ни MMI-коды (*#…#) с ПК не проходят.
 * Экстренные номера с ПК не набираются, и звонков не больше одного за 30 секунд.
 */
class DialProvider : ContentProvider() {
    private companion object {
        /** Время последнего звонка через провайдер — в памяти процесса, этого достаточно. */
        val gate = RateGate(30_000)
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return result("нет контекста")
        if (!Peer.callerTrusted(ctx)) return result("чужое приложение")
        if (method != "call") return result("неизвестная команда")
        if (BuildConfig.DEMO) return result("демо-сборка не звонит")
        val number = Dialable.normalize(arg) ?: return result("это не номер телефона")
        if (emergency(ctx, number)) return result("Экстренные номера с ПК не набираются")
        if (!gate.pass(SystemClock.elapsedRealtime())) return result("Слишком часто: подождите полминуты")
        return try {
            ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
            result(null)
        } catch (e: SecurityException) {
            result("«Телефон» не может звонить: нет разрешения или он не звонилка по умолчанию")
        } catch (e: Exception) {
            result(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Свой список — всегда; системная проверка — если телефон её даёт (без SIM или связи она может бросить исключение). */
    private fun emergency(ctx: android.content.Context, number: String): Boolean {
        if (Dialable.knownEmergency(number)) return true
        return try { ctx.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(number) == true } catch (e: Exception) { false }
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

    /** Общеизвестные экстренные номера: запасная проверка, если системная недоступна. */
    private val EMERGENCY = setOf("112", "911", "999", "000", "110", "118", "119", "101", "102", "103", "104")
    fun knownEmergency(number: String): Boolean = number.removePrefix("+") in EMERGENCY
}

/** Не чаще одного раза за intervalMs; now — монотонное время (elapsedRealtime). */
class RateGate(private val intervalMs: Long) {
    private var last: Long? = null
    @Synchronized fun pass(now: Long): Boolean {
        val l = last
        if (l != null && now - l < intervalMs) return false
        last = now
        return true
    }
}

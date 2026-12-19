package app.phoneapps.calls.peer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.CallerInfo
import kotlinx.coroutines.launch

/**
 * Входящие и пропущенные для компьютера. Сеть и связь с сервером pc-bridge — у «Сообщений»: звонилка только
 * передаёт им событие через их провайдер (content://app.phoneapps.sms.pcevents/call). Не подключено,
 * «Сообщений» нет или подпись чужая — событие молча пропадает.
 */
object CallEvents {
    private const val AUTHORITY = "app.phoneapps.sms.pcevents"
    private val CALL_URI: Uri = Uri.parse("content://$AUTHORITY/call")
    private val STATE_URI: Uri = Uri.parse("content://$AUTHORITY/state")
    private val LOGO = Regex("^(logos|orglogos)/[a-z0-9_.-]+\\.png$")

    /** Звонит сейчас (сведения о номере уже собраны службой разговора). */
    fun ringing(ctx: Context, number: String, info: CallerInfo, silentReason: String?) {
        val app = ctx.applicationContext
        Graph.scope.launch {
            if (!wanted(app, "call")) return@launch
            send(app, values("call", number, System.currentTimeMillis(), info,
                silentReason?.let { "без звука: $it" } ?: info.bank?.let { "известный номер банка" }))
        }
    }

    /**
     * Пропущенный (запись журнала звонков уже отобрана: только новее отправленных). Зовётся из фонового потока
     * приёмника и ждёт ответа «Сообщений». true — событие передано или не нужно (не подключено, выключено,
     * «Сообщений» нет); false — «Сообщения» не приняли его, отправленным не считаем.
     */
    fun missed(ctx: Context, number: String, at: Long, note: String?): Boolean {
        val app = ctx.applicationContext
        if (BuildConfig.DEMO || !Peer.trustedProvider(app, AUTHORITY, Peer.SMS_PKG)) return true
        val want = state(app, "missed") ?: return false
        if (!want) return true
        val info = runCatching { Graph.identify.info(number, askTg = false) }.getOrNull()
        return runCatching { app.contentResolver.insert(CALL_URI, values("missed", number, at, info, note)) }.getOrNull() != null
    }

    /**
     * name — заголовок (имя с банком или цифрами из подписи сети, Telegram или YACB сюда не попадает, см. CallerInfo.title);
     * name_source — откуда он, как в NumberInfoProvider: contact, hidden_contact, bank, network, Telegram, короткое имя справочника.
     * Имя, которое задал звонящий, помечается и в note: «Сообщения» передают на компьютер только name, tag и note.
     */
    private fun values(kind: String, number: String, at: Long, i: CallerInfo?, note: String?) = ContentValues().apply {
        val name = i?.let { it.contactName ?: it.title.takeIf { t -> t != number } }
        put("kind", kind); put("from", number); put("at", at)
        put("note", listOfNotNull(note, i?.nameNote?.takeIf { name != null }).joinToString(" · ").ifEmpty { null })
        put("name", name)
        put("name_source", i?.titleSource?.takeIf { name != null })
        put("tag", when { i?.contactName != null -> "personal"; i?.bank != null -> "bank"; else -> null })
        put("logo", i?.bank?.takeIf { i.contactName == null }?.logo?.takeIf { LOGO.matches(it) })
    }

    /** Подключён ли компьютер в «Сообщениях» и включён ли этот вид событий. null — «Сообщения» не ответили. */
    private fun state(ctx: Context, kind: String): Boolean? = runCatching {
        ctx.contentResolver.query(STATE_URI, null, null, null, null)?.use { c ->
            c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow("linked")) == 1 && c.getInt(c.getColumnIndexOrThrow(kind)) == 1
        }
    }.getOrNull()

    /** То же для звонка «сейчас» (чтобы зря не опознавать номер): не ответили — не шлём. */
    private fun wanted(ctx: Context, kind: String): Boolean =
        !BuildConfig.DEMO && Peer.trustedProvider(ctx, AUTHORITY, Peer.SMS_PKG) && state(ctx, kind) == true

    private fun send(ctx: Context, v: ContentValues) {
        if (!Peer.trustedProvider(ctx, AUTHORITY, Peer.SMS_PKG)) return
        runCatching { ctx.contentResolver.insert(CALL_URI, v) }
    }
}

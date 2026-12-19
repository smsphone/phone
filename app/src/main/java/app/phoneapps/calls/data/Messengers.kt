package app.phoneapps.calls.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.provider.ContactsContract
import android.provider.ContactsContract.Data as D
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WhatsApp и Telegram сами добавляют в контакты телефона свои записи (когда в них включена
 * синхронизация контактов). Мы только читаем эти записи на телефоне: кто есть в мессенджере,
 * и открываем чат или звонок в самом приложении. В сеть ничего не уходит.
 */
enum class Messenger(val pkg: String, val title: String, val chat: String, val call: String?, val video: String?, val alt: List<String> = emptyList()) {
    WHATSAPP("com.whatsapp", "WhatsApp", "vnd.android.cursor.item/vnd.com.whatsapp.profile",
        "vnd.android.cursor.item/vnd.com.whatsapp.voip.call", "vnd.android.cursor.item/vnd.com.whatsapp.video.call"),
    WA_BUSINESS("com.whatsapp.w4b", "WhatsApp Business", "vnd.android.cursor.item/vnd.com.whatsapp.w4b.profile",
        "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call", "vnd.android.cursor.item/vnd.com.whatsapp.w4b.video.call"),
    TELEGRAM("org.telegram.messenger", "Telegram", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile",
        "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call.video",
        // Telegram Beta, web-версия и форки пишут в контакты те же записи, что и обычный Telegram.
        alt = listOf("org.telegram.messenger.web", "org.telegram.messenger.beta", "org.thunderdog.challegram", "com.radolyn.ayugram", "org.zastogram.messenger", "tw.nekomimi.nekogram", "xyz.nextalone.nagram", "org.forkgram.messenger", "org.telegram.plus", "it.octogram.android", "com.exteragram.messenger", "uz.unnarsx.cherrygram")),
}

enum class LinkKind(val title: String) { CHAT("Чат"), CALL("Звонок"), VIDEO("Видео") }

data class MessengerLink(val messenger: Messenger, val kind: LinkKind, val dataId: Long, val mime: String)

object Messengers {
    private val byMime: Map<String, Pair<Messenger, LinkKind>> = buildMap {
        for (m in Messenger.entries) {
            put(m.chat, m to LinkKind.CHAT)
            m.call?.let { put(it, m to LinkKind.CALL) }
            m.video?.let { put(it, m to LinkKind.VIDEO) }
        }
    }

    /** Ссылки мессенджеров по id контакта (для списка — все сразу). */
    suspend fun all(ctx: Context): Map<Long, List<MessengerLink>> = withContext(Dispatchers.IO) {
        // Демо-сборка: мессенджеров у демо-контактов нет.
        if (app.phoneapps.calls.BuildConfig.DEMO) emptyMap() else query(ctx, null)
    }

    suspend fun forContact(ctx: Context, contactId: Long): List<MessengerLink> = withContext(Dispatchers.IO) {
        if (app.phoneapps.calls.BuildConfig.DEMO) emptyList() else query(ctx, contactId)[contactId].orEmpty()
    }

    private fun query(ctx: Context, contactId: Long?): Map<Long, List<MessengerLink>> = runCatching {
        val mimes = byMime.keys.toList()
        val sel = D.MIMETYPE + " IN (" + mimes.joinToString(",") { "?" } + ")" + (if (contactId != null) " AND " + D.CONTACT_ID + "=?" else "")
        val args = (mimes + listOfNotNull(contactId?.toString())).toTypedArray()
        ctx.contentResolver.query(D.CONTENT_URI, arrayOf(D.CONTACT_ID, D._ID, D.MIMETYPE), sel, args, null)?.use { c ->
            val out = HashMap<Long, MutableList<MessengerLink>>()
            while (c.moveToNext()) {
                val (m, k) = byMime[c.getString(2)] ?: continue
                if (!installed(ctx, m)) continue
                out.getOrPut(c.getLong(0)) { mutableListOf() }.add(MessengerLink(m, k, c.getLong(1), c.getString(2)))
            }
            out.mapValues { (_, v) -> v.distinctBy { it.messenger to it.kind }.sortedWith(compareBy({ it.messenger.ordinal }, { it.kind.ordinal })) }
        } ?: emptyMap()
    }.getOrDefault(emptyMap())

    /** Какое из приложений мессенджера стоит на телефоне (у Telegram их бывает несколько: Beta, форки). */
    fun app(ctx: Context, m: Messenger): String? = (if (m == Messenger.TELEGRAM) TG_ORDER else listOf(m.pkg) + m.alt).firstOrNull { p -> runCatching { ctx.packageManager.getPackageInfo(p, 0); true }.getOrDefault(false) }
    fun installed(ctx: Context, m: Messenger) = app(ctx, m) != null

    /** Открыть чат / звонок в мессенджере — через его же запись в контактах. */
    fun open(ctx: Context, l: MessengerLink): Boolean = runCatching {
        // Демо-сборка: настоящий мессенджер не открываем.
        if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return@runCatching true }
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, l.dataId), l.mime)
            .setPackage(app(ctx, l.messenger)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** Порядок выбора Telegram-клиента: официальный Telegram, затем Beta, web-версия и форки в порядке списка. */
    private val TG_ORDER = listOf(Messenger.TELEGRAM.pkg) + Messenger.TELEGRAM.alt

    private val icons = LruCache<String, ImageBitmap>(8)
    /** Значок установленного приложения — настоящий, из самого телефона. */
    fun icon(ctx: Context, m: Messenger): ImageBitmap? = icons.get(m.pkg) ?: runCatching {
        val d: Drawable = ctx.packageManager.getApplicationIcon(app(ctx, m)!!)
        d.toBitmap(96, 96).asImageBitmap()
    }.getOrNull()?.also { icons.put(m.pkg, it) }
}

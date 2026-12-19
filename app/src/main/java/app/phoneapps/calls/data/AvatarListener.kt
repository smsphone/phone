package app.phoneapps.calls.data

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.provider.ContactsContract
import android.provider.ContactsContract.PhoneLookup
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.MessengerIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

/**
 * «Фото из мессенджеров»: когда пишут в WhatsApp, берём из уведомления только аватарку собеседника.
 * Работает, лишь пока включён переключатель в Настройках и дан «Доступ к уведомлениям».
 * Текст сообщений не читается. Из уведомления берутся id чата (JID = номер) и картинка, и только для номеров из контактов.
 * Личный чат со скрытым id (…@lid, номера нет): заголовок уведомления (имя из книги контактов, его ставит WhatsApp)
 * сверяется с именами контактов телефона; фото сохраняется, только если такой контакт ровно один и у него есть номер.
 * Заголовки и имена нигде не сохраняются и не пишутся в журнал.
 */
class AvatarListener : NotificationListenerService() {
    companion object {
        private val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
        /** Telegram: номер виден, только если уведомление само даёт ссылку tel: у собеседника (обычно нет). */
        private val PACKAGES = WHATSAPP + "org.telegram.messenger"
        /** Одну и ту же аватарку проверяем не чаще раза в минуту: в переписке уведомления идут подряд. */
        private const val THROTTLE_MS = 60_000L

        fun component(ctx: Context) = ComponentName(ctx, AvatarListener::class.java)

        fun granted(ctx: Context): Boolean =
            runCatching { ctx.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(ctx)) }.getOrDefault(false)

        /** Экран системы, где дают и отзывают доступ: сразу к нашему пункту (Android 11+), иначе общий список. */
        fun openAccessSettings(ctx: Context) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(ctx).flattenToString())
            val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            for (i in if (Build.VERSION.SDK_INT >= 30) listOf(detail, list) else listOf(list))
                if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }

        /** Переключатель включили — просим систему снова подключить службу (выключенная сама отключается). */
        fun rebind(ctx: Context) { runCatching { requestRebind(component(ctx)) } }
    }

    @Volatile private var settings: AppSettings? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watch: Job? = null
    private val work = Executors.newSingleThreadExecutor()
    private val lastCheck = HashMap<String, Long>()

    override fun onListenerConnected() {
        watch?.cancel()
        watch = scope.launch {
            Graph.settings.flow.collect { s ->
                settings = s
                // Выключено — отключаемся от уведомлений совсем, чтобы не получать их зря.
                if (!s.messengerPhotos) runCatching { requestUnbind() }
            }
        }
    }

    override fun onListenerDisconnected() { watch?.cancel(); watch = null; settings = null }

    override fun onDestroy() { scope.cancel(); work.shutdownNow(); super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (settings?.messengerPhotos != true) return
        val pkg = sbn.packageName
        if (pkg !in PACKAGES) return
        val n = sbn.notification ?: return
        work.execute { runCatching { handle(pkg, n) } }
    }

    private fun handle(pkg: String, n: Notification) {
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        if (ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return
        val wa = pkg in WHATSAPP
        val shortcut = n.shortcutId
        if (wa && MessengerIds.isGroupJid(shortcut)) return
        if (wa && MessengerIds.isLidJid(shortcut)) { byName(ex, n, shortcut!!); return }
        val (phone, icon) = pick(ex, if (wa) MessengerIds.phoneFromJid(shortcut) else null, wa, n) ?: return
        val key = MessengerIds.avatarKey(phone) ?: return
        val now = System.currentTimeMillis()
        synchronized(lastCheck) {
            if (now - (lastCheck[key] ?: 0L) < THROTTLE_MS) return
            lastCheck[key] = now
        }
        // Только люди из контактов (в том числе скрытых): чужие аватарки не собираем.
        val contactId = contactId(phone)
        if (contactId == null && app.phoneapps.calls.data.HiddenContacts.storeOrNull?.find(phone) == null) return
        val bmp = bitmap(icon) ?: return
        store(listOf(key), contactId, bmp)
    }

    /**
     * Личный чат WhatsApp со скрытым id (lid): номера нет ни в ярлыке, ни в уведомлении. Имя собеседника — заголовок
     * уведомления (у WhatsApp это имя из книги контактов). Ровно один контакт с точно таким именем и с номером —
     * фото сохраняется под его номерами; ни одного или несколько — ничего не делаем. Сам lid в номер не превращается.
     */
    private fun byName(ex: Bundle, n: Notification, lid: String) {
        val title = (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: ex.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return
        // Чат с самим собой (заметки себе): это не собеседник.
        val self = selfPerson(ex)
        if (self != null && (self.name?.toString()?.trim() == title || (self.key != null && self.key == lid))) return
        val now = System.currentTimeMillis()
        synchronized(lastCheck) {
            if (now - (lastCheck[lid] ?: 0L) < THROTTLE_MS) return
            lastCheck[lid] = now
        }
        // Картинка — как в чате с номером: значок отправителя последнего сообщения (не самого пользователя), иначе большая картинка.
        val icon = messageSenders(ex).filterNot { p -> self != null && (p == self || (p.key != null && p.key == self.key)) }
            .asReversed().firstOrNull { it.icon != null && MessengerIds.phoneFromPerson(it.key, it.uri, true) == null }?.icon
            ?: n.getLargeIcon() ?: return
        val (contactId, phones) = contactByName(title) ?: return
        val keys = phones.mapNotNull { MessengerIds.avatarKey(it) }.distinct()
        if (keys.isEmpty()) return
        val bmp = bitmap(icon) ?: return
        store(keys, contactId, bmp)
    }

    /** Сохранить фото под номерами контакта и, если включено «Записывать фото в контакт телефона», — в сам контакт (один раз). */
    private fun store(keys: List<String>, contactId: Long?, bmp: Bitmap) {
        var changed = false
        for (k in keys) changed = AvatarStore.save(k, bmp, manual = false) or changed
        val entries = keys.mapNotNull { AvatarStore.entry(it) }
        if (entries.isEmpty()) return
        // Скрытый контакт в книге телефона отсутствует: фото остаётся только в звонилке. Фото, выбранное вручную, не заменяем.
        val owned = entries.firstNotNullOfOrNull { it.sysPhotoId }
        if (contactId != null && settings?.photosToContacts == true && entries.none { it.manual } && (changed || owned == null) &&
            checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            val bytes = AvatarStore.file(keys.first()).readBytes()
            val id = runBlocking { runCatching { ContactsWriter(this@AvatarListener).setPhoto(contactId, bytes, keepForeign = true, ownedPhotoId = owned) }.getOrNull() }
            if (id != null) for (k in keys) AvatarStore.setSysPhotoId(k, id)
        }
    }

    /** Контакт телефона с точно таким отображаемым именем: id и номера. null — таких нет, их несколько или у него нет номера. */
    private fun contactByName(name: String): Pair<Long, List<String>>? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val ids = contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY}=?", arrayOf(name), null)?.use { c ->
                buildSet { while (c.moveToNext()) if (c.getString(1) == name) add(c.getLong(0)) }
            }.orEmpty()
            val id = ids.singleOrNull() ?: return null
            val phones = contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
                buildList { while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { add(it) } }
            }.orEmpty()
            if (phones.isEmpty()) null else id to phones
        }.getOrNull()
    }

    private fun selfPerson(ex: Bundle): Person? =
        if (Build.VERSION.SDK_INT >= 33) ex.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
        else @Suppress("DEPRECATION") ex.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)

    /**
     * Чей номер и какая картинка. Личный чат WhatsApp: номер из JID ярлыка, картинка — значок отправителя последнего
     * сообщения от этого человека, иначе большая картинка уведомления. Без JID — только Person с tel:-ссылкой.
     */
    private fun pick(ex: Bundle, jidPhone: String?, wa: Boolean, n: Notification): Pair<String, Icon>? {
        // Сам пользователь (android.messagingUser) — не собеседник: его аватарку не берём.
        val self = selfPerson(ex)
        val senders = messageSenders(ex).filterNot { p -> self != null && (p == self || (p.key != null && p.key == self.key)) }
        for (p in senders.asReversed()) {
            val icon = p.icon ?: continue
            val pp = MessengerIds.phoneFromPerson(p.key, p.uri, wa)
            if (jidPhone != null) {
                // В личном чате отправитель без номера — тот же собеседник; с другим номером — не он.
                if (pp == null || MessengerIds.sameNumber(pp, jidPhone)) return jidPhone to icon
            } else if (pp != null) return pp to icon
        }
        if (jidPhone != null) return n.getLargeIcon()?.let { jidPhone to it }
        // Без JID: ровно один собеседник с tel: в списке людей уведомления.
        val people = people(ex).mapNotNull { p -> MessengerIds.phoneFromPerson(p.key, p.uri, wa)?.let { it to p } }.distinctBy { MessengerIds.avatarKey(it.first) }
        val (phone, person) = people.singleOrNull() ?: return null
        return (person.icon ?: n.getLargeIcon())?.let { phone to it }
    }

    /** Отправители сообщений MessagingStyle (только Person; текст сообщений не используется). */
    private fun messageSenders(ex: Bundle): List<Person> {
        val arr: Array<out Parcelable>? = if (Build.VERSION.SDK_INT >= 33) ex.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            else @Suppress("DEPRECATION") ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (arr.isNullOrEmpty()) return emptyList()
        @Suppress("UNCHECKED_CAST")
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr as Array<Parcelable>).mapNotNull { it.senderPerson }
    }

    private fun people(ex: Bundle): List<Person> = runCatching {
        if (Build.VERSION.SDK_INT >= 33) ex.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
        else @Suppress("DEPRECATION") ex.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST)
    }.getOrNull().orEmpty()

    private fun contactId(phone: String): Long? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phone)), arrayOf(PhoneLookup._ID), null, null, null)
                ?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }.getOrNull()
    }

    /** Картинка из Icon в обычный (не аппаратный) Bitmap. */
    private fun bitmap(icon: Icon): Bitmap? = runCatching {
        val d = icon.loadDrawable(this) ?: return null
        (d as? BitmapDrawable)?.bitmap?.let { b -> if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b }
            ?: d.toBitmap(d.intrinsicWidth.takeIf { it in 1..1024 } ?: AvatarStore.SIZE, d.intrinsicHeight.takeIf { it in 1..1024 } ?: AvatarStore.SIZE, Bitmap.Config.ARGB_8888)
    }.getOrNull()
}

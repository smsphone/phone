package app.phoneapps.calls.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.Level

/**
 * Сведения о номере для приложения «Сообщения»: название из справочников, имя из Telegram,
 * вывод по базам репутации, оператор и регион. Читать могут только приложения с той же подписью
 * (разрешение уровня signature и сверка SHA-256 сертификатов в Peer.callerTrusted). Обычные контакты здесь не отдаются — у SMS свой доступ к книге.
 * Скрытые контакты (их нет в системной книге) отдаются: name, name_source = "hidden_contact", level = "CONTACT".
 * content://app.phoneapps.calls.numberinfo/number/79990001234
 * content://app.phoneapps.calls.numberinfo/hidden_contacts — номера скрытых контактов (name, number, label)
 */
class NumberInfoProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        // Кроме разрешения в манифесте — ещё раз подпись звонящего: только приложения с тем же ключом.
        if (!app.phoneapps.calls.peer.Peer.callerTrusted(context ?: return MatrixCursor(COLS))) return MatrixCursor(COLS)
        if (uri.pathSegments.firstOrNull() == "hidden_contacts") return hiddenContacts()
        val c = MatrixCursor(COLS)
        val d = uri.lastPathSegment?.filter(Char::isDigit).orEmpty()
        if (d.length < 11 || uri.pathSegments.firstOrNull() != "number") return c
        runCatching {
            val i = Graph.identify.info("+$d", askTg = false)
            if (i.hidden) {
                c.addRow(arrayOf<Any?>(i.contactName, SOURCE_HIDDEN, LEVEL_CONTACT, null, i.plan?.operator, i.plan?.region))
                return c
            }
            if (i.contactName != null) return c
            // Имя из Telegram или YACB с названием банка или цифрами не отдаём: его задал сам владелец номера.
            val tg = i.safeTgName
            val dir = i.safeDbName
            val name = tg ?: dir?.name
            val src = when { tg != null -> "Telegram"; dir != null -> app.phoneapps.calls.smart.CallerInfo.SHORT[dir.source]; else -> null }
            val level = i.verdict?.level?.takeIf { it == Level.SPAM || it == Level.SUSPICIOUS }?.name
            val note = when (i.verdict?.level) {
                Level.SPAM -> "Спам" + (i.db?.rep?.let { r -> ": ${r.neg} жалоб" + (r.category?.let { k -> ", $k" } ?: "") } ?: "")
                Level.SUSPICIOUS -> "Есть жалобы" + (i.db?.rep?.category?.let { k -> ": $k" } ?: "")
                else -> i.plan?.let { p -> p.operator + " · " + p.region }
            }
            c.addRow(arrayOf<Any?>(name, src, level, note, i.plan?.operator, i.plan?.region))
        }
        return c
    }

    /** Номера скрытых контактов (для выбора получателя в «Сообщениях»): name, number, label. */
    private fun hiddenContacts(): Cursor {
        val c = MatrixCursor(CONTACT_COLS)
        runCatching {
            for (h in HiddenContacts.store.list()) for (p in h.draft.phones)
                c.addRow(arrayOf<Any?>(h.name, p.value, ContactLabels.label(LabelKind.PHONE, p.type, p.label)))
        }
        return c
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        val COLS = arrayOf("name", "name_source", "level", "note", "operator", "region")
        val CONTACT_COLS = arrayOf("name", "number", "label")
        /** name_source для скрытого контакта. */
        const val SOURCE_HIDDEN = "hidden_contact"
        /** level «свой контакт»: номер ведёт себя как контакт (не спам, имя в уведомлениях). */
        const val LEVEL_CONTACT = "CONTACT"
        private val BASE: Uri = Uri.parse("content://app.phoneapps.calls.numberinfo/number")

        /** Скрытые контакты изменились: «Сообщения» (наблюдатель на этот адрес) сбросят кеш имён. */
        fun notifyChanged(ctx: Context) { if (app.phoneapps.calls.BuildConfig.DEMO) return; runCatching { ctx.contentResolver.notifyChange(BASE, null) } }
    }
}

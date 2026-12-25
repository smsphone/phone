package app.phoneapps.calls.demo

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import app.phoneapps.calls.data.ContactDraft
import app.phoneapps.calls.data.Labeled
import app.phoneapps.calls.data.LogEntry
import app.phoneapps.calls.data.SilencedCall
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.ContactRef
import app.phoneapps.calls.smart.DbHit
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.smart.Rep
import app.phoneapps.calls.smart.SourceKind
import app.phoneapps.calls.smart.SourceResult
import app.phoneapps.calls.smart.SourceStatus
import app.phoneapps.calls.ui.home.ContactRow
import java.util.concurrent.ConcurrentHashMap

/**
 * Демо-сборка (BuildConfig.DEMO): вместо контактов, журнала звонков и «Тихих» — вымышленные DemoData.
 * Системные хранилища не читаются и не меняются; звонок и SMS показывают «Демо-режим». Имён из Telegram
 * и ссылок мессенджеров в демо нет. Номера проходят через обычное опознавание (реестр нумерации, офлайн-базы),
 * а жалобы на вымышленные номера подставляются отсюда.
 */
object DemoMode {
    const val TEXT = "Демо-режим"

    /** «Сейчас» для всех демо-дат: одно на запуск, чтобы список не прыгал. */
    private val base = System.currentTimeMillis()
    private val removed = ConcurrentHashMap.newKeySet<String>()
    /** Удалённые строки: id звонка в callLog(), у «Тихих» — отрицательный. */
    private val removedIds = ConcurrentHashMap.newKeySet<Long>()
    @Volatile private var seen = false

    fun toast(ctx: Context) {
        val app = ctx.applicationContext
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, TEXT, Toast.LENGTH_SHORT).show() }
    }

    private fun time(minutesAgo: Int) = base - minutesAgo * 60_000L

    /** Журнал звонков, новые первыми (как ответ провайдера CallLog до склейки). */
    fun callLog(): List<LogEntry> = DemoData.calls.mapIndexedNotNull { i, c ->
        if (Numbers.key(c.number) in removed || i + 1L in removedIds) return@mapIndexedNotNull null
        LogEntry(
            id = i + 1L, number = c.number, date = time(c.minutesAgo), duration = c.durationSec.toLong(),
            type = when (c.type) {
                DemoData.CallType.INCOMING -> CallLog.Calls.INCOMING_TYPE
                DemoData.CallType.OUTGOING -> CallLog.Calls.OUTGOING_TYPE
                DemoData.CallType.MISSED -> CallLog.Calls.MISSED_TYPE
            },
            silencedByScreening = c.silenced != null,
            isNew = c.new && !seen,
        )
    }

    fun newMissedCount(): Int = if (seen) 0 else DemoData.calls.withIndex().count { (i, c) -> c.new && c.silenced == null && Numbers.key(c.number) !in removed && i + 1L !in removedIds }
    fun markSeen() { seen = true }
    fun deleteFromLog(number: String) { removed += Numbers.key(number) }
    fun deleteCalls(ids: List<Long>) { removedIds += ids }

    /** Сколько раз звонили по номеру (сортировка «Частые»). */
    fun frequency(): Map<String, Int> = DemoData.calls.groupingBy { Numbers.key(it.number) }.eachCount()

    fun contact(raw: String): ContactRef? = DemoData.contact(raw)?.let { ContactRef(it.name, it.id, null, null, hidden = it.hidden) }

    internal fun contactRows(): List<ContactRow> {
        val collator = java.text.Collator.getInstance(java.util.Locale("ru"))
        return DemoData.contacts.map { ContactRow(it.id, it.name, it.number, it.favorite, null, hidden = it.hidden) }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
    }

    /** Черновик для своего редактора контакта (только показать: сохранение в демо не работает). */
    fun draft(id: Long): ContactDraft? = DemoData.contacts.firstOrNull { it.id == id }?.let {
        ContactDraft(id = it.id, given = "", family = "", phones = listOf(Labeled(it.number, Phone.TYPE_MOBILE)), starred = it.favorite)
    }

    /** Ответ офлайн-базы репутации для вымышленного номера: жалобы, как их показал бы настоящий слой. */
    fun db(raw: String): DbHit? {
        val f = DemoData.facts(raw)?.takeIf { it.complaints > 0 || it.praises > 0 } ?: return null
        val title = CallerInfo.SHORT[f.source] ?: f.source
        return DbHit("+7" + Numbers.key(raw).takeLast(10), listOf(
            SourceResult(f.source, title, SourceKind.REPUTATION, SourceStatus.FOUND,
                rep = Rep(f.praises, f.complaints, 0, f.category, f.source)),
        ))
    }

    /** «Тихие»: звонки из демо-журнала, которые прозвонили без звука. */
    fun silenced(): List<SilencedCall> = DemoData.calls.mapIndexedNotNull { i, c ->
        val reason = c.silenced?.takeIf { -(i + 1L) !in removedIds } ?: return@mapIndexedNotNull null
        SilencedCall(-(i + 1L), c.number, time(c.minutesAgo), reason, if (Numbers.isWithheld(c.number)) "Номер скрыт" else Numbers.technical(c.number))
    }
}

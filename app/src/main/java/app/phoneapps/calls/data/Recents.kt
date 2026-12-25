package app.phoneapps.calls.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.demo.DemoMode
import app.phoneapps.calls.smart.Numbers

data class LogEntry(val id: Long, val number: String, val date: Long, val duration: Long, val type: Int, val silencedByScreening: Boolean, val count: Int = 1,
    /** Пропущенный, который ещё не смотрели на вкладке «Недавние» (CallLog.Calls.NEW). */
    val isNew: Boolean = false,
    /** Линия звонка (Sim.id); подпись — Sims.labelById. */
    val simId: String? = null,
    /** Все звонки, склеенные в эту строку: удаление убирает их вместе. */
    val ids: List<Long> = listOf(id))

object Recents {
    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    /** Журнал звонков: подряд идущие звонки с одного номера и одного типа склеиваются. */
    fun load(ctx: Context, limit: Int = 400): List<LogEntry> {
        // Демо-сборка: вымышленный журнал, склеивается так же, как настоящий.
        if (BuildConfig.DEMO) return merge(DemoMode.callLog())
        if (!allowed(ctx)) return emptyList()
        val cols = buildList {
            add(CallLog.Calls._ID); add(CallLog.Calls.NUMBER); add(CallLog.Calls.DATE); add(CallLog.Calls.DURATION); add(CallLog.Calls.TYPE); add(CallLog.Calls.NEW); add(CallLog.Calls.PHONE_ACCOUNT_ID)
            if (Build.VERSION.SDK_INT >= 31) add(CallLog.Calls.MISSED_REASON)
        }.toTypedArray()
        val raw = ArrayList<LogEntry>()
        runCatching {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, cols, null, null, "${CallLog.Calls.DATE} DESC")?.use { c ->
                while (c.moveToNext() && raw.size < limit) {
                    val reason = if (Build.VERSION.SDK_INT >= 31) c.getLong(7) else 0L
                    val silenced = Build.VERSION.SDK_INT >= 31 && reason and CallLog.Calls.USER_MISSED_CALL_SCREENING_SERVICE_SILENCED != 0L
                    raw += LogEntry(c.getLong(0), c.getString(1).orEmpty(), c.getLong(2), c.getLong(3), c.getInt(4), silenced,
                        isNew = c.getInt(5) == 1 && c.getInt(4) == CallLog.Calls.MISSED_TYPE, simId = c.getString(6))
                }
            }
        }
        return merge(raw)
    }

    private fun merge(raw: List<LogEntry>): List<LogEntry> {
        val out = ArrayList<LogEntry>()
        for (e in raw) {
            val last = out.lastOrNull()
            if (last != null && Numbers.key(last.number) == Numbers.key(e.number) && last.type == e.type && last.date - e.date < 6 * 3600_000L)
                out[out.lastIndex] = last.copy(count = last.count + 1, isNew = last.isNew || e.isNew, ids = last.ids + e.ids)
            else out += e
        }
        return out
    }

    /** Новые пропущенные для значка на вкладке: без «тихих» и без сброшенных сразу. */
    fun newMissedCount(ctx: Context): Int {
        if (BuildConfig.DEMO) return DemoMode.newMissedCount()
        if (!allowed(ctx)) return 0
        val cols = buildList { add(CallLog.Calls.NUMBER); add(CallLog.Calls.DATE); if (Build.VERSION.SDK_INT >= 31) add(CallLog.Calls.MISSED_REASON) }.toTypedArray()
        var n = 0
        runCatching {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, cols, "${CallLog.Calls.TYPE}=? AND ${CallLog.Calls.NEW}=1", arrayOf(CallLog.Calls.MISSED_TYPE.toString()), null)?.use { c ->
                while (c.moveToNext()) {
                    if (Build.VERSION.SDK_INT >= 31 && c.getLong(2) and CallLog.Calls.USER_MISSED_CALL_SCREENING_SERVICE_SILENCED != 0L) continue
                    if (app.phoneapps.calls.incall.FlashCalls.isFlash(ctx, Numbers.key(c.getString(0).orEmpty()), c.getLong(1))) continue
                    n++
                }
            }
        }
        return n
    }

    /** Отметить пропущенные просмотренными (как в системной звонилке) и убрать уведомление о них. */
    fun markSeen(ctx: Context) {
        if (BuildConfig.DEMO) { DemoMode.markSeen(); return }
        runCatching { ctx.getSystemService(android.telecom.TelecomManager::class.java).cancelMissedCallsNotification() }
        runCatching { app.phoneapps.calls.incall.CallNotifier.cancelMissed(ctx) }
        runCatching {
            ctx.contentResolver.update(CallLog.Calls.CONTENT_URI, ContentValues().apply { put(CallLog.Calls.NEW, 0); put(CallLog.Calls.IS_READ, 1) },
                "${CallLog.Calls.TYPE}=? AND ${CallLog.Calls.NEW}=1", arrayOf(CallLog.Calls.MISSED_TYPE.toString()))
        }
    }

    /** Удалить одну строку «Недавних» (со всеми склеенными звонками). false — журнал не изменился. */
    fun deleteEntry(ctx: Context, ids: List<Long>): Boolean {
        if (BuildConfig.DEMO) { DemoMode.deleteCalls(ids); return true }
        return ids.chunked(200).sumOf { part ->
            runCatching { ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${part.joinToString(",")})", null) }.getOrDefault(0)
        } > 0
    }

    fun delete(ctx: Context, number: String) {
        if (BuildConfig.DEMO) { DemoMode.deleteFromLog(number); return }
        runCatching { ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls.NUMBER}=?", arrayOf(number)) }
    }
}

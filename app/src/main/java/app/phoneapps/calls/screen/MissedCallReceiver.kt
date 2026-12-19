package app.phoneapps.calls.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.telecom.TelecomManager
import app.phoneapps.calls.Graph
import app.phoneapps.calls.incall.CallNotifier
import app.phoneapps.calls.smart.Numbers

/**
 * Пока приложение — звонилка по умолчанию, система не показывает уведомление о пропущенном сама,
 * а присылает его сюда. Тихие звонки (заглушённые проверкой) уведомления не получают.
 */
class MissedCallReceiver : BroadcastReceiver() {
    companion object {
        /** id последней записи журнала, ушедшей на компьютер (повтор уведомления после перезагрузки не дублирует её). */
        const val MISSED_PREFS = "pc_events"
        const val MISSED_SENT_ID = "missed_sent_id"
        /** Замок на чтение → отправку → запись MISSED_SENT_ID (один на процесс). */
        private val sendLock = Any()
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val count = i.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0)
        if (count == 0) { CallNotifier.cancelMissed(ctx); return }
        val number = i.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER).orEmpty()
        val pending = goAsync()
        Thread {
            try {
                // Перенос старого «Компьютера» (номер последнего отправленного) — до того, как сравнивать с ним.
                app.phoneapps.calls.peer.LegacyPc.migrate(ctx)
                val silenced = silencedByUs(ctx, i, number)
                // Звонящий сбросил, а звонок прозвенел долю секунды: уведомление не нужно (см. FlashCalls).
                // Отметка ставится службой разговора; на всякий случай даём ей полсекунды.
                val key = Numbers.key(number)
                val F = app.phoneapps.calls.incall.FlashCalls
                // Сброшен ещё во время задержки звонка: телефон не звонил, а в журнале он пропущенный — отмечаем серым.
                F.droppedBeforeRing(key)?.let { at -> F.mark(ctx, key, at) }
                val flash = F.recent(ctx, key) || run { Thread.sleep(500); F.recent(ctx, key) }
                if (!silenced && !(flash && count <= 1)) CallNotifier.showMissed(ctx, number, count)
                // На компьютер (через «Сообщения») — каждый новый пропущенный, с пометкой, если он был тихим или «сбросили сразу».
                // Telecom повторяет это уведомление после перезагрузки: отправляем только записи журнала новее уже отправленных.
                // Отметка «отправлен» — только после того, как «Сообщения» приняли событие (здесь же, до finish()).
                // Два уведомления подряд обрабатываются в двух потоках: прочитать номер, отправить и записать — под одним
                // замком на весь процесс, иначе оба увидят старый номер и пропущенный уйдёт на ПК дважды.
                synchronized(sendLock) {
                    latestMissed(ctx)?.let { (id, at) ->
                        val pf = ctx.getSharedPreferences(MISSED_PREFS, Context.MODE_PRIVATE)
                        if (id > pf.getLong(MISSED_SENT_ID, 0)) {
                            val sent = app.phoneapps.calls.peer.CallEvents.missed(ctx, number, at,
                                when { flash -> "сбросили сразу"; silenced -> "был без звука"; count > 1 -> "пропущенных: $count"; else -> null })
                            if (sent) pf.edit().putLong(MISSED_SENT_ID, maxOf(id, pf.getLong(MISSED_SENT_ID, 0))).commit()
                        }
                    }
                }
            } finally { pending.finish() }
        }.start()
    }

    /** Самый новый пропущенный в журнале: id записи и время. */
    private fun latestMissed(ctx: Context): Pair<Long, Long>? = runCatching {
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "1").build(),
            arrayOf(CallLog.Calls._ID, CallLog.Calls.DATE), "${CallLog.Calls.TYPE}=?", arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
            "${CallLog.Calls.DATE} DESC")?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
    }.getOrNull()

    private fun silencedByUs(ctx: Context, i: Intent, number: String): Boolean {
        if (Build.VERSION.SDK_INT >= 35) {
            val uri = i.getParcelableExtra(TelecomManager.EXTRA_CALL_LOG_URI, Uri::class.java)
            val reason = uri?.let { u ->
                runCatching {
                    ctx.contentResolver.query(u, arrayOf(CallLog.Calls.MISSED_REASON), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
                }.getOrNull()
            }
            if (reason != null) return reason and CallLog.Calls.USER_MISSED_CALL_SCREENING_SERVICE_SILENCED != 0L
        }
        // Android ниже 15: своя запись о тишине, сверенная со временем самого нового пропущенного в журнале
        // (это и есть звонок из уведомления). Без журнала — только очень свежая запись.
        val key = Numbers.key(number)
        val at = latestMissed(ctx)?.second
        return if (at != null) Graph.store.silencedAt(key, at) else Graph.store.silencedRecently(key, 2 * 60_000L)
    }
}

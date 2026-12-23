package app.phoneapps.calls.screen

import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import app.phoneapps.calls.Graph
import app.phoneapps.calls.incall.FlashCalls
import app.phoneapps.calls.smart.Screening
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Проверка входящего до звонка. Телефон не начинает звонить, пока мы не ответим, поэтому
 * onScreenCall сразу уходит из главного потока: настройки, контакты и база читаются в фоне,
 * ответ — не раньше 0,7 с (защита от ложного вызова) и не позже 3,5 с, а запись в «Тихие» — уже после ответа.
 * Проверки звонок не сбрасывают: только «без звука» (setSilenceCall). Сбрасываются лишь номера из чёрного списка.
 */
class ScreeningService : CallScreeningService() {
    /** Что сделать со звонком: сбросить (чёрный список) или оставить без звука. */
    private class Ruling(val reason: String, val title: String, val block: Boolean = false)

    /** Был ли входящий с этого номера за последние 3 минуты (повторный звонок в тихом режиме звонит). */
    private fun calledRecently(key: String): Boolean {
        if (key.isEmpty()) return false
        val since = System.currentTimeMillis() - app.phoneapps.calls.smart.RingRules.REPEAT_MS
        return runCatching {
            contentResolver.query(android.provider.CallLog.Calls.CONTENT_URI, arrayOf(android.provider.CallLog.Calls.NUMBER),
                "${android.provider.CallLog.Calls.DATE}>? AND ${android.provider.CallLog.Calls.TYPE}<>?",
                arrayOf(since.toString(), android.provider.CallLog.Calls.OUTGOING_TYPE.toString()), null)?.use { c ->
                var hit = false
                while (!hit && c.moveToNext()) hit = app.phoneapps.calls.smart.Numbers.key(c.getString(0)) == key
                hit
            }
        }.getOrNull() == true
    }

    override fun onScreenCall(details: Call.Details) {
        val ok = CallResponse.Builder().build()
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) { respondToCall(details, ok); return }
        val raw = details.handle?.schemeSpecificPart.orEmpty()
        val label = details.callerDisplayName?.takeIf { details.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED }
        val t0 = android.os.SystemClock.elapsedRealtime()
        // После сбоя во время звонка — без проверки: телефон просто звонит.
        if (app.phoneapps.calls.incall.CrashGuard.safe) { respondToCall(details, ok); return }
        FlashCalls.screened(app.phoneapps.calls.smart.Numbers.key(raw))
        // Проверка — отдельной задачей: чтение контактов и базы не прерывается таймаутом, поэтому ждём её
        // через await (он прерывается), а по истечении 3,5 с отвечаем без неё и отменяем её.
        val check = Graph.scope.async {
            runCatching {
                val s = Graph.settings.flow.first()
                val key = app.phoneapps.calls.smart.Numbers.key(raw)
                // 0) Чёрный список — до контактов и базы: медленное чтение не должно пропустить звонок по таймауту.
                if (app.phoneapps.calls.smart.RingRules.blocked(s, key)) return@runCatching Ruling("чёрный список", raw, block = true)
                val info = Graph.identify.info(raw, label)
                val isContact = info.contactName != null
                val starred = s.alwaysScope == app.phoneapps.calls.data.ALWAYS_STARRED && app.phoneapps.calls.incall.AlwaysRing.isStarred(this@ScreeningService, info.contactId)
                // 1) «Всегда со звуком» — главнее остальных правил, кроме чёрного списка.
                if (app.phoneapps.calls.smart.RingRules.always(s, key, isContact, starred)) return@runCatching null
                val d = Screening.decide(raw, isContact, info.userHidden, info.bank, info.lookalikeOf,
                    s.silenceLookalikes, s.silenceUnknown, s.silenceWithheld)
                val spam = s.silenceDbSpam && info.contactName == null && info.bank == null &&
                    info.verdict?.level == app.phoneapps.calls.smart.Level.SPAM
                if (d.silence) Ruling(d.reason ?: "", info.title)
                else if (spam) Ruling("спам по базе", info.title)
                // 3) Тихий режим для всех (исключения: контакты, повторный звонок за 3 минуты).
                else if (app.phoneapps.calls.smart.RingRules.quietSilences(s, java.time.LocalDateTime.now(), isContact,
                        repeat = s.quietRepeat && calledRecently(key))) Ruling(app.phoneapps.calls.smart.RingRules.quietReason(s), info.title)
                else null
            }.getOrNull()
        }
        Graph.scope.launch {
            val verdict = withTimeoutOrNull(3_500) { check.await() }
            if (verdict == null) check.cancel()
            if (verdict?.block == true) {
                // Сброс без звука и уведомления; в журнале телефона звонок остаётся («Заблокирован» в «Недавних»).
                runCatching { respondToCall(details, CallResponse.Builder().setDisallowCall(true).setRejectCall(true).setSkipNotification(true).build()) }
                return@launch
            }
            // Защита от ложного вызова: отвечаем не раньше чем через RING_DELAY_MS. Если звонящий
            // сбросил сразу, сеть снимет звонок, пока мы ждём, и телефон не издаст ни звука.
            val wait = FlashCalls.RING_DELAY_MS - (android.os.SystemClock.elapsedRealtime() - t0)
            if (wait > 0) kotlinx.coroutines.delay(wait)
            runCatching { respondToCall(details, if (verdict != null) CallResponse.Builder().setSilenceCall(true).build() else ok) }
            if (verdict != null) runCatching { Graph.store.logSilenced(raw, verdict.reason, verdict.title) }
        }
    }
}

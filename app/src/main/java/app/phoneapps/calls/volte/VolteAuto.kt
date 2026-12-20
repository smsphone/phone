package app.phoneapps.calls.volte

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.app.NotificationCompat
import app.phoneapps.calls.MainActivity
import app.phoneapps.calls.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Автоматика VoLTE после перезагрузки. Замена настроек оператора временная, поэтому её ставят заново:
 * - Shizuku стал доступен (VolteShizukuProvider.call и Volte.init: addBinderReceivedListenerSticky; Shizuku при старте сам будит приложения
 *   с разрешением через ShizukuProvider);
 * - BOOT_COMPLETED: попытка сразу (обычно Shizuku ещё не запущен — тогда ничего) и проверка через [NOTICE_DELAY_MS];
 * - CARRIER_CONFIG_CHANGED: только если у выбранной SIM замены нет.
 * Всё через разовые задачи JobScheduler с постоянными номерами: повторный вызов заменяет ожидающую задачу, а не копит их.
 * Частоту ограничивает Volte.apply(auto = true): не чаще раза в 2 минуты и не больше 4 раз за загрузку.
 */
object VolteAuto {
    private const val TAG = "VolteAuto"
    private const val JOB_APPLY = 7310
    private const val JOB_CHECK = 7311
    private const val CH = "volte"
    private const val NOTE_ID = 7410
    /** Через сколько после загрузки сказать, что Shizuku так и не запустился. */
    const val NOTICE_DELAY_MS = 3 * 60_000L
    private const val EXTRA_KIND = "kind"

    fun createChannel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CH, "Звонки по LTE (VoLTE)", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Если после перезагрузки VoLTE не удалось включить"
                setSound(null, null); enableVibration(false)
            })
    }

    fun scheduleApply(ctx: Context, delayMs: Long) = schedule(ctx, JOB_APPLY, delayMs)
    fun scheduleCheck(ctx: Context) = schedule(ctx, JOB_CHECK, NOTICE_DELAY_MS)

    private fun schedule(ctx: Context, id: Int, delayMs: Long) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            js.schedule(JobInfo.Builder(id, ComponentName(ctx, VolteJob::class.java))
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + 5 * 60_000L)
                .setPersisted(false)
                .setExtras(PersistableBundle().apply { putInt(EXTRA_KIND, id) })
                .build())
        }.onFailure { Log.w(TAG, "schedule $id: $it") }
    }

    fun cancelAll(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java)?.let { js -> js.cancel(JOB_APPLY); js.cancel(JOB_CHECK); js.cancel(7312) }
        cancelNotice(ctx)
    }

    fun cancelNotice(ctx: Context) { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID) }

    /** Работа задачи. Возвращается, когда всё сделано. */
    internal suspend fun run(ctx: Context, kind: Int) {
        if (!Volte.supported || !Volte.enabled()) return
        if (!Volte.needsApply(null)) { cancelNotice(ctx); return }
        // Связь с Shizuku приходит в процесс не мгновенно — подождать немного.
        val st = Volte.awaitShizuku(20_000)
        if (st == ShizukuState.READY) { Volte.apply(auto = true); return }
        if (kind == JOB_CHECK) notifyNoShizuku(ctx, st)
    }

    /** Одно тихое уведомление за загрузку: VoLTE не включён, потому что Shizuku не запущен. */
    private fun notifyNoShizuku(ctx: Context, st: ShizukuState) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val open = PendingIntent.getActivity(ctx, 21, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "SETTINGS_VOLTE")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val shizuku = ctx.packageManager.getLaunchIntentForPackage(Volte.SHIZUKU_PACKAGE)?.let {
            PendingIntent.getActivity(ctx, 22, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val (title, text) = when (st) {
            ShizukuState.NO_PERMISSION -> "VoLTE не включён: нет разрешения Shizuku" to "Откройте «Телефон» → Настройки → Звонки по LTE и разрешите доступ к Shizuku."
            ShizukuState.NOT_INSTALLED -> "VoLTE не включён: нет Shizuku" to "Без Shizuku «Телефон» не может включить VoLTE после перезагрузки."
            // Shizuku передаёт связь фоновому приложению не всегда (Android держит «Телефон» в фоне привязанным к системе),
            // поэтому просим открыть «Телефон» касанием уведомления: как только он на экране, VoLTE включается сам.
            else -> "VoLTE не включён: запустите Shizuku" to "Нажмите «Открыть Shizuku» → «Запустить», затем нажмите на это уведомление — VoLTE включится."
        }
        val b = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true).setOnlyAlertOnce(true)
            .setContentIntent(open).setAutoCancel(true)
        if (shizuku != null) b.addAction(0, "Открыть Shizuku", shizuku)
        runCatching { nm.notify(NOTE_ID, b.build()) } // нет разрешения на уведомления — не падаем
    }

    /** Страница Shizuku: где скачать. */
    fun siteIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(Volte.SHIZUKU_SITE))
}

/** BOOT_COMPLETED и CARRIER_CONFIG_CHANGED (оба доступны приёмнику из манифеста). Сам ничего не применяет — ставит задачу. */
class VolteReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (!Volte.supported || !Volte.enabled()) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                VolteAuto.scheduleApply(ctx, 0)
                VolteAuto.scheduleCheck(ctx)
            }
            CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED -> {
                val sub = intent.getIntExtra(CarrierConfigManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
                if (sub == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return
                // Читать настройки оператора быстро, но приёмник не держим: проверка — в фоне.
                val pending = goAsync()
                scope.launch {
                    try { if (Volte.needsApply(sub)) VolteAuto.scheduleApply(ctx, 15_000) } finally { pending.finish() }
                }
            }
        }
    }

    private companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}

class VolteJob : JobService() {
    @Volatile private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val kind = params.extras.getInt("kind")
        job = scope.launch {
            try { VolteAuto.run(applicationContext, kind) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Log.w("VolteAuto", "job: $e") }
            if (isActive) jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); job = null; return false }

    private companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}

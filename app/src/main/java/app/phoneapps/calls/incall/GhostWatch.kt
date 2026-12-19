package app.phoneapps.calls.incall

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import app.phoneapps.calls.Graph
import app.phoneapps.calls.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Страховка от «призрачного» звонка: после отбоя до соединения 30 секунд смотрим, не занят ли
 * модем звонком, которого нет в Telecom. Положить такой звонок обычное приложение не может,
 * поэтому громко предупреждаем и даём кнопку режима полёта.
 */
object GhostWatch {
    private var job: Job? = null

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        job?.cancel()
        job = Graph.scope.launch {
            repeat(60) {
                delay(500)
                if (CallState.calls.value.isEmpty() && modemBusy(app)) {
                    Log.w(CallService.TAG, "ghost call: modem is off-hook without a Telecom call")
                    CallNotifier.showGhost(app)
                    return@launch
                }
            }
        }
    }

    private fun modemBusy(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            // getCallState() с Android 12 отвечает по Telecom и призрака не видит; по подписке — состояние модема.
            val subs = ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty().map { it.subscriptionId }
            subs.any { tm.createForSubscriptionId(it).callStateForSubscription == TelephonyManager.CALL_STATE_OFFHOOK }
        } else @Suppress("DEPRECATION") (tm.callState == TelephonyManager.CALL_STATE_OFFHOOK)
    }.getOrDefault(false)

    fun airplaneIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 20, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

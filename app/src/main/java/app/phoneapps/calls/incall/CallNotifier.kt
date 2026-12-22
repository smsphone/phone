package app.phoneapps.calls.incall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telecom.Call
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import app.phoneapps.calls.Graph
import app.phoneapps.calls.MainActivity
import app.phoneapps.calls.R
import app.phoneapps.calls.smart.Level
import app.phoneapps.calls.smart.Numbers

object CallNotifier {
    const val CH_INCOMING = "incoming"
    const val CH_SILENT = "silent"
    const val CH_ONGOING = "ongoing"
    const val CH_MISSED = "missed"
    const val CH_ALERT = "alert"
    const val ID_CALL = 1
    const val ID_MISSED = 2
    const val ID_GHOST = 3

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            // Мелодию играет система (Telecom) с учётом мелодии контакта; канал сам молчит.
            NotificationChannel(CH_INCOMING, "Входящие звонки", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) },
            NotificationChannel(CH_SILENT, "Тихие звонки", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Звонки, которые проверка пропустила без звука"; setSound(null, null); enableVibration(false)
            },
            NotificationChannel(CH_ONGOING, "Текущий разговор", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false) },
            NotificationChannel(CH_MISSED, "Пропущенные", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_ALERT, "Сбои звонков", NotificationManager.IMPORTANCE_HIGH).apply { description = "Звонок ушёл в сеть после отмены" },
        ))
    }

    /** До Android 13 разрешения POST_NOTIFICATIONS нет, и checkSelfPermission на него всегда отвечает «нет»: спрашиваем сами уведомления. */
    private fun allowed(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun Intent.of(c: UiCall) = putExtra(CallState.EXTRA_CALL, CallState.idOf(c.call)).putExtra(CallState.EXTRA_PID, android.os.Process.myPid())
    private fun act(ctx: Context, action: String, req: Int, c: UiCall) = PendingIntent.getBroadcast(
        ctx, req, Intent(ctx, CallActionReceiver::class.java).setAction(action).of(c),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    /** «Ответить» открывает экран звонка напрямую: с Android 12 экран из BroadcastReceiver уведомления не откроется. */
    private fun answer(ctx: Context, c: UiCall) = PendingIntent.getActivity(
        ctx, 12, CallState.screen(ctx).setAction(CallState.ACTION_ANSWER).of(c),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    private fun ui(ctx: Context) = PendingIntent.getActivity(
        ctx, 10, CallState.screen(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Уведомление о звонке, которое есть всегда: если обычное не собралось или прошлый процесс упал во время звонка,
     * — простое, без имени, фото и CallStyle, но с кнопками.
     */
    fun callOrPlain(ctx: Context, c: UiCall, fullScreen: Boolean): Notification {
        if (!CrashGuard.safe) guard("notification") { return callNotification(ctx, c, fullScreen) }
        return plainCall(ctx, c, fullScreen)
    }

    fun callNotification(ctx: Context, c: UiCall, fullScreen: Boolean = true): Notification {
        // CallStyle требует непустое имя: у звонка без номера (или пока данные не пришли) title бывает пустым — было падение службы.
        val title = c.info.title.ifBlank { "Неизвестный номер" }
        val sub = listOf(c.sim.orEmpty(), c.info.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
        // Фото контакта — только из памяти (главный поток); прогревается в CallService.resolve.
        val photo = app.phoneapps.calls.ui.ContactPhotos.notificationIcon(ctx, c.info, allowIo = false)
        val person = Person.Builder().setName(title).setImportant(c.info.contactName != null)
            .apply { photo?.let { setIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(it)) } }.build()
        // Скрытый контакт: на заблокированном экране — уведомление без имени, номера и фото.
        val pub = if (c.info.hidden) plainCall(ctx, c) else null
        return if (c.state == Call.STATE_RINGING && c.silent) {
            NotificationCompat.Builder(ctx, CH_SILENT).setSmallIcon(R.drawable.ic_stat_call)
                .setContentTitle("Тихий звонок: $title").setLargeIcon(photo)
                .setContentText(listOfNotNull(c.silentReason, sub.takeIf { it.isNotBlank() }).joinToString(" · "))
                .setStyle(NotificationCompat.BigTextStyle())
                .setContentIntent(ui(ctx)).setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
                .addAction(0, "Ответить", answer(ctx, c))
                .addAction(0, "Отклонить", act(ctx, CallActionReceiver.DECLINE, 2, c))
                .hideOnLock(pub).build()
        } else if (c.state == Call.STATE_RINGING) {
            NotificationCompat.Builder(ctx, CH_INCOMING).setSmallIcon(R.drawable.ic_stat_call)
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, act(ctx, CallActionReceiver.DECLINE, 2, c), answer(ctx, c)))
                .setContentText(sub).setLargeIcon(photo)
                .apply { if (fullScreen) setFullScreenIntent(ui(ctx), true) }
                .setContentIntent(ui(ctx)).setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
                .hideOnLock(pub).build()
        } else {
            val recording = app.phoneapps.calls.record.CallRecorder.state.value.let { it.phase == app.phoneapps.calls.record.RecPhase.RECORDING && it.call == c.call }
            NotificationCompat.Builder(ctx, CH_ONGOING).setSmallIcon(R.drawable.ic_stat_call)
                .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, act(ctx, CallActionReceiver.HANGUP, 3, c)))
                .setContentTitle(title).setContentText(if (recording) listOf("Идёт запись", sub).filter { it.isNotBlank() }.joinToString(" · ") else sub).setLargeIcon(photo)
                .setUsesChronometer(c.connectedAt > 0).setWhen(if (c.connectedAt > 0) c.connectedAt else System.currentTimeMillis())
                .setContentIntent(ui(ctx)).setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
                .setFullScreenIntent(ui(ctx), false)
                .hideOnLock(pub).build()
        }
    }

    /** pub != null — уведомление приватное: на заблокированном экране вместо него показывается pub. */
    private fun NotificationCompat.Builder.hideOnLock(pub: Notification?) =
        apply { if (pub != null) setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub) }

    /** Простое уведомление: без имени, номера и фото, но с кнопками. Оно же — вид звонка скрытого контакта на заблокированном экране. */
    fun plainCall(ctx: Context, c: UiCall, fullScreen: Boolean = false): Notification {
        val ringing = c.state == Call.STATE_RINGING
        return NotificationCompat.Builder(ctx, if (!ringing) CH_ONGOING else if (c.silent) CH_SILENT else CH_INCOMING).setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(if (ringing) "Входящий звонок" else "Звонок")
            .setContentIntent(ui(ctx)).setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
            .apply {
                if (ringing) addAction(0, "Ответить", answer(ctx, c)).addAction(0, "Отклонить", act(ctx, CallActionReceiver.DECLINE, 2, c))
                else addAction(0, "Завершить", act(ctx, CallActionReceiver.HANGUP, 3, c))
                if (fullScreen && ringing && !c.silent) setFullScreenIntent(ui(ctx), true)
            }
            .build()
    }

    /** false — система не приняла уведомление (например, CallStyle без права на полный экран). */
    @android.annotation.SuppressLint("MissingPermission")
    fun post(ctx: Context, id: Int, n: Notification): Boolean = !allowed(ctx) || runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }.isSuccess
    fun cancelCall(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_CALL)
    fun cancelMissed(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_MISSED)

    fun showGhost(ctx: Context) {
        post(ctx, ID_GHOST, NotificationCompat.Builder(ctx, CH_ALERT).setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Отменённый вызов всё-таки ушёл")
            .setContentText("Сбой Android: звонок идёт без экрана. Включите режим полёта на 3 секунды.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Сбой Android: модем набрал номер уже после отмены, и звонок идёт без экрана, поэтому завершить его кнопкой нельзя. Включите режим полёта на 3 секунды и выключите."))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentIntent(GhostWatch.airplaneIntent(ctx)).setAutoCancel(true)
            .addAction(0, "Режим полёта", GhostWatch.airplaneIntent(ctx)).build())
    }

    fun showMissed(ctx: Context, number: String, count: Int) {
        val info = Graph.identify.info(number)
        val open = PendingIntent.getActivity(ctx, 11, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "RECENT").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Перезвонить и написать — только одному известному номеру (не скрытому).
        val one = count <= 1 && number.isNotBlank() && !info.withheld
        // «Перезвонить» не предлагаем спаму, номерам с жалобами и похожим на банковские: перезвон им и нужен мошенникам.
        val risky = info.lookalikeOf != null || info.verdict?.level.let { it == Level.SPAM || it == Level.SUSPICIOUS }
        // Обычный номер — звонок через свой приёмник (он не экспортирован), а не неявным ACTION_CALL.
        // Остальное (служебные коды и т. п.) только открывается в наборе: звонит пользователь сам, после предупреждения.
        val call = if (!one || risky) null else if (Numbers.callable(number) != null) PendingIntent.getBroadcast(ctx, 13,
            Intent(ctx, CallActionReceiver::class.java).setAction(CallActionReceiver.CALLBACK).putExtra(CallActionReceiver.EXTRA_NUMBER, number),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            else PendingIntent.getActivity(ctx, 13, CallActionReceiver.dialIntent(ctx, number), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val sms = if (one) PendingIntent.getActivity(ctx, 14, Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + number)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) else null
        val title = if (count > 1) "Пропущенных звонков: $count" else "Пропущенный звонок"
        // Скрытый контакт: на заблокированном экране — без имени, номера и фото.
        val pub = if (info.hidden) NotificationCompat.Builder(ctx, CH_MISSED).setSmallIcon(R.drawable.ic_stat_call).setContentTitle(title)
            .setWhen(System.currentTimeMillis()).setShowWhen(true)
            .setContentIntent(open).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_MISSED_CALL).build() else null
        post(ctx, ID_MISSED, NotificationCompat.Builder(ctx, CH_MISSED).setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(if (count > 1) title else "Пропущенный: ${info.title}")
            .setContentText(info.subtitle.ifBlank { info.technical })
            .apply { if (count <= 1) setLargeIcon(app.phoneapps.calls.ui.ContactPhotos.notificationIcon(ctx, info, allowIo = true)) }
            // «Перезвонить» — только после разблокировки телефона.
            .apply { if (call != null) addAction(NotificationCompat.Action.Builder(0, "Перезвонить", call).setAuthenticationRequired(true).build()); if (sms != null) addAction(0, "SMS", sms) }
            .setWhen(System.currentTimeMillis()).setShowWhen(true)
            .setContentIntent(open).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .hideOnLock(pub).build())
    }
}

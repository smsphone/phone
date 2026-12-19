package app.phoneapps.calls.peer

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import app.phoneapps.calls.screen.MissedCallReceiver
import java.io.File

/**
 * До версии 0.12 «Компьютер» жил в звонилке. Теперь он в «Сообщениях»: один раз после обновления
 * убираем старые ключ, адреса, очереди, задачу повторной отправки и канал уведомлений «Связь с компьютером».
 */
object LegacyPc {
    private const val OLD_PREFS = "pc_link"
    private const val OLD_SEND_JOB = 7301
    private const val OLD_CHANNEL = "pc_remote"

    fun cleanup(ctx: Context) {
        val flags = ctx.getSharedPreferences("migrations", Context.MODE_PRIVATE)
        if (flags.getBoolean("pc_removed", false)) return
        val old = ctx.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
        // Номер последнего отправленного пропущенного сохраняем: иначе после перезагрузки он уйдёт на ПК ещё раз.
        old.getLong(MissedCallReceiver.MISSED_SENT_ID, 0).takeIf { it > 0 }?.let { id ->
            ctx.getSharedPreferences(MissedCallReceiver.MISSED_PREFS, Context.MODE_PRIVATE).edit().putLong(MissedCallReceiver.MISSED_SENT_ID, id).apply()
        }
        old.edit().clear().commit()
        ctx.deleteSharedPreferences(OLD_PREFS)
        for (name in listOf("pc_queue.json", "pc_queue.json.tmp", "pc_sync.json", "pc_done.json")) File(ctx.noBackupFilesDir, name).delete()
        ctx.getSystemService(JobScheduler::class.java)?.cancel(OLD_SEND_JOB)
        ctx.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(OLD_CHANNEL)
        flags.edit().putBoolean("pc_removed", true).apply()
    }
}

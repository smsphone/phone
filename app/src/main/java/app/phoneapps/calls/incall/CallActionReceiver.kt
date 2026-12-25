package app.phoneapps.calls.incall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val DECLINE = "app.phoneapps.calls.DECLINE"
        const val HANGUP = "app.phoneapps.calls.HANGUP"

        /** Номер в наборе звонилки (звонит пользователь сам; служебный код — после предупреждения). */
        fun dialIntent(ctx: Context, number: String): Intent = Intent(ctx, app.phoneapps.calls.MainActivity::class.java)
            .setAction(Intent.ACTION_DIAL).setData(android.net.Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onReceive(ctx: Context, i: Intent) {
        // Действуем на звонок из уведомления; если его уже нет — ничего не делаем (не трогаем другой звонок).
        // «Ответить» идёт не сюда, а сразу в экран звонка (CallNotifier.answer).
        if (i.action == DECLINE || i.action == HANGUP) CallState.hangupFrom(ctx, i)
    }
}

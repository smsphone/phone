package app.phoneapps.calls.incall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val DECLINE = "app.phoneapps.calls.DECLINE"
        const val HANGUP = "app.phoneapps.calls.HANGUP"
        /** «Перезвонить» из уведомления о пропущенном: номер в extra NUMBER. */
        const val CALLBACK = "app.phoneapps.calls.CALLBACK"
        const val EXTRA_NUMBER = "number"

        /** Номер в наборе звонилки (звонит пользователь сам; служебный код — после предупреждения). */
        fun dialIntent(ctx: Context, number: String): Intent = Intent(ctx, app.phoneapps.calls.MainActivity::class.java)
            .setAction(Intent.ACTION_DIAL).setData(android.net.Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onReceive(ctx: Context, i: Intent) {
        // Звоним сами через Telecom, а не чужим приложением по неявному ACTION_CALL. Сразу — только обычный номер
        // (^\+?[0-9]{1,15}$ после очистки), остальное открываем в наборе.
        if (i.action == CALLBACK) {
            val raw = i.getStringExtra(EXTRA_NUMBER)?.takeIf { it.isNotBlank() } ?: return
            val n = app.phoneapps.calls.smart.Numbers.callable(raw)
            if (n != null) app.phoneapps.calls.placeCall(ctx, n) else runCatching { ctx.startActivity(dialIntent(ctx, raw)) }
            return
        }
        // Действуем на звонок из уведомления; если его уже нет — ничего не делаем (не трогаем другой звонок).
        // «Ответить» идёт не сюда, а сразу в экран звонка (CallNotifier.answer).
        if (i.action == DECLINE || i.action == HANGUP) CallState.hangupFrom(ctx, i)
    }
}

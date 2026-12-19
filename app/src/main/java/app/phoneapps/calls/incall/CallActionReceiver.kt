package app.phoneapps.calls.incall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.Call
import android.telecom.VideoProfile

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ANSWER = "app.phoneapps.calls.ANSWER"
        const val DECLINE = "app.phoneapps.calls.DECLINE"
        const val HANGUP = "app.phoneapps.calls.HANGUP"
        /** «Перезвонить» из уведомления о пропущенном: номер в extra NUMBER. */
        const val CALLBACK = "app.phoneapps.calls.CALLBACK"
        const val EXTRA_NUMBER = "number"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        // Звоним сами через Telecom, а не чужим приложением по неявному ACTION_CALL.
        if (i.action == CALLBACK) { i.getStringExtra(EXTRA_NUMBER)?.let { app.phoneapps.calls.placeCall(ctx, it) }; return }
        // Действуем на звонок из уведомления; если его уже нет — ничего не делаем (не трогаем другой звонок).
        val id = i.getIntExtra(CallState.EXTRA_CALL, 0)
        val c = (if (id != 0) CallState.byId(id) else CallState.current)?.call ?: return
        when (i.action) {
            ANSWER -> { c.answer(VideoProfile.STATE_AUDIO_ONLY); CallState.service?.openUi() }
            DECLINE -> CallState.hangup(c)
            HANGUP -> CallState.hangup(c)
        }
    }
}

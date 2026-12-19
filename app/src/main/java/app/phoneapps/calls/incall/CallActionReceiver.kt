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
    }

    override fun onReceive(ctx: Context, i: Intent) {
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

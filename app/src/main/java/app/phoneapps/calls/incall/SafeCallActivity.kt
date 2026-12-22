package app.phoneapps.calls.incall

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.phoneapps.calls.sim.Sims
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Запасной экран звонка: открывается вместо InCallActivity, если во время этого звонка приложение уже упало (CrashGuard).
 * Нарочно из обычных View, без Compose, темы, фото и анимаций: чем меньше кода, тем меньше поводов упасть ещё раз.
 */
class SafeCallActivity : Activity() {
    private val scope = MainScope()
    private lateinit var box: LinearLayout
    private var empty = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(48), dp(24), dp(48)) }
        setContentView(ScrollView(this).apply { isFillViewport = true; setBackgroundColor(Color.rgb(17, 19, 24)); addView(box, MATCH_PARENT, WRAP_CONTENT) })
        if (savedInstanceState == null) guard("answer") { CallState.answerFrom(this, intent) }
        scope.launch { combine(CallState.calls, CallState.audio, Sims.state) { c, a, _ -> c to a }.collect { (_, a) -> guard("safe screen") { show(CallState.current, a) } } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); guard("answer") { CallState.answerFrom(this, intent) } }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun show(c: UiCall?, audio: Audio) {
        box.removeAllViews()
        empty = c == null
        if (c == null) {
            text("Звонок завершён", 22f)
            scope.launch { delay(1500); if (empty) finish() }
            return
        }
        val number = Numbers.technical(c.info.raw)
        text(c.info.title.ifBlank { "Неизвестный номер" }, 30f)
        if (number.isNotBlank() && number != c.info.title) text(number, 20f)
        c.sim?.let { text(it, 16f) }
        text(when (c.state) {
            Call.STATE_RINGING -> "Входящий звонок"
            Call.STATE_ACTIVE -> "Идёт разговор"
            Call.STATE_HOLDING -> "На удержании"
            Call.STATE_SELECT_PHONE_ACCOUNT -> "С какой SIM позвонить?"
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "Завершение…"
            else -> "Вызов…"
        }, 18f)
        val call = c.call
        when (c.state) {
            Call.STATE_RINGING -> {
                button("Ответить", GREEN) { call?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY) }
                button("Отклонить", RED) { call?.let(CallState::hangup) }
            }
            Call.STATE_SELECT_PHONE_ACCOUNT -> {
                if (call != null) for (s in Sims.choices(call)) button(s.label, GREY) { call.phoneAccountSelected(s.handle, false) }
                button("Отмена", RED) { call?.let(CallState::hangup) }
            }
            else -> {
                val speaker = audio.route == CallAudioState.ROUTE_SPEAKER
                if (c.state == Call.STATE_HOLDING) button("Снять с удержания", GREY) { call?.unhold() }
                button(if (speaker) "Выключить динамик" else "Динамик", GREY) { CallState.route(if (speaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) }
                button(if (audio.muted) "Включить микрофон" else "Выключить микрофон", GREY) { CallState.mute(!audio.muted) }
                button("Завершить", RED) { call?.let(CallState::hangup) }
            }
        }
        text("В приложении был сбой, поэтому экран простой.", 14f)
        button("Обычный экран", Color.TRANSPARENT) { CrashGuard.leave(); startActivity(CallState.screen(this)); finish() }
    }

    private fun text(s: String, size: Float) = box.addView(TextView(this).apply { text = s; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER },
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })

    private fun button(s: String, color: Int, act: (View) -> Unit) = box.addView(Button(this).apply {
        text = s; textSize = 20f; isAllCaps = false; setTextColor(Color.WHITE); minHeight = dp(64)
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(32).toFloat() }
        setOnClickListener { v -> guard("button") { act(v) } }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

    private companion object {
        val GREEN = Color.rgb(30, 142, 62); val RED = Color.rgb(197, 34, 31); val GREY = Color.rgb(60, 64, 72)
    }
}

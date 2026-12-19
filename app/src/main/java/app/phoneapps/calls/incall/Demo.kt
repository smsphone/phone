package app.phoneapps.calls.incall

import android.content.Context
import android.content.Intent
import android.telecom.Call
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.CallerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Примеры экрана звонка без настоящего звонка: номер вымышленный (+7 000 000-xx-xx), без имён и названий;
 * контакт показан номером. Кнопки только меняют картинку.
 */
object Demo {
    val SAMPLES = listOf("Входящий от контакта", "Скрытый номер, без звука", "Разговор")
    val calls = MutableStateFlow<List<UiCall>>(emptyList())
    private const val CONTACT = "+70000000101"

    fun open(ctx: Context, i: Int) = ctx.startActivity(Intent(ctx, InCallActivity::class.java)
        .putExtra(InCallActivity.EXTRA_DEMO, i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))

    fun start(ctx: Context, i: Int) {
        calls.value = emptyList()
        Graph.scope.launch {
            val info = when (i) {
                1 -> CallerInfo("", null, null, null, null, null, null, false)
                else -> CallerInfo(CONTACT, app.phoneapps.calls.demo.DemoData.pretty(CONTACT), null, null, null, null, null, false)
            }
            val state = if (i == 2) Call.STATE_ACTIVE else Call.STATE_RINGING
            calls.value = listOf(UiCall(null, state, info, silent = i == 1, silentReason = if (i == 1) "скрытый номер" else null,
                connectedAt = if (i == 2) System.currentTimeMillis() - 83_000 else 0, canHold = true))
        }
    }

    fun answer() = upd { it.copy(state = Call.STATE_ACTIVE, connectedAt = System.currentTimeMillis()) }
    fun hold(on: Boolean) = upd { it.copy(state = if (on) Call.STATE_HOLDING else Call.STATE_ACTIVE) }
    fun end() { calls.value = emptyList() }
    private fun upd(f: (UiCall) -> UiCall) { calls.value = calls.value.map(f) }
}

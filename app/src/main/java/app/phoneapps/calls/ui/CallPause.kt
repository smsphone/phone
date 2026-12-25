package app.phoneapps.calls.ui

import android.content.Context
import android.os.SystemClock
import android.telecom.Call
import android.telecom.PhoneAccountHandle
import android.telephony.TelephonyManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.CallPauses
import app.phoneapps.calls.incall.CallState
import app.phoneapps.calls.placeCall
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Звонок, который ещё не передан системе. until — конец отсчёта по SystemClock.elapsedRealtime().
 * ms — весь отсчёт. own — отсчёт в своём окне поверх чужого экрана (CallPauseActivity), а не внутри приложения.
 */
internal data class PendingCall(val number: String, val sim: PhoneAccountHandle?, val until: Long, val ms: Long, val own: Boolean = false)

/**
 * Отсчёт перед звонком. Отбить звонок бесследно можно только до placeCall: модем начинает набор примерно через
 * 0,4 с, а более ранний отбой Android теряет (см. CallService.hangup), и у собеседника успевает зазвонить.
 */
internal object CallPause {
    private val _state = MutableStateFlow<PendingCall?>(null)
    val state: StateFlow<PendingCall?> = _state.asStateFlow()

    fun start(number: String, sim: PhoneAccountHandle?, now: Long, seconds: Int, own: Boolean = false) { _state.value = PendingCall(number, sim, now + seconds * 1000L, seconds * 1000L, own) }
    fun cancel() { _state.value = null }
    /** Экран с отсчётом закрыли: отменить, только если отсчёт шёл на нём. */
    fun leave(own: Boolean) { _state.value?.let { if (it.own == own) _state.compareAndSet(it, null) } }
    /** Забрать звонок, чтобы набрать. false — его уже отменили или набрали. */
    fun take(p: PendingCall): Boolean = _state.compareAndSet(p, null)

    fun secondsLeft(until: Long, now: Long): Int = ((until - now + 999) / 1000).coerceAtLeast(0).toInt()
}

/**
 * Звонок по нажатию в приложении: сначала отсчёт с «Отменить», общий или свой у этого человека (CallPauses).
 * Экстренные номера и служебные коды — сразу.
 */
internal fun requestCall(ctx: Context, number: String, sim: PhoneAccountHandle? = null, own: Boolean = false) {
    val n = number.trim()
    if (n.isEmpty()) return
    // Не удалось узнать, экстренный ли номер, — не задерживаем.
    val emergency = runCatching { ctx.getSystemService(TelephonyManager::class.java).isEmergencyNumber(n) }.getOrDefault(true)
    if (emergency || Numbers.isServiceCode(n)) { placeCall(ctx, n, sim); return }
    // «Перезвонить» из уведомления может быть первым действием процесса: settingsState тогда ещё пустой, поэтому читаем сами настройки.
    val s = runCatching { Graph.settings.blocking() }.getOrElse { Graph.settingsState.value }
    val seconds = CallPauses.seconds(s, Numbers.key(Numbers.splitPostDial(n).first))
    if (seconds <= 0) placeCall(ctx, n, sim) else CallPause.start(n, sim, SystemClock.elapsedRealtime(), seconds, own)
}

/** Окно отсчёта. «Назад» и касание мимо окна тоже отменяют звонок. */
@Composable
internal fun CallPauseDialog(own: Boolean = false) {
    val call = CallPause.state.collectAsStateWithLifecycle().value?.takeIf { it.own == own } ?: return
    val ctx = LocalContext.current
    var now by remember(call) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val dial = { if (CallPause.take(call)) placeCall(ctx, call.number, call.sim) }
    LaunchedEffect(call) {
        while (now < call.until) { delay(50); now = SystemClock.elapsedRealtime() }
        dial()
    }
    // Пока шёл отсчёт, позвонили нам: свой звонок не начинаем.
    val calls by CallState.calls.collectAsStateWithLifecycle()
    LaunchedEffect(calls) { if (calls.any { it.state == Call.STATE_RINGING }) CallPause.cancel() }
    val info by produceState<CallerInfo?>(null, call.number) { value = withContext(Dispatchers.IO) { Graph.identify.info(call.number, askTg = false) } }

    Dialog(onDismissRequest = CallPause::cancel) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(72.dp)) { info?.let { Avatar(it, 72.dp) } }
                Spacer(Modifier.height(12.dp))
                Text(info?.title ?: Numbers.technical(call.number), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                info?.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
                Text("Позвоню через ${CallPause.secondsLeft(call.until, now)} с", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator({ ((call.until - now).toFloat() / call.ms).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("Отмените до конца отсчёта — вызов не уйдёт", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Button(onClick = CallPause::cancel, Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                    Icon(Icons.Filled.Close, null); Spacer(Modifier.width(8.dp)); Text("Отменить", style = MaterialTheme.typography.titleMedium)
                }
                TextButton(onClick = { dial() }, Modifier.padding(top = 4.dp)) { Text("Позвонить сейчас") }
            }
        }
    }
}

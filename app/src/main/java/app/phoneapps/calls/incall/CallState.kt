package app.phoneapps.calls.incall

import android.telecom.Call
import android.telecom.CallAudioState
import app.phoneapps.calls.smart.CallerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class UiCall(
    /** null — пример экрана (Demo), настоящего звонка нет. */
    val call: Call?,
    val state: Int,
    val info: CallerInfo,
    val silent: Boolean,
    val silentReason: String?,
    val connectedAt: Long,
    val canHold: Boolean,
    /** Отбой нажат, ждём, пока модем начнёт набор, чтобы положить трубку по-настоящему. */
    val ending: Boolean = false,
    /** Качество, как его сообщает сеть: HD-голос (широкополосный кодек), звонок по Wi‑Fi, тип связи. */
    val hd: Boolean = false,
    val wifi: Boolean = false,
    /** 5 — IMS (VoLTE/VoNR), 1 — GSM/UMTS (2G/3G), -1 — неизвестно. */
    val tech: Int = -1,
    /** Можно объединить с другим звонком в конференцию. */
    val canMerge: Boolean = false,
    /** Конференция: кто в ней (имя или полный номер). Участники отдельными звонками в списке не показываются. */
    val members: List<String> = emptyList(),
)

/** Куда идёт звук (Android 14+: CallEndpoint). raw — сам CallEndpoint, чтобы на старых Android класс не грузился. */
data class Endpoint(val name: String, val type: Int, val raw: Any?) {
    companion object { const val EARPIECE = 1; const val BLUETOOTH = 2; const val WIRED = 3; const val SPEAKER = 4; const val STREAMING = 5 }
    val label: String get() = when (type) {
        EARPIECE -> "Телефон"; SPEAKER -> "Динамик"; WIRED -> "Наушники"
        STREAMING -> "Трансляция: " + name
        else -> name.ifBlank { "Bluetooth" }
    }
}

data class Audio(val muted: Boolean = false, val route: Int = CallAudioState.ROUTE_EARPIECE, val supported: Int = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER, val btName: String? = null)

/** Состояние звонков для экрана разговора. Источник — CallService (InCallService). */
object CallState {
    val calls = MutableStateFlow<List<UiCall>>(emptyList())
    val audio = MutableStateFlow(Audio())
    /** Все доступные устройства звука по именам (две гарнитуры, наушники…); пусто до Android 14. */
    val endpoints = MutableStateFlow<List<Endpoint>>(emptyList())
    val endpoint = MutableStateFlow<Endpoint?>(null)
    @Volatile var service: CallService? = null

    val current: UiCall? get() = calls.value.let { l -> l.firstOrNull { it.state == Call.STATE_RINGING } ?: l.firstOrNull { it.state == Call.STATE_ACTIVE } ?: l.firstOrNull() }
    val flow: StateFlow<List<UiCall>> get() = calls

    /** Номер звонка для PendingIntent уведомления: кнопка действует на тот звонок, к которому её показали. */
    const val EXTRA_CALL = "app.phoneapps.calls.extra.CALL"
    fun idOf(c: Call?): Int = c?.let { System.identityHashCode(it) } ?: 0
    fun byId(id: Int): UiCall? = calls.value.firstOrNull { it.call != null && idOf(it.call) == id }

    fun hangup(c: Call) { service?.hangup(c) ?: c.disconnect() }
    fun mute(on: Boolean) = service?.setMuted(on)
    @Suppress("DEPRECATION") fun route(r: Int) = service?.setAudioRoute(r)
    fun endpoint(e: Endpoint) = service?.changeEndpoint(e)
}

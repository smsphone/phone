package app.phoneapps.calls.record

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.telecom.Call
import android.util.Log
import app.phoneapps.calls.BuildConfig
import app.phoneapps.calls.data.REC_UNKNOWN
import app.phoneapps.calls.incall.CallState
import app.phoneapps.calls.incall.UiCall
import app.phoneapps.calls.volte.ShizukuState
import app.phoneapps.calls.volte.Volte
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.Collections

enum class RecPhase { IDLE, STARTING, RECORDING }

/** [call] — чей это разговор; [error] остаётся до следующей записи, чтобы его успели прочитать. */
data class RecState(val phase: RecPhase = RecPhase.IDLE, val call: Call? = null, val since: Long = 0,
                    val heard: Boolean = false, val source: Int = RecordFormat.SRC_NONE, val error: String? = null)

/**
 * Запись разговоров: связывает звонок (CallService), службу захвата в Shizuku (RecordUserService) и файл (Recordings).
 * Пишется один звонок за раз; запись кончается вместе с ним.
 */
object CallRecorder {
    private const val TAG = "CallRecorder"
    private const val SERVICE_VERSION = 1
    private const val BIND_TIMEOUT_MS = 10_000L
    private const val SERVICE_IDLE_MS = 60_000L

    /** Android 12+: раньше AudioRecord не принимает чужой контекст. В демо-сборке Shizuku нет. */
    val supported get() = Volte.supported

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state
    /** Растёт, когда список записей изменился. */
    val changes = MutableStateFlow(0)

    /** Звонок, который пишется или вот-вот начнёт. */
    @Volatile private var current: Call? = null
    @Volatile private var stopAsked = false
    /** Эти звонки сами больше не начинаем: запись остановил человек или она не удалась. */
    private val handled: MutableSet<Call> = Collections.synchronizedSet(HashSet())

    fun init(ctx: Context) {
        app = ctx.applicationContext
        if (!supported) return
        scope.launch { Recordings.dropBroken(app) }
        Shizuku.addBinderDeadListener { service = null; bound = false }
    }

    /** Звонки изменились (главный поток). [contact] — есть ли номер в контактах; null — ещё не опознан. */
    fun onCalls(list: List<UiCall>, mode: Int, contact: (UiCall) -> Boolean?) {
        if (!supported) return
        val rec = current
        if (rec != null) {
            val mine = list.firstOrNull { it.call == rec }
            val other = list.any { it.call != rec && it.state == Call.STATE_ACTIVE }
            // Конец звонка — конец записи. На удержании, пока говорят с другим, — тоже: иначе в файл попал бы чужой разговор.
            if (mine == null || mine.state == Call.STATE_DISCONNECTED || mine.state == Call.STATE_DISCONNECTING ||
                (mine.state != Call.STATE_ACTIVE && other)) finish()
            return // следующую начнёт новое событие, когда эта сохранится
        }
        handled.retainAll(list.mapNotNull { it.call }.toSet())
        if (mode < REC_UNKNOWN) return
        val live = list.firstOrNull { it.state == Call.STATE_ACTIVE }
        if (live == null) {
            // Процесс службы стартует около секунды: поднимаем его, пока идёт вызов, чтобы не потерять начало разговора.
            if (list.any { it.state == Call.STATE_RINGING || it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }) prepare()
            return
        }
        if (live.call != null && live.call !in handled && RecordRules.auto(mode, contact(live), live.members.isNotEmpty() || live.info.labelOwn)) start(live)
    }

    fun start(c: UiCall) {
        val call = c.call ?: return
        synchronized(this) { if (current != null) return; current = call; stopAsked = false }
        _state.value = RecState(RecPhase.STARTING, call)
        val number = c.info.raw
        val incoming = call.details?.callDirection == Call.Details.DIRECTION_INCOMING
        scope.launch {
            var failure: String? = null
            try {
                val sh = Volte.shizukuState()
                if (sh != ShizukuState.READY) error(Volte.shizukuHint(sh))
                val svc = connect()
                if (!stopAsked) record(svc, svc.start() ?: error("служба записи не ответила"), number, incoming)
            } catch (e: Throwable) {
                Log.w(TAG, "record: $e")
                failure = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                handled += call
            } finally {
                current = null
                _state.value = RecState(call = call, error = failure)
                releaseLater()
            }
        }
    }

    private suspend fun record(svc: IRecordService, pipe: ParcelFileDescriptor, number: String, incoming: Boolean) {
        val startedAt = System.currentTimeMillis()
        _state.update { it.copy(phase = RecPhase.RECORDING, since = startedAt) }
        // Источник может смениться по ходу (тишина) — показываем нынешний.
        val watch = scope.launch {
            while (true) { val s = runCatching { svc.source() }.getOrDefault(RecordFormat.SRC_NONE); _state.update { it.copy(source = s) }; delay(2_000) }
        }
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                // Остановку попросили, пока служба запускалась.
                if (stopAsked) runCatching { svc.stop() }
                Recordings.write(app, input, startedAt, incoming, number) { peak ->
                    if (peak > RecordFormat.SILENCE_PEAK && !_state.value.heard) _state.update { it.copy(heard = true) }
                }
            }
        } finally { watch.cancel(); watch.join(); runCatching { svc.stop() }; changes.update { it + 1 } }
    }

    /** Остановил человек: этот звонок сам больше не начнёт писаться. */
    fun stopByUser() { current?.let { handled += it }; finish() }

    /** Закончить запись; файл сохранится в фоне. */
    fun finish() {
        if (current == null || stopAsked) return
        stopAsked = true
        scope.launch { runCatching { service?.stop() } }
    }

    fun changed() = changes.update { it + 1 }

    // ---------- Служба Shizuku ----------

    @Volatile private var service: IRecordService? = null
    @Volatile private var bound = false
    private var waiting = CompletableDeferred<IRecordService>()
    private var idle: Job? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, RecordUserService::class.java.name))
            .daemon(false).processNameSuffix("record").tag("record").debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE * 100 + SERVICE_VERSION)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) { bound = false; return }
            val s = IRecordService.Stub.asInterface(binder)
            service = s
            synchronized(this@CallRecorder) { waiting.complete(s) }
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; bound = false }
    }

    private fun prepare() {
        if (service != null || bound) return
        scope.launch { if (Volte.shizukuState() == ShizukuState.READY) { runCatching { connect() }.onFailure { Log.w(TAG, "prepare: $it") }; releaseLater() } }
    }

    private suspend fun connect(): IRecordService {
        idle?.cancel()
        service?.let { s -> if (s.asBinder().pingBinder()) return s; service = null; bound = false }
        // Вторая попытка: после обновления приложения старая служба ещё завершается.
        repeat(2) {
            val wait = synchronized(this) {
                if (waiting.isCompleted) waiting = CompletableDeferred()
                if (!bound) { Shizuku.bindUserService(args, connection); bound = true }
                waiting
            }
            withTimeoutOrNull(BIND_TIMEOUT_MS) { wait.await() }?.let { return it }
            unbind()
            delay(500)
        }
        error("служба Shizuku не ответила")
    }

    private fun unbind() {
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        service = null; bound = false
    }

    /** Лишний процесс не держим. Идёт вызов или запись — ждём дальше. */
    private fun releaseLater() {
        idle?.cancel()
        idle = scope.launch {
            do delay(SERVICE_IDLE_MS) while (current != null || CallState.calls.value.isNotEmpty())
            unbind()
        }
    }
}

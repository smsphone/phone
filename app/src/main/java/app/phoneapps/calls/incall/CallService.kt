package app.phoneapps.calls.incall

import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.TelecomManager
import app.phoneapps.calls.Graph
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Служба разговора: система передаёт сюда все звонки, пока приложение — звонилка по умолчанию. */
class CallService : InCallService() {
    private var prox: PowerManager.WakeLock? = null
    private var foreground = false
    private val main = Handler(Looper.getMainLooper())
    /** Входящие, по которым «сбросили сразу» уже проверено (отбой и удаление звонка приходят оба). */
    private val flashChecked = HashSet<Call>()
    /** Звонки, которые пользователь уже завершил, но модем ещё не начал набор (см. hangup). */
    private val pending = mutableSetOf<Call>()
    private val addedAt = mutableMapOf<Call, Long>()
    /** Кто звонит и почему тихо: считается один раз на номер в фоне, в главном потоке только чтение. */
    private val infos = HashMap<Call, Pair<CallerInfo, String?>>()
    private val inflight = HashSet<Pair<Call, String>>()
    /** Звонки «всегда со звуком» и мелодия для них (null — мелодия телефона). */
    private val always = HashMap<Call, android.net.Uri?>()
    /** Входящие, о которых уже сообщили на компьютер («Звонит сейчас»). */
    private val pcSent = HashSet<Call>()

    private val cb = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            guard("state") {
                if (state == Call.STATE_DISCONNECTED && call.details.disconnectCause?.reason?.contains("before connection", true) == true) GhostWatch.start(this@CallService)
                if (state == Call.STATE_DISCONNECTED) noteFlash(call)
            }
            guard("pending") { checkPending(call) }
            sync()
        }
        override fun onDetailsChanged(call: Call, details: Call.Details) {
            guard("details") {
                Log.i(TAG, "details +" + (SystemClock.elapsedRealtime() - (addedAt[call] ?: 0)) + "ms state=" + call.state + " dialed=" + modemDialed(call) + " keys=" + details.extras?.keySet()?.sorted())
                checkPending(call)
            }
            sync()
        }
    }

    /**
     * Завершить звонок без «призрака».
     *
     * Без VoLTE телефон перед каждым исходящим уходит из 4G/5G в 2G/3G (CSFB), это около 3 секунд.
     * Telecom в это время уже показывает «Вызов…», но модем ещё не набрал номер. Если отбить
     * звонок в этом окне, Android удаляет его из Telecom, а выбор сети всё равно доводит набор
     * до конца: у собеседника звонит, а у нас нет ни экрана, ни кнопки (сбой Android, ловится
     * и системной звонилкой). Поэтому ранний отбой ждёт, пока модем начнёт набор (телефония тогда
     * ставит EXTRA_CALL_TECHNOLOGY_TYPE), и сразу кладёт трубку уже по-настоящему.
     */
    fun hangup(call: Call) {
        when {
            call.state == Call.STATE_RINGING -> call.reject(false, null)
            call in pending -> Unit
            call.state in EARLY && !modemDialed(call) -> {
                pending += call
                Log.i(TAG, "hangup deferred: modem has not dialed yet")
                sync()
                main.postDelayed({
                    if (pending.remove(call)) { Log.i(TAG, "hangup by timeout"); call.disconnect(); GhostWatch.start(this) }
                }, DEFER_MAX_MS)
            }
            else -> call.disconnect()
        }
    }

    private fun checkPending(call: Call) {
        if (call !in pending) return
        if (modemDialed(call) || call.state !in EARLY) {
            pending -= call
            if (call.state != Call.STATE_DISCONNECTED && call.state != Call.STATE_DISCONNECTING) { Log.i(TAG, "deferred hangup now, state=" + call.state); call.disconnect() }
        }
    }

    fun isEnding(call: Call) = call in pending

    @Volatile private var settings = app.phoneapps.calls.data.AppSettings()
    private var settingsJob: kotlinx.coroutines.Job? = null
    private var tgJob: kotlinx.coroutines.Job? = null
    private var recJob: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate(); CallState.service = this
        CrashGuard.check(this)
        // Первый звонок приходит сразу после создания службы: настройки (полный экран, «всегда со звуком», нарастание)
        // нужны уже ему, поэтому читаем их один раз синхронно, дальше — подписка.
        settings = runCatching { Graph.settings.blocking() }.getOrElse { Graph.settingsState.value }
        settingsJob = Graph.scope.launch { Graph.settings.flow.collect { settings = it } }
        guard("recorder") { watchRecorder() }
        // Список SIM — в фоне; пришёл — подписи линий появятся на экране и в уведомлении.
        Graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) { guard("sims") { app.phoneapps.calls.sim.Sims.refresh(this@CallService) }; main.post { if (CallState.service === this@CallService) sync() } }
        // Имя из Telegram пришло позже — обновить экран и уведомление текущего звонка.
        tgJob = Graph.scope.launch {
            app.phoneapps.calls.data.TelegramNames.found.collect { d ->
                main.post {
                    for ((call, v) in infos.toMap()) if (Numbers.e164(v.first.raw)?.removePrefix("+") == d) resolve(call, v.first.raw, v.first.networkLabel, v.second != null)
                }
            }
        }
    }
    private fun watchRecorder() {
        // Запись началась или кончилась: обновить уведомление и, если нужно, начать следующую.
        recJob = Graph.scope.launch {
            app.phoneapps.calls.record.CallRecorder.state.map { it.phase }.distinctUntilChanged().drop(1).collect { main.post { sync() } }
        }
    }

    override fun onDestroy() {
        guard("recorder") { app.phoneapps.calls.record.CallRecorder.finish() }
        CrashGuard.clear()
        CallState.service = null; CallState.calls.value = emptyList(); CallState.endpoints.value = emptyList(); CallState.endpoint.value = null
        settingsJob?.cancel(); tgJob?.cancel(); recJob?.cancel(); guard("ring") { RingRamp.stop(this); AlwaysRing.stop(this) }
        infos.clear(); pending.clear(); flashChecked.clear(); main.removeCallbacksAndMessages(null)
        releaseProx(); super.onDestroy()
    }

    private fun resolve(call: Call, raw: String, label: String?, silent: Boolean) {
        val key = call to raw
        if (!inflight.add(key)) return
        Graph.scope.launch {
            val r = runCatching {
                val info = Graph.identify.info(raw, label, Graph.store.hiddenKeys())
                // Фото для уведомления читаем здесь, в фоне: само уведомление строится в главном потоке.
                app.phoneapps.calls.ui.ContactPhotos.notificationIcon(this@CallService, info, allowIo = true)
                info to (if (silent) Graph.store.silenced().firstOrNull { Numbers.key(it.number) == Numbers.key(raw) }?.reason else null)
            }.getOrNull()
            // «Всегда со звуком»: считаем здесь же, в фоне (избранный контакт и мелодия — запросы к контактам).
            val al = r?.first?.let { info ->
                val s = settings
                val starred = s.alwaysScope == app.phoneapps.calls.data.ALWAYS_STARRED && AlwaysRing.isStarred(this@CallService, info.contactId)
                if (app.phoneapps.calls.smart.RingRules.always(s, Numbers.key(raw), info.contactName != null, starred))
                    Pair(true, AlwaysRing.ringtoneFor(this@CallService, info.contactId)) else null
            }
            main.post {
                inflight.remove(key)
                if (r != null && call in calls) {
                    infos[call] = r
                    if (al != null) always[call] = al.second else always.remove(call)
                    // На компьютер (через «Сообщения»): «звонит сейчас».
                    if (call.state == Call.STATE_RINGING && call.details?.callDirection == Call.Details.DIRECTION_INCOMING && pcSent.add(call))
                        app.phoneapps.calls.peer.CallEvents.ringing(this@CallService, raw, r.first, r.second)
                    sync()
                }
            }
        }
    }

    override fun onCallAdded(call: Call) {
        CrashGuard.beat(); main.removeCallbacks(beat); main.postDelayed(beat, CrashGuard.BEAT_MS)
        addedAt[call] = SystemClock.elapsedRealtime()
        if (call.details?.callDirection == Call.Details.DIRECTION_INCOMING) guard("flash") { FlashCalls.reachedUi(Numbers.key(call.details.handle?.schemeSpecificPart.orEmpty())) }
        call.registerCallback(cb)
        sync()
        val ui = CallState.calls.value.firstOrNull { it.call == call } ?: return
        // Тихий звонок не открывает экран: он звонит без звука и виден только в уведомлении.
        val ringing = ui.state == Call.STATE_RINGING
        // Входящий на весь экран — только если так в настройках; иначе только уведомление.
        if (!(ringing && ui.silent) && !(ringing && !settings.fullScreenIncoming)) guard("open screen") { openUi() }
    }

    /** Метка «идёт звонок» должна быть свежей и в часовом разговоре, когда событий от системы нет. */
    private val beat = object : Runnable {
        override fun run() { if (calls.isNotEmpty()) { CrashGuard.beat(); main.postDelayed(this, CrashGuard.BEAT_MS) } }
    }

    /** Входящий, который звонящий сбросил, а он прозвенел меньше FlashCalls.FLASH_MS: не «пропущенный» для человека. */
    private fun noteFlash(call: Call) {
        if (!flashChecked.add(call)) return
        val d = call.details ?: return
        if (d.callDirection != Call.Details.DIRECTION_INCOMING) return
        if (d.disconnectCause?.code != android.telecom.DisconnectCause.MISSED) return
        val ringMs = SystemClock.elapsedRealtime() - (addedAt[call] ?: return)
        if (ringMs > FlashCalls.FLASH_MS) return
        val num = d.handle?.schemeSpecificPart.orEmpty()
        Log.i(TAG, "flash call: rang " + ringMs + "ms")
        val at = d.creationTimeMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
        // Запись в SharedPreferences — не в главном потоке.
        Graph.scope.launch { FlashCalls.mark(this@CallService, Numbers.key(num), at) }
    }

    override fun onCallRemoved(call: Call) {
        if (call.state == Call.STATE_DISCONNECTED) guard("flash") { noteFlash(call) }
        call.unregisterCallback(cb)
        addedAt.remove(call); infos.remove(call); always.remove(call); pcSent.remove(call); flashChecked.remove(call)
        if (pending.remove(call)) guard("ghost") { GhostWatch.start(this) }
        if (calls.none { it != call }) { main.removeCallbacks(beat); CrashGuard.clear() }
        sync()
    }

    @Deprecated("Работает на всех версиях; CallEndpoint — с Android 14")
    override fun onCallAudioStateChanged(s: CallAudioState) {
        CallState.audio.value = Audio(s.isMuted, s.route, s.supportedRouteMask,
            if (Build.VERSION.SDK_INT >= 28) runCatching { s.activeBluetoothDevice?.name }.getOrNull() else null)
        updateProx()
    }

    @androidx.annotation.RequiresApi(34)
    override fun onAvailableCallEndpointsChanged(list: List<android.telecom.CallEndpoint>) {
        CallState.endpoints.value = list.map { Endpoint(it.endpointName.toString(), it.endpointType, it) }
    }

    @androidx.annotation.RequiresApi(34)
    override fun onCallEndpointChanged(e: android.telecom.CallEndpoint) {
        CallState.endpoint.value = Endpoint(e.endpointName.toString(), e.endpointType, e)
    }

    /** Переключить звук на конкретное устройство (Android 14+); на старых — через setAudioRoute. */
    fun changeEndpoint(e: Endpoint) {
        if (Build.VERSION.SDK_INT < 34) return
        val ce = e.raw as? android.telecom.CallEndpoint ?: return
        requestCallEndpointChange(ce, mainExecutor, object : android.os.OutcomeReceiver<Void, android.telecom.CallEndpointException> {
            override fun onResult(result: Void?) {}
            override fun onError(error: android.telecom.CallEndpointException) { Log.w(TAG, "endpoint change failed: " + error.code) }
        })
    }

    fun openUi() = startActivity(CallState.screen(this).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION))

    /** Имя участника конференции (определяется в фоне, как у обычного звонка) или его полный номер. */
    private fun memberTitle(child: Call): String {
        val raw = child.details?.handle?.schemeSpecificPart.orEmpty()
        val known = infos[child]?.takeIf { it.first.raw == raw }
        if (known == null) resolve(child, raw, null, false)
        return known?.first?.title ?: Numbers.technical(raw)
    }

    /**
     * Показать текущее состояние звонков. Части независимы: ошибка в одной (фото, запись, мелодия) не должна
     * оставить человека без экрана и кнопок, поэтому каждая под своим guard, а у первых двух есть запасной вид.
     */
    private fun sync() {
        // Участники конференции (у них есть parent) — не отдельные звонки: экран и отбой работают с самой конференцией.
        CallState.calls.value = calls.filter { it.parent == null }.map { c ->
            try { uiCall(c) } catch (t: Throwable) { Log.e(TAG, "guard: call", t); bareCall(c) }
        }
        if (!CrashGuard.safe) guard("recorder") {
            app.phoneapps.calls.record.CallRecorder.onCalls(CallState.calls.value, settings.recordMode) { c -> infos[c.call]?.first?.let { it.contactName != null } }
        }
        guard("notify") { notifyTop() }
        guard("proximity") { updateProx() }
        guard("ring") { ringExtras() }
    }

    /** Звонок без опознавания: номер и кнопки. */
    private fun bareCall(c: Call): UiCall {
        val raw = runCatching { c.details?.handle?.schemeSpecificPart }.getOrNull().orEmpty()
        return UiCall(c, c.state, CallerInfo(raw, null, null, null, null, null, null, false, null), false, null, runCatching { c.details.connectTimeMillis }.getOrDefault(0), false, c in pending)
    }

    private fun uiCall(c: Call): UiCall {
        val d = c.details
        val conference = d.hasProperty(Call.Details.PROPERTY_CONFERENCE)
        val members = if (conference) c.children.map { memberTitle(it) } else emptyList()
        val raw = d.handle?.schemeSpecificPart.orEmpty()
        val label = if (conference) "Конференция"
            else d.callerDisplayName?.takeIf { d.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED }
        val silent = d.extras?.getBoolean(Call.EXTRA_SILENT_RINGING_REQUESTED) == true
        val known = if (conference) null else infos[c]?.takeIf { it.first.raw == raw }
        if (known == null && !conference) resolve(c, raw, label, silent)
        // Пока номер не опознан, подпись сети не показываем (её ещё не сверили со справочником банков); «Конференция» — своя.
        val info = known?.first ?: CallerInfo(raw, null, null, null, null, null, null, false, label.takeIf { conference }, labelOwn = conference)
        return UiCall(c, c.state, info, silent, known?.second,
            d.connectTimeMillis, d.can(Call.Details.CAPABILITY_HOLD), c in pending,
            hd = d.hasProperty(Call.Details.PROPERTY_HIGH_DEF_AUDIO), wifi = d.hasProperty(Call.Details.PROPERTY_WIFI),
            tech = d.extras?.getInt(EXTRA_TECH, -1) ?: -1,
            canMerge = c.conferenceableCalls.isNotEmpty() || d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE),
            members = members, sim = app.phoneapps.calls.sim.Sims.label(d.accountHandle))
    }

    private fun notifyTop() {
        val top = CallState.current
        if (top == null) {
            if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false }
            CallNotifier.cancelCall(this)
        } else {
            val n = CallNotifier.callOrPlain(this, top, settings.fullScreenIncoming)
            if (!foreground && !(top.state == Call.STATE_RINGING && top.silent)) {
                foreground = runCatching {
                    if (Build.VERSION.SDK_INT >= 30) startForeground(CallNotifier.ID_CALL, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
                    else startForeground(CallNotifier.ID_CALL, n)
                }.isSuccess
            }
            if (!CallNotifier.post(this, CallNotifier.ID_CALL, n)) CallNotifier.post(this, CallNotifier.ID_CALL, CallNotifier.plainCall(this, top))
        }
    }

    private fun ringExtras() {
        // Нарастающий звонок силами приложения — пока звонит обычный (не тихий) входящий.
        val ringingLoud = CallState.calls.value.any { it.state == Call.STATE_RINGING && !it.silent }
        if (ringingLoud && settings.rampMode == app.phoneapps.calls.data.RAMP_APP) RingRamp.start(this, settings.rampSeconds) else RingRamp.stop(this)
        // «Всегда со звуком»: телефон на беззвучном или в «Не беспокоить» — играем мелодию сами, пока звонит.
        val vip = CallState.calls.value.firstOrNull { it.state == Call.STATE_RINGING && !it.silent && it.call != null && always.containsKey(it.call) }
        if (vip == null) AlwaysRing.stop(this)
        else if (!AlwaysRing.playing && AlwaysRing.needed(this)) { Log.i(TAG, "always-ring: phone is silent, playing ourselves"); AlwaysRing.start(this, always[vip.call], settings.alwaysVolume) }
    }

    /** Экран гаснет у уха, только когда звук идёт в динамик телефона. */
    private fun updateProx() {
        val active = CallState.calls.value.any { it.state == Call.STATE_ACTIVE || it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
        val earpiece = CallState.audio.value.route == CallAudioState.ROUTE_EARPIECE || CallState.audio.value.route == CallAudioState.ROUTE_WIRED_HEADSET
        if (active && earpiece) {
            // Блокировка снимается сама через 3 часа: в очень долгом разговоре берём её заново.
            if (prox?.isHeld != true) {
                val pm = getSystemService(PowerManager::class.java)
                if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
                    prox = (prox ?: pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "calls:prox").apply { setReferenceCounted(false) })
                        .apply { acquire(PROX_MS) }
                // Без событий звонка updateProx не вызовется: продлеваем блокировку чуть раньше срока.
                scheduleProxRefresh()
            }
        } else releaseProx()
    }

    private val proxRefresh = Runnable { prox?.takeIf { it.isHeld }?.let { it.acquire(PROX_MS); scheduleProxRefresh() } }
    private fun scheduleProxRefresh() { main.removeCallbacks(proxRefresh); main.postDelayed(proxRefresh, PROX_MS - 60_000L) }

    private fun releaseProx() {
        main.removeCallbacks(proxRefresh)
        prox?.let { if (it.isHeld) it.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
        prox = null
    }

    companion object {
        const val TAG = "calls"
        private const val DEFER_MAX_MS = 12_000L
        private const val PROX_MS = 3 * 60 * 60 * 1000L
        /** Ключ TelecomManager.EXTRA_CALL_TECHNOLOGY_TYPE (скрыт в SDK): телефония ставит его, когда у звонка появился настоящий звонок модема. */
        private const val EXTRA_TECH = "android.telecom.extra.CALL_TECHNOLOGY_TYPE"
        private val EARLY = setOf(Call.STATE_NEW, Call.STATE_CONNECTING, Call.STATE_DIALING)
        fun modemDialed(c: Call) = c.details.extras?.containsKey(EXTRA_TECH) == true
    }
}

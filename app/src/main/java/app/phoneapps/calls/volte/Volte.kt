package app.phoneapps.calls.volte

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.util.Log
import app.phoneapps.calls.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.UUID

/** Что с Shizuku: от него зависит, сможет ли приложение включить VoLTE. */
enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

/** Одна SIM на экране. volte/wfc — что сейчас в настройках оператора (null — не узнать), ims — регистрация IMS. */
data class VolteSim(val subId: Int, val slot: Int, val label: String, val selected: Boolean,
                    val volte: Boolean? = null, val wfc: Boolean? = null, val ims: Boolean? = null)

data class VolteState(
    val shizuku: ShizukuState = ShizukuState.NOT_INSTALLED,
    val enabled: Boolean = false,
    val wfc: Boolean = false,
    /** Выбранные SIM; пусто — все активные. */
    val chosen: Set<Int> = emptySet(),
    val sims: List<VolteSim> = emptyList(),
    /** Что делается сейчас («Применяю…»), null — ничего. */
    val busy: String? = null,
    /** Итог последнего действия. */
    val message: String? = null,
)

/**
 * Включение VoLTE (и по желанию VoWiFi) без root, через Shizuku: временная замена настроек оператора
 * (CarrierConfigManager.overrideConfig, persistent = false) для выбранных SIM, плюс VoIMS opt-in и системный
 * переключатель «Звонки по 4G». Замена живёт до перезагрузки; заново её ставит VolteAuto.
 *
 * Порядок: приложение привязывает службу Shizuku [VolteUserService] (процесс shell) → она запускает
 * брокер [VolteBroker] в процессе приложения с правами shell → брокер меняет настройки оператора → через службу
 * выставляются VoIMS и «Звонки по 4G», перезапускается IMS и проверяется его регистрация.
 *
 * Способ (UserService + UiAutomation + overrideConfig) взят из Pixel IMS 1.5.0
 * (https://github.com/kyujin-cho/pixel-volte-patch, GPL-3.0); VoIMS opt-in — из обсуждения #522 того же проекта.
 */
object Volte {
    private const val TAG = "Volte"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHIZUKU_SITE = "https://shizuku.rikka.app/"
    /** Брокеру нужен INSTR_FLAG_NO_RESTART (Android 12+), иначе запуск instrumentation перезапустил бы приложение. */
    val supported get() = !BuildConfig.DEMO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Номер версии контракта IVolteService: Shizuku заменяет запущенную службу другой версии. */
    private const val SERVICE_VERSION = 1
    private const val PERMISSION_REQUEST = 4207
    private const val BIND_TIMEOUT_MS = 15_000L
    private const val BROKER_TIMEOUT_MS = 45_000L
    private const val IMS_WAIT_MS = 30_000L
    /** Служба Shizuku без дела дольше этого — отвязываем, чтобы не держать лишний процесс. */
    private const val SERVICE_IDLE_MS = 60_000L
    /** Сам (без кнопки) приложение применяет не чаще раза в 2 минуты и не больше 4 раз за загрузку. */
    private const val AUTO_MIN_GAP_MS = 2 * 60_000L
    private const val AUTO_MAX_PER_BOOT = 4

    private lateinit var app: Context
    const val PREFS = "volte"
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Одно действие за раз: AMS держит одну instrumentation на процесс. */
    private val lock = Mutex()

    private val _state = MutableStateFlow(VolteState())
    val state: StateFlow<VolteState> = _state

    fun init(ctx: Context) {
        app = ctx.applicationContext
        if (!supported) return
        publishPrefs()
        VolteAuto.createChannel(app)
        // Shizuku передал связь (запустился или поднял процесс приложения): задачу ставим сразу, без корутины —
        // фоновый процесс могут заморозить раньше, чем она запустится. Нужна ли замена, проверит сама задача.
        // Главный путь — VolteShizukuProvider.call(): он срабатывает и в замороженном процессе.
        Shizuku.addBinderReceivedListenerSticky {
            refreshShizuku()
            if (enabled()) VolteAuto.scheduleApply(app, 0)
        }
        Shizuku.addBinderDeadListener { service = null; bindRequested = false; refreshShizuku() }
        Shizuku.addRequestPermissionResultListener { code, result ->
            refreshShizuku()
            if (code == PERMISSION_REQUEST && result == PackageManager.PERMISSION_GRANTED && enabled()) scope.launch { apply(auto = false) }
        }
    }

    // ---------- Настройки ----------

    fun enabled(): Boolean = prefs.getBoolean("enabled", false)
    private fun wfcWanted(): Boolean = prefs.getBoolean("wfc", false)
    private fun chosen(): Set<Int> = prefs.getStringSet("subs", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    private fun publishPrefs() {
        _state.value = _state.value.copy(enabled = enabled(), wfc = wfcWanted(), chosen = chosen())
    }

    /** Включить или выключить автоматику. Включение сразу и применяет; выключение лишь перестаёт следить (замена живёт до перезагрузки). */
    fun setEnabled(v: Boolean) {
        prefs.edit().putBoolean("enabled", v).apply(); publishPrefs()
        if (v) scope.launch { apply(auto = false) } else VolteAuto.cancelAll(app)
    }

    fun setWfc(v: Boolean) {
        prefs.edit().putBoolean("wfc", v).apply(); publishPrefs()
        if (enabled()) scope.launch { apply(auto = false) }
    }

    /** Выбор SIM: пустое множество — все активные. */
    fun setChosen(subs: Set<Int>) {
        prefs.edit().putStringSet("subs", subs.map { it.toString() }.toSet()).apply(); publishPrefs()
        scope.launch { refresh(checkIms = false) }
    }

    // ---------- Shizuku ----------

    fun shizukuInstalled(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true }.getOrDefault(false)

    fun shizukuState(): ShizukuState {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return if (shizukuInstalled(app)) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
        // Sui (модуль Magisk) тоже отвечает как Shizuku — тогда пакета менеджера может и не быть.
        val granted = runCatching { !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        return if (granted) ShizukuState.READY else ShizukuState.NO_PERMISSION
    }

    private fun refreshShizuku() { _state.value = _state.value.copy(shizuku = shizukuState()) }

    /** Запрос разрешения Shizuku. false — Shizuku не спросит (пользователь запретил навсегда): выдать в самом Shizuku. */
    fun requestPermission(): Boolean = runCatching {
        if (Shizuku.shouldShowRequestPermissionRationale()) false else { Shizuku.requestPermission(PERMISSION_REQUEST); true }
    }.getOrDefault(false)

    /** Ждать связи с Shizuku: после загрузки он приходит не сразу. */
    suspend fun awaitShizuku(ms: Long): ShizukuState {
        val end = SystemClock.elapsedRealtime() + ms
        var st = shizukuState()
        while (st == ShizukuState.NOT_RUNNING && SystemClock.elapsedRealtime() < end) { delay(1000); st = shizukuState() }
        _state.value = _state.value.copy(shizuku = st)
        return st
    }

    // ---------- Служба Shizuku ----------

    @Volatile private var service: IVolteService? = null
    @Volatile private var bindRequested = false
    private var waiting = CompletableDeferred<IVolteService>()
    private var idleJob: Job? = null

    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, VolteUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("volte")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE * 100 + SERVICE_VERSION)
            .tag("volte")
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) { bindRequested = false; return }
            val s = IVolteService.Stub.asInterface(binder)
            service = s
            synchronized(this@Volte) { waiting.complete(s) }
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; bindRequested = false }
    }

    private suspend fun service(): IVolteService {
        idleJob?.cancel()
        service?.let { s -> if (s.asBinder().pingBinder()) return s; service = null; bindRequested = false }
        // Две попытки: после обновления приложения или сразу после запуска Shizuku старая служба
        // ещё завершается, и первая привязка может не дождаться ответа.
        repeat(2) { attempt ->
            val wait = synchronized(this) {
                if (waiting.isCompleted) waiting = CompletableDeferred()
                if (!bindRequested) { Shizuku.bindUserService(serviceArgs, connection); bindRequested = true }
                waiting
            }
            try { return withTimeout(BIND_TIMEOUT_MS) { wait.await() } } catch (e: Exception) {
                bindRequested = false
                if (attempt == 0) { runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }; delay(1_000) }
            }
        }
        throw IllegalStateException("служба Shizuku не ответила")
    }

    /** Служба больше не нужна — убрать её процесс (брокер к этому времени уже закончил). */
    private fun releaseLater() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(SERVICE_IDLE_MS)
            if (lock.isLocked) return@launch
            runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            service = null; bindRequested = false
        }
    }

    // ---------- SIM и настройки оператора ----------

    private fun canReadPhone() = app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun activeSims(): List<VolteSim> {
        if (!canReadPhone()) {
            // Без «Телефона» в разрешениях известна только SIM для звонков по умолчанию.
            val def = SubscriptionManager.getDefaultVoiceSubscriptionId()
            return if (def == SubscriptionManager.INVALID_SUBSCRIPTION_ID) emptyList()
            else listOf(VolteSim(def, SubscriptionManager.getSlotIndex(def), "SIM для звонков", true))
        }
        val sm = app.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val chosen = chosen()
        return runCatching { sm.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
            .sortedBy { it.simSlotIndex }
            .map { info ->
                val name = (info.carrierName?.toString() ?: info.displayName?.toString()).orEmpty().ifBlank { "оператор неизвестен" }
                VolteSim(info.subscriptionId, info.simSlotIndex, "SIM ${info.simSlotIndex + 1} · $name", chosen.isEmpty() || info.subscriptionId in chosen)
            }
    }

    /** SIM, к которым применяется функция. */
    private fun targets(): List<VolteSim> = activeSims().filter { it.selected }

    @SuppressLint("MissingPermission")
    private fun carrierConfig(subId: Int): PersistableBundle? {
        if (!canReadPhone()) return null
        return runCatching { app.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(subId) }.getOrNull()
    }

    /** Нужные значения сейчас действуют: true/false, null — не узнать (нет разрешения «Телефон»). */
    private fun effective(subId: Int, cfg: PersistableBundle? = carrierConfig(subId)): Boolean? {
        cfg ?: return null
        val volte = cfg.getBoolean(CarrierConfigManager.KEY_CARRIER_VOLTE_AVAILABLE_BOOL)
        val wfc = !wfcWanted() || cfg.getBoolean(CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL)
        return volte && wfc
    }

    private fun bootId(): Int = runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT) }
        .getOrElse { ((System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000).toInt() }

    /**
     * Нужно ли применить заново: включено, и у выбранной SIM (или у [subId]) замены нет.
     * Если настройки оператора не прочитать — применяем один раз за загрузку.
     */
    fun needsApply(subId: Int?): Boolean {
        if (!supported || !enabled()) return false
        val subs = targets().filter { subId == null || it.subId == subId }
        if (subs.isEmpty()) return false
        val states = subs.map { effective(it.subId) }
        return states.any { it == false } || (states.any { it == null } && prefs.getInt("applied_boot", -1) != bootId())
    }

    /** Значения замены для одной SIM. */
    private fun overridesFor(subId: Int, wfc: Boolean): PersistableBundle = PersistableBundle().apply {
        putBoolean(CarrierConfigManager.KEY_CARRIER_VOLTE_AVAILABLE_BOOL, true)
        // «Звонки по 4G» нельзя менять и по умолчанию они выключены — тогда VoLTE не заработает: открыть переключатель и включить.
        val cfg = carrierConfig(subId)
        if (cfg != null && !cfg.getBoolean(CarrierConfigManager.KEY_EDITABLE_ENHANCED_4G_LTE_BOOL, true) &&
            !cfg.getBoolean(CarrierConfigManager.KEY_ENHANCED_4G_LTE_ON_BY_DEFAULT_BOOL, true)) {
            putBoolean(CarrierConfigManager.KEY_EDITABLE_ENHANCED_4G_LTE_BOOL, true)
            putBoolean(CarrierConfigManager.KEY_HIDE_ENHANCED_4G_LTE_BOOL, false)
            putBoolean(CarrierConfigManager.KEY_ENHANCED_4G_LTE_ON_BY_DEFAULT_BOOL, true)
        }
        if (wfc) {
            // Как в Pixel IMS: VoWiFi доступен, режим можно выбрать в настройках SIM, по умолчанию включён.
            putBoolean(CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL, true)
            putBoolean(CarrierConfigManager.KEY_EDITABLE_WFC_MODE_BOOL, true)
            putBoolean(CarrierConfigManager.KEY_CARRIER_DEFAULT_WFC_IMS_ENABLED_BOOL, true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun inCall(): Boolean = canReadPhone() && runCatching { app.getSystemService(TelecomManager::class.java)?.isInCall == true }.getOrDefault(false)

    // ---------- Действия ----------

    private fun busy(text: String?) { _state.value = _state.value.copy(busy = text) }
    private fun say(text: String?) { _state.value = _state.value.copy(message = text, busy = null) }

    private suspend fun runBroker(svc: IVolteService, req: VolteBroker.Request) {
        val id = UUID.randomUUID().toString()
        VolteBroker.requests[id] = req
        try {
            val args = android.os.Bundle().apply { putString(VolteBroker.ARG_ID, id) }
            val component = ComponentName(app.packageName, VolteBroker::class.java.name)
            svc.startBroker(component, args, Process.myUid() / 100_000)?.let { error("брокер не запущен: $it") }
            val err = withTimeoutOrNull(BROKER_TIMEOUT_MS) { req.done.await() } ?: if (req.done.isCompleted) null else error("брокер не ответил")
            err?.let { error(it) }
        } finally { VolteBroker.requests.remove(id) }
    }

    /**
     * Применить к выбранным SIM. auto — сам, без кнопки: молча, с ограничением частоты, не во время звонка.
     * Возвращает true, если замена поставлена.
     */
    suspend fun apply(auto: Boolean): Boolean = lock.withLock {
        if (!supported) return false
        if (auto) {
            if (!enabled()) return false
            if (inCall()) { VolteAuto.scheduleApply(app, 5 * 60_000L); return false }
            val boot = bootId(); val now = System.currentTimeMillis()
            if (prefs.getInt("auto_boot", -1) != boot) prefs.edit().putInt("auto_boot", boot).putInt("auto_count", 0).apply()
            if (prefs.getInt("auto_count", 0) >= AUTO_MAX_PER_BOOT || now - prefs.getLong("auto_last", 0) < AUTO_MIN_GAP_MS) return false
            prefs.edit().putInt("auto_count", prefs.getInt("auto_count", 0) + 1).putLong("auto_last", now).apply()
        }
        busy("Применяю…")
        try {
            if (!auto && inCall()) { say("Идёт звонок — примените после разговора"); return false }
            val st = shizukuState().also { _state.value = _state.value.copy(shizuku = it) }
            if (st != ShizukuState.READY) { say(shizukuHint(st)); return false }
            val subs = targets()
            if (subs.isEmpty()) { say("Нет активных SIM"); return false }
            val wfc = wfcWanted()
            val svc = service()
            // VoWiFi выключили после того, как он был применён: сначала сбросить замену, иначе его значения останутся.
            val clearFirst = prefs.getBoolean("applied_wfc", false) && !wfc
            runBroker(svc, VolteBroker.Request(subs.map { it.subId to overridesFor(it.subId, wfc) }, clearFirst))
            prefs.edit().putBoolean("applied_wfc", wfc).putInt("applied_boot", bootId()).apply()
            for (s in subs) {
                // Дополнительно, ошибки не мешают: VoIMS opt-in и «Звонки по 4G» хранятся в базе подписок и переживают перезагрузку.
                svc.setVoimsOptIn(s.subId, 1)?.let { Log.i(TAG, "VoIMS opt-in, SIM ${s.slot + 1}: $it") }
                svc.setAdvancedCalling(s.subId, true)?.let { Log.i(TAG, "volte_vt_enabled, SIM ${s.slot + 1}: $it") }
                svc.resetIms(s.slot)?.let { Log.i(TAG, "resetIms, SIM ${s.slot + 1}: $it") }
            }
            busy("Жду регистрации IMS…")
            val ims = waitIms(svc, subs.map { it.subId })
            refresh(checkIms = false, ims = ims)
            VolteAuto.cancelNotice(app)
            say(resultLine(subs, ims, wfc))
            return true
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "apply: $e")
            say("Не получилось: " + (e.message ?: e.javaClass.simpleName))
            return false
        } finally { busy(null); releaseLater() }
    }

    /** «Вернуть как было»: убрать замену на всех активных SIM, VoIMS opt-in = 0, автоматику выключить. */
    suspend fun reset(): Boolean = lock.withLock {
        if (!supported) return false
        busy("Возвращаю…")
        // Выключаем сразу: иначе следующее изменение настроек оператора вернуло бы замену.
        prefs.edit().putBoolean("enabled", false).putBoolean("applied_wfc", false).remove("applied_boot").apply(); publishPrefs()
        VolteAuto.cancelAll(app)
        try {
            if (inCall()) { say("Идёт звонок — верните после разговора"); return false }
            val st = shizukuState().also { _state.value = _state.value.copy(shizuku = it) }
            if (st != ShizukuState.READY) { say(shizukuHint(st) + ". Замена и так пропадёт после перезагрузки."); return false }
            val subs = activeSims()
            if (subs.isEmpty()) { say("Нет активных SIM"); return false }
            val svc = service()
            runBroker(svc, VolteBroker.Request(subs.map { it.subId to null }, false))
            for (s in subs) {
                svc.setVoimsOptIn(s.subId, 0)?.let { Log.i(TAG, "VoIMS opt-out, SIM ${s.slot + 1}: $it") }
                svc.resetIms(s.slot)?.let { Log.i(TAG, "resetIms, SIM ${s.slot + 1}: $it") }
            }
            delay(3000)
            refresh(checkIms = false, ims = subs.associate { it.subId to svc.imsRegistered(it.subId).toIms() })
            say("Настройки оператора возвращены")
            return true
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            say("Не получилось: " + (e.message ?: e.javaClass.simpleName))
            return false
        } finally { busy(null); releaseLater() }
    }

    /** Обновить экран: Shizuku, SIM, настройки оператора и (если можно) регистрацию IMS. */
    suspend fun refresh(checkIms: Boolean = true, ims: Map<Int, Boolean?>? = null) {
        if (!supported) return
        publishPrefs()
        val st = shizukuState()
        var imsNow = ims
        if (imsNow == null && checkIms && st == ShizukuState.READY && !lock.isLocked) {
            imsNow = runCatching { val svc = service(); activeSims().associate { it.subId to svc.imsRegistered(it.subId).toIms() } }
                .getOrNull().also { releaseLater() }
        }
        val old = _state.value.sims.associateBy { it.subId }
        val sims = activeSims().map { s ->
            val cfg = carrierConfig(s.subId)
            s.copy(volte = cfg?.getBoolean(CarrierConfigManager.KEY_CARRIER_VOLTE_AVAILABLE_BOOL),
                wfc = cfg?.getBoolean(CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL),
                ims = if (imsNow != null) imsNow[s.subId] else old[s.subId]?.ims)
        }
        _state.value = _state.value.copy(shizuku = st, sims = sims)
    }

    private fun Int.toIms(): Boolean? = when (this) { 1 -> true; 0 -> false; else -> null }

    /** Ждать регистрации IMS на всех SIM до 30 с (сначала 3 с, пока IMS перезапускается). */
    private suspend fun waitIms(svc: IVolteService, subs: List<Int>): Map<Int, Boolean?> {
        delay(3000)
        val end = SystemClock.elapsedRealtime() + IMS_WAIT_MS
        var res: Map<Int, Boolean?>
        while (true) {
            res = subs.associateWith { svc.imsRegistered(it).toIms() }
            if (res.values.all { it == true } || SystemClock.elapsedRealtime() >= end) return res
            delay(2000)
        }
    }

    private fun resultLine(subs: List<VolteSim>, ims: Map<Int, Boolean?>, wfc: Boolean): String {
        val head = if (wfc) "VoLTE и VoWiFi применены" else "VoLTE применён"
        val per = subs.joinToString("; ") { s ->
            s.label + ": " + when (ims[s.subId]) { true -> "IMS зарегистрирован"; false -> "IMS не зарегистрирован"; null -> "IMS не узнать" }
        }
        return "$head. $per"
    }

    fun shizukuHint(st: ShizukuState): String = when (st) {
        ShizukuState.NOT_INSTALLED -> "Shizuku не установлен"
        ShizukuState.NOT_RUNNING -> "Shizuku не запущен"
        ShizukuState.NO_PERMISSION -> "Нет разрешения Shizuku"
        ShizukuState.READY -> "Shizuku готов"
    }
}

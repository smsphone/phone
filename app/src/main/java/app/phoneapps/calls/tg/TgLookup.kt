package app.phoneapps.calls.tg

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Состояние входа в Telegram. */
sealed interface TgState {
    /** api_id / api_hash ещё не введены. */
    data object NOT_CONFIGURED : TgState
    /** TDLib запускается / ждём ответа сервера. */
    data object STARTING : TgState
    data object WAIT_PHONE : TgState
    data object WAIT_CODE : TgState
    data object WAIT_PASSWORD : TgState
    /** Telegram просит почту для входа (бывает у новых входов). */
    data object WAIT_EMAIL : TgState
    data object WAIT_EMAIL_CODE : TgState
    data object READY : TgState
    /** Вход выполнен, но поиск выключен переключателем. */
    data object DISABLED : TgState
    data class ERROR(val msg: String) : TgState
}

/**
 * Имя человека из Telegram по номеру — через собственный аккаунт пользователя (TDLib, официальный API).
 *
 * Правила: только searchUserByPhoneNumber (контакт не добавляется; importContacts не используется), только для номеров,
 * которые передал вызывающий; один сетевой запрос на номер раз в 7 дней; не больше 20 сетевых запросов в час на всё;
 * при FLOOD_WAIT — пауза, сколько сказал Telegram. Номера уходят только на серверы Telegram, в logcat ничего не пишется.
 * TDLib запускается лениво (только если вход выполнен и поиск включён) и закрывается через 5 минут простоя.
 */
object TgLookup {
    private const val IDLE_MS = 5 * 60_000L
    private const val READY_WAIT_MS = 20_000L

    private lateinit var app: Context
    private val inited = AtomicBoolean(false)
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<TgState>(TgState.NOT_CONFIGURED)
    val state: StateFlow<TgState> = _state
    private val _found = MutableSharedFlow<String>(extraBufferCapacity = 64)
    /** Цифры номера, по которому закончился поиск в фоне (ответ уже в кеше: перечитайте [cached]). */
    val found: SharedFlow<String> = _found

    /** Подсказка к шагу входа (куда пришёл код, подсказка пароля). */
    internal val hint = MutableStateFlow<String?>(null)
    /** Последняя ошибка действия на экране входа. */
    internal val lastError = MutableStateFlow<String?>(null)
    internal val me = MutableStateFlow<String?>(null)
    internal val enabled = MutableStateFlow(true)

    private lateinit var config: TgConfig
    private lateinit var store: TgStore
    private lateinit var session: TgSession
    private val mem = ConcurrentHashMap<String, TgResult>()
    @Volatile private var warmed = false
    private val limiter = TgRateLimiter()
    private val inflight = ConcurrentHashMap<String, Deferred<TgResult>>()
    @Volatile private var idleJob: Job? = null
    @Volatile private var loggingOut = false

    /** Дёшево: читает маленький файл флагов; TDLib не запускается. Можно звать сколько угодно раз. */
    fun init(ctx: Context) {
        if (!inited.compareAndSet(false, true)) return
        app = ctx.applicationContext
        config = TgConfig(app)
        store = TgStore(app)
        session = TgSession(app, ::onAuth)
        me.value = config.me
        enabled.value = config.enabled
        _state.value = idleState()
        scope.launch { warm() }
    }

    private fun warm() {
        runCatching {
            val now = System.currentTimeMillis()
            store.trim(now)
            limiter.load(store.stamps(), store.getLong("flood_until"))
            for ((d, r) in store.recent(500)) mem.putIfAbsent(d, r)
        }
        warmed = true
    }

    internal val configured get() = TgSecrets.exists(app)
    /** Вход выполнен и поиск включён. */
    private val active get() = inited.get() && config.loggedIn && config.enabled && !session.nativeMissing

    private fun idleState(): TgState = when {
        !TgSecrets.exists(app) -> TgState.NOT_CONFIGURED
        session.nativeMissing -> TgState.ERROR("Библиотека Telegram не работает на этом процессоре.")
        !config.loggedIn -> TgState.WAIT_PHONE
        !config.enabled -> TgState.DISABLED
        else -> TgState.READY
    }

    /** Для ContentProvider: почему ответа не будет (или null — можно искать). */
    internal fun unavailableStatus(): String? = when {
        !inited.get() -> TgStatus.ERROR
        !TgSecrets.exists(app) || !config.loggedIn -> TgStatus.NOT_LOGGED_IN
        !config.enabled -> TgStatus.DISABLED
        session.nativeMissing -> TgStatus.ERROR
        else -> null
    }

    // ---------- Поиск ----------

    /** Только память/SQLite, без сети. null — ответа нет (или вход не выполнен / поиск выключен). */
    fun cached(e164Digits: String): TgResult? {
        if (!active) return null
        val d = TgNumbers.normalize(e164Digits) ?: return null
        return fresh(d)
    }

    private fun fresh(d: String): TgResult? {
        val now = System.currentTimeMillis()
        val r = mem[d] ?: if (warmed) null else runCatching { store.get(d) }.getOrNull()?.also { mem.putIfAbsent(d, it) }
        return r?.takeIf { TgCachePolicy.isFresh(it, now) }
    }

    /** Кеш → сеть (с лимитами). null — вход не выполнен / поиск выключен / не уложились в [timeoutMs] (поиск тогда идёт дальше в фоне, конец — в [found]). */
    suspend fun lookup(e164Digits: String, timeoutMs: Long = 2500): TgResult? {
        if (!active) return null
        val d = TgNumbers.normalize(e164Digits) ?: return null
        fresh(d)?.let { return it }
        val job = start(d)
        return withTimeoutOrNull(timeoutMs.coerceAtLeast(0)) { job.await() }
    }

    /** Запустить поиск в фоне и не ждать (кеш и лимиты соблюдаются). */
    fun request(e164Digits: String) {
        if (!active) return
        val d = TgNumbers.normalize(e164Digits) ?: return
        if (fresh(d) == null) start(d)
    }

    private fun start(d: String): Deferred<TgResult> {
        inflight[d]?.let { return it }
        val job = scope.async(start = CoroutineStart.LAZY) { runLookup(d) }
        val existing = inflight.putIfAbsent(d, job)
        if (existing != null) { job.cancel(); return existing }
        job.invokeOnCompletion { inflight.remove(d, job) }
        job.start()
        return job
    }

    private suspend fun runLookup(d: String): TgResult {
        idleJob?.cancel()
        try {
            fresh(d)?.let { return it }
            val t0 = System.currentTimeMillis()
            if (limiter.floodUntil > t0) return publish(d, TgResult(TgStatus.RATE_LIMITED, null, null, t0))
            if (!ensureReady()) return publish(d, TgResult(TgStatus.ERROR, null, null, System.currentTimeMillis()), persist = false)

            // 1) Без сети: TDLib могла уже знать этого человека.
            runCatching { session.send(TdApi.SearchUserByPhoneNumber(d, true)) }.getOrNull()?.let { u ->
                fromUser(u, System.currentTimeMillis())?.let { return publish(d, it) }
            }

            // 2) Сеть — только в пределах лимита.
            val now = System.currentTimeMillis()
            if (!limiter.tryAcquire(now)) return publish(d, TgResult(TgStatus.RATE_LIMITED, null, null, now))
            runCatching { store.addStamp(now) }
            return try {
                val u = session.send(TdApi.SearchUserByPhoneNumber(d, false))
                publish(d, fromUser(u, now) ?: TgResult(TgStatus.NOT_FOUND, null, null, now))
            } catch (e: TgException) {
                when (val k = TgErrors.classify(e.code, e.message)) {
                    TgErrors.Kind.NotFound -> publish(d, TgResult(TgStatus.NOT_FOUND, null, null, now))
                    is TgErrors.Kind.Flood -> {
                        limiter.onFloodWait(now, k.seconds)
                        runCatching { store.putLong("flood_until", limiter.floodUntil) }
                        publish(d, TgResult(TgStatus.RATE_LIMITED, null, null, now))
                    }
                    TgErrors.Kind.AuthLost -> { sessionLost(); publish(d, TgResult(TgStatus.ERROR, null, null, now), persist = false) }
                    TgErrors.Kind.Transient -> publish(d, TgResult(TgStatus.ERROR, null, null, now))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return publish(d, TgResult(TgStatus.ERROR, null, null, System.currentTimeMillis()))
        } finally {
            scheduleIdle()
        }
    }

    private fun fromUser(u: TdApi.User, now: Long): TgResult? {
        if (u.type is TdApi.UserTypeDeleted) return null
        val name = TgText.displayName(u.firstName, u.lastName)
        val username = TgText.username(u.usernames?.activeUsernames?.firstOrNull())
        if (name == null && username == null) return null
        return TgResult(TgStatus.FOUND, name, username, now)
    }

    private fun publish(d: String, r: TgResult, persist: Boolean = TgCachePolicy.persist(r.status)): TgResult {
        mem[d] = r
        if (persist) runCatching { store.put(d, r) }
        _found.tryEmit(d)
        return r
    }

    private suspend fun ensureReady(): Boolean {
        if (!active) return false
        if (session.auth.value is TdApi.AuthorizationStateReady && session.running) return true
        // Клиент как раз закрывается после простоя — дождаться конца и поднять заново.
        val cur = session.auth.value
        if (session.running && (cur is TdApi.AuthorizationStateClosing || cur is TdApi.AuthorizationStateLoggingOut)) {
            withTimeoutOrNull(5_000) { session.auth.first { it is TdApi.AuthorizationStateClosed } }
        }
        if (!session.ensureStarted()) { _state.value = idleState(); return false }
        val st = withTimeoutOrNull(READY_WAIT_MS) {
            session.auth.first { it != null && it !is TdApi.AuthorizationStateWaitTdlibParameters }
        }
        return st is TdApi.AuthorizationStateReady
    }

    private fun scheduleIdle() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_MS)
            if (inflight.isEmpty() && config.loggedIn) session.close()
        }
    }

    // ---------- Вход ----------

    private fun onAuth(st: TdApi.AuthorizationState) {
        when (st) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> _state.value = TgState.STARTING
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                if (config.loggedIn) sessionLost()
                hint.value = null; _state.value = TgState.WAIT_PHONE
            }
            is TdApi.AuthorizationStateWaitCode -> { hint.value = codeHint(st.codeInfo); _state.value = TgState.WAIT_CODE }
            is TdApi.AuthorizationStateWaitPassword -> {
                hint.value = st.passwordHint?.takeIf { it.isNotBlank() }?.let { "Подсказка: $it" }
                _state.value = TgState.WAIT_PASSWORD
            }
            is TdApi.AuthorizationStateWaitEmailAddress -> { hint.value = null; _state.value = TgState.WAIT_EMAIL }
            is TdApi.AuthorizationStateWaitEmailCode -> {
                hint.value = st.codeInfo?.emailAddressPattern?.let { "Код отправлен на $it" }
                _state.value = TgState.WAIT_EMAIL_CODE
            }
            is TdApi.AuthorizationStateWaitRegistration ->
                _state.value = TgState.ERROR("С этим номером нет аккаунта Telegram. Зарегистрируйтесь в приложении Telegram, потом войдите здесь.")
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
                _state.value = TgState.ERROR("Telegram просит подтвердить вход на другом устройстве — здесь это не поддерживается.")
            is TdApi.AuthorizationStateWaitPremiumPurchase ->
                _state.value = TgState.ERROR("Telegram требует Premium для входа с этого номера.")
            is TdApi.AuthorizationStateReady -> {
                hint.value = null; lastError.value = null
                if (!config.loggedIn) config.update(loggedIn = true)
                _state.value = idleState()
                scope.launch {
                    runCatching { session.send(TdApi.GetMe()) }.getOrNull()?.let { u ->
                        val n = TgText.displayName(u.firstName, u.lastName)
                        config.update(me = n); me.value = n
                    }
                }
                scheduleIdle()
            }
            is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> {}
            is TdApi.AuthorizationStateClosed -> {
                // Закрыли не мы и не «Выйти» — значит, сеанс завершили на сервере (например, в «Устройствах» Telegram).
                if (!session.closingOnPurpose && !loggingOut && config.loggedIn) sessionLost()
                if (!loggingOut) _state.value = idleState()
            }
        }
    }

    /** Ошибка на старте TDLib (неверные api_id/api_hash и т. п.). */
    internal fun onSessionError(code: Int, message: String?) {
        _state.value = TgState.ERROR(TgErrors.human(code, message))
    }

    private fun sessionLost() {
        config.update(loggedIn = false, me = null); me.value = null
        mem.clear(); runCatching { store.clearLookups() }
        _state.value = idleState()
    }

    private fun codeHint(i: TdApi.AuthenticationCodeInfo?): String? = when (i?.type) {
        is TdApi.AuthenticationCodeTypeTelegramMessage -> "Код отправлен в Telegram на другом вашем устройстве."
        is TdApi.AuthenticationCodeTypeSms, is TdApi.AuthenticationCodeTypeSmsWord, is TdApi.AuthenticationCodeTypeSmsPhrase -> "Код придёт по SMS."
        is TdApi.AuthenticationCodeTypeCall -> "Код продиктуют по телефону."
        is TdApi.AuthenticationCodeTypeFlashCall, is TdApi.AuthenticationCodeTypeMissedCall -> "Код — последние цифры номера, который позвонит."
        is TdApi.AuthenticationCodeTypeFragment -> "Код придёт в Fragment."
        else -> null
    }

    /** Сохранить api_id/api_hash и начать вход. Возвращает текст ошибки или null. */
    internal fun configure(apiIdText: String, apiHashText: String): String? {
        val id = apiIdText.trim().toIntOrNull()?.takeIf { it > 0 } ?: return "api_id — это число с my.telegram.org."
        val hash = apiHashText.trim().lowercase()
        if (!Regex("[0-9a-f]{32}").matches(hash)) return "api_hash — 32 символа (цифры и буквы a–f)."
        runCatching { TgSecrets.save(app, id, hash) }.onFailure { return "Не удалось сохранить ключи." }
        lastError.value = null
        startLogin()
        return null
    }

    /** Экран входа открыт: поднять TDLib, чтобы она сказала, какой шаг нужен. */
    internal fun startLogin() {
        if (!configured || config.loggedIn) { _state.value = idleState(); return }
        if (session.running) return
        _state.value = TgState.STARTING
        if (!session.ensureStarted()) _state.value = idleState()
    }

    internal suspend fun submitPhone(raw: String) = act {
        val d = TgNumbers.fromUserInput(raw) ?: throw TgException(400, "PHONE_NUMBER_INVALID")
        session.send(TdApi.SetAuthenticationPhoneNumber("+$d", null))
    }
    internal suspend fun submitCode(code: String) = act { session.send(TdApi.CheckAuthenticationCode(code.filter(Char::isDigit))) }
    internal suspend fun submitPassword(pw: String) = act { session.send(TdApi.CheckAuthenticationPassword(pw)) }
    internal suspend fun submitEmail(email: String) = act { session.send(TdApi.SetAuthenticationEmailAddress(email.trim())) }
    internal suspend fun submitEmailCode(code: String) =
        act { session.send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(code.trim()))) }

    private suspend fun act(block: suspend () -> Unit): Boolean {
        lastError.value = null
        return try { block(); true } catch (e: TgException) {
            lastError.value = TgErrors.human(e.code, e.message); false
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {
            lastError.value = "Не получилось. Проверьте интернет."; false
        }
    }

    // ---------- Настройки ----------

    internal fun setEnabled(on: Boolean) {
        config.update(enabled = on); enabled.value = on
        if (!on) session.close()
        _state.value = idleState()
    }

    /** «Очистить кеш»: ответы забываются (лимит запросов в час при этом не сбрасывается). */
    internal fun clearCache() {
        mem.clear(); runCatching { store.clearLookups() }
    }

    internal fun recent(limit: Int = 50): List<Pair<String, TgResult>> = runCatching { store.recent(limit) }.getOrDefault(emptyList())
    internal fun usedThisHour(): Int = limiter.usedInWindow(System.currentTimeMillis())
    internal val maxPerHour get() = limiter.maxPerWindow
    internal fun floodUntil(): Long = limiter.floodUntil.takeIf { it > System.currentTimeMillis() } ?: 0L

    /** «Выйти»: выход из аккаунта на сервере (если есть сеть) и удаление всего: ключей, базы TDLib, кеша. */
    internal suspend fun logoutAndWipe() {
        loggingOut = true
        try {
            if (config.loggedIn && TgSecrets.exists(app)) {
                if (!session.running) session.ensureStarted()
                withTimeoutOrNull(10_000) {
                    session.auth.first { it != null && it !is TdApi.AuthorizationStateWaitTdlibParameters }
                    session.logOut()
                    session.auth.first { it is TdApi.AuthorizationStateClosed }
                }
            }
            if (session.running) {
                session.close()
                withTimeoutOrNull(5_000) { session.auth.first { it is TdApi.AuthorizationStateClosed } }
            }
            wipe()
        } finally {
            loggingOut = false
            _state.value = idleState()
        }
    }

    private fun wipe() {
        idleJob?.cancel()
        mem.clear(); limiter.reset()
        runCatching { store.wipeAll() }
        TgFiles.tdlib(app).deleteRecursively()
        TgSecrets.wipe(app)
        config.wipe()
        me.value = null; enabled.value = true; hint.value = null; lastError.value = null
    }
}

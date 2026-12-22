package app.phoneapps.calls

import android.app.Application
import android.content.Context
import android.os.StrictMode
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.LocalStore
import app.phoneapps.calls.data.SettingsRepo
import app.phoneapps.calls.incall.CallNotifier
import app.phoneapps.calls.incall.guard
import app.phoneapps.calls.smart.BankBook
import app.phoneapps.calls.smart.Identify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Зависимости приложения в одном месте. Создаётся один раз в CallsApp, без DI-фреймворка, чтобы старт был быстрым. */
class AppContainer(ctx: Context) {
    val app: Context = ctx.applicationContext
    /** Фоновые задачи уровня приложения (живут, пока жив процесс). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings = SettingsRepo(app)
    val store = LocalStore(app)
    val book: BankBook by lazy { BankBook(app.assets.open("bank_official.json").bufferedReader().use { it.readText() }) }
    val identify: Identify by lazy { Identify(app, book, store) }
    /** Настройки для экранов: одна подписка на DataStore на всё приложение, последнее значение всегда под рукой. */
    val settingsState: StateFlow<AppSettings> = settings.flow.stateIn(scope, SharingStarted.Eagerly, AppSettings())
}

/**
 * Тонкий доступ к AppContainer для кода без Application под рукой (службы, приёмники, composable).
 * Новый код может брать контейнер напрямую: (application as CallsApp).container.
 */
object Graph {
    lateinit var container: AppContainer; private set
    val app: Context get() = container.app
    val settings: SettingsRepo get() = container.settings
    val settingsState: StateFlow<AppSettings> get() = container.settingsState
    val store: LocalStore get() = container.store
    val book: BankBook get() = container.book
    val identify: Identify get() = container.identify
    val scope: CoroutineScope get() = container.scope

    fun init(c: AppContainer) { container = c }
}

class CallsApp : Application() {
    lateinit var container: AppContainer; private set

    override fun onCreate() {
        super.onCreate()
        // Только в debug: чтение диска/сети в главном потоке и утечки — в logcat. В release StrictMode не включается.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
        }
        // Прошлый процесс умер посреди звонка? Тогда звонок покажет простой экран.
        app.phoneapps.calls.incall.CrashGuard.check(this)
        // Необязательное — под guard: сбой в оформлении, Telegram или обновлениях не должен мешать принять звонок.
        guard("looks") { app.phoneapps.calls.ui.Looks.init(this) }
        app.phoneapps.calls.data.AvatarStore.init(this)
        app.phoneapps.calls.data.HiddenContacts.init(this)
        container = AppContainer(this)
        Graph.init(container)
        guard("ramp") { app.phoneapps.calls.incall.RingRamp.restore(this) }
        // Громкость, оставленная «Всегда со звуком» до падения процесса, возвращается на место.
        guard("always-ring") { app.phoneapps.calls.incall.AlwaysRing.restore(this) }
        CallNotifier.createChannels(this)
        app.phoneapps.calls.smart.NumPlan.init(this)
        app.phoneapps.calls.smart.PhoneDb.init(this)
        // Имена из Telegram: TDLib запускается только после входа и при включённой настройке.
        guard("telegram") { app.phoneapps.calls.tg.TgLookup.init(this) }
        // Обновления «Телефона» из своего репозитория.
        guard("updater") { app.phoneapps.calls.update.Updater.init(this) }
        // VoLTE через Shizuku: заново после перезагрузки, как только Shizuku доступен (в демо-сборке выключено).
        guard("volte") { app.phoneapps.calls.volte.Volte.init(this) }
        guard("recorder") { app.phoneapps.calls.record.CallRecorder.init(this) }
        app.phoneapps.calls.data.TelegramNames.cachedOrRequest = { d, ask ->
            app.phoneapps.calls.tg.TgLookup.cached(d)?.let { app.phoneapps.calls.data.TgName(it.status.toString(), it.name, it.username, it.checkedAt) }
                ?: run { if (ask && !app.phoneapps.calls.incall.CrashGuard.safe) app.phoneapps.calls.tg.TgLookup.request(d); null }
        }
        val scope = container.scope
        scope.launch { app.phoneapps.calls.tg.TgLookup.found.collect { app.phoneapps.calls.data.TelegramNames.notifyFound(it) } }
        scope.launch { app.phoneapps.calls.smart.PhoneDb.lookup("+74950000000") }
        // Реестр нумерации грузим заранее в фоне, чтобы первый звонок не ждал чтения файла.
        scope.launch { app.phoneapps.calls.smart.NumPlan.lookup("+74950000000") }
        // Фото из папки avatars_import пишутся и в контакты телефона — только при включённой настройке (проверка в AvatarImport).
        if (!BuildConfig.DEMO) scope.launch { app.phoneapps.calls.data.AvatarImport.run(this@CallsApp) }
        // «Компьютер» переехал в «Сообщения»: один раз убрать его старые данные из звонилки.
        // Старый «Компьютер» звонилки (до 0.12): перенос — сразу, отключение на сервере — в фоне (LegacyPc).
        scope.launch { app.phoneapps.calls.peer.LegacyPc.cleanup(this@CallsApp) }
        // Книга контактов изменилась (новый, переименованный, удалённый): кеш опознавания устарел.
        if (!BuildConfig.DEMO) runCatching {
            contentResolver.registerContentObserver(android.provider.ContactsContract.Contacts.CONTENT_URI, true,
                object : android.database.ContentObserver(null) { // без Handler: вызывается в потоке binder, не в главном
                    override fun onChange(selfChange: Boolean) {
                        container.identify.clearCache()
                        app.phoneapps.calls.ui.ContactPhotos.clearNumbers()
                    }
                })
        }
        // Скрытые контакты изменились: сбросить кеши опознавания и сообщить «Сообщениям» (они перечитают имена).
        scope.launch {
            app.phoneapps.calls.data.HiddenContacts.store.all.drop(1).collect {
                container.identify.clearCache()
                app.phoneapps.calls.ui.ContactPhotos.clearNumbers()
                app.phoneapps.calls.data.NumberInfoProvider.notifyChanged(this@CallsApp)
            }
        }
    }
}

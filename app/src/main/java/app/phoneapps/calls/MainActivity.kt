package app.phoneapps.calls

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.ui.home.ContactsTab
import app.phoneapps.calls.ui.home.DialSheet
import app.phoneapps.calls.ui.home.HomeViewModel
import app.phoneapps.calls.ui.home.NumberSheet
import app.phoneapps.calls.ui.home.RecentsTab
import app.phoneapps.calls.ui.home.SettingsScreen
import app.phoneapps.calls.ui.home.SilentTab
import app.phoneapps.calls.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    companion object {
        /** Новый контакт с номером: extra "phone", "hidden" — скрытый (только в звонилке). */
        const val ACTION_ADD_CONTACT = "app.phoneapps.calls.ADD_CONTACT"
        /** Ключ процесса: «hidden» действует только с ним, чужое приложение его не знает. */
        private val TOKEN = java.util.UUID.randomUUID().toString()
        private const val EXTRA_TOKEN = "token"

        /** Намерение «Новый контакт» изнутри звонилки; скрытый — с ключом процесса. */
        fun addContactIntent(ctx: android.content.Context, phone: String, hidden: Boolean): Intent =
            Intent(ctx, MainActivity::class.java).setAction(ACTION_ADD_CONTACT).putExtra("phone", phone)
                .apply { if (hidden) putExtra("hidden", true).putExtra(EXTRA_TOKEN, TOKEN) }
        const val EXTRA_TAB = "open_tab"
        /** Из уведомления «Доступно обновление»: открыть Настройки → Обновления. */
        const val EXTRA_UPDATES = "open_updates"
    }
    private val dialNumber = mutableStateOf<String?>(null)
    /** Номер в наборе пришёл ссылкой tel: извне (а не набран здесь): служебный код тогда — только после подтверждения. */
    private val dialFromLink = mutableStateOf(false)
    private val addContact = mutableStateOf<Pair<String, Boolean>?>(null)
    /** Открыть вкладку (из уведомления о пропущенном — «Недавние»). */
    private val openTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            // Настройки — общий StateFlow из AppContainer, а не новая подписка на DataStore в каждом экране.
            val s by Graph.settingsState.collectAsStateWithLifecycle()
            AppTheme(s) { Home(s, dialNumber, dialFromLink, addContact, openTab); app.phoneapps.calls.ui.CallPauseDialog() }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onResume() {
        super.onResume(); app.phoneapps.calls.update.Updater.uiVisible = true
        // SIM могли включить или выключить в настройках телефона, пока приложение было свёрнуто.
        Graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.phoneapps.calls.sim.Sims.refresh(applicationContext) }
    }
    override fun onPause() { app.phoneapps.calls.update.Updater.uiVisible = false; super.onPause() }
    /** Ушли из приложения во время отсчёта — звонок не начинаем (поворот экрана отсчёт не прерывает). */
    override fun onStop() { if (!isChangingConfigurations) app.phoneapps.calls.ui.CallPause.leave(own = false); super.onStop() }

    private fun handle(i: Intent?) {
        // Номер из чужой ссылки: только tel:, только цифры и + * # , ; (невидимые и управляющие символы убираются).
        if ((i?.action == Intent.ACTION_DIAL || i?.action == Intent.ACTION_VIEW) && (i.data == null || i.data?.scheme == "tel")) {
            dialNumber.value = app.phoneapps.calls.smart.Numbers.cleanDial(i.data?.schemeSpecificPart)
            dialFromLink.value = i.data != null
        }
        i?.getStringExtra(EXTRA_TAB)?.let { openTab.value = it }
        if (i?.getBooleanExtra(EXTRA_UPDATES, false) == true) openTab.value = "SETTINGS_UPDATES"
        if (i?.action == ACTION_ADD_CONTACT) i.getStringExtra("phone")?.takeIf { it.isNotBlank() }?.let { phone ->
            val hidden = i.getBooleanExtra("hidden", false)
            // Скрытый контакт — только из самой звонилки: без ключа процесса такой запрос не открываем.
            if (hidden && i.getStringExtra(EXTRA_TOKEN) != TOKEN) return@let
            addContact.value = phone to hidden
        }
    }
}

/** Редактор контакта (пока системный; свой — в работе). */
fun editContact(ctx: android.content.Context, id: Long) {
    if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return }
    runCatching { ctx.startActivity(Intent(Intent.ACTION_EDIT, android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Contacts.CONTENT_URI, id))) }
}

/** Сразу передать звонок системе; нажатия в приложении идут через ui/CallPause.kt (requestCall). sim — линия, выбранная для этого звонка; null — SIM по умолчанию из настроек телефона (или вопрос на экране разговора). */
fun placeCall(ctx: android.content.Context, number: String, sim: android.telecom.PhoneAccountHandle? = null) {
    val n = number.trim()
    if (n.isEmpty()) return
    // Демо-сборка: звонок не совершается.
    if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return }
    runCatching { ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", n, null),
        Bundle().apply { if (sim != null) putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim) }) }
        .onFailure { Toast.makeText(ctx, "Не удалось позвонить: " + (it.message ?: "нет разрешения"), Toast.LENGTH_LONG).show() }
}

private enum class Tab(val title: String) { RECENT("Недавние"), CONTACTS("Контакты"), SILENT("Тихие") }

private object PermAsk { var asked = false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(s: AppSettings, dialNumber: MutableState<String?>, dialFromLink: MutableState<Boolean>, addContact: MutableState<Pair<String, Boolean>?>, openTab: MutableState<String?>) {
    val ctx = LocalContext.current
    val roles = ctx.getSystemService(RoleManager::class.java)
    // Демо-сборка ведёт себя как звонилка по умолчанию: без карточки «Сделать звонилкой» и запроса роли.
    fun dialerRole() = app.phoneapps.calls.BuildConfig.DEMO || roles.isRoleHeld(RoleManager.ROLE_DIALER)
    var isDialer by remember { mutableStateOf(dialerRole()) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { isDialer = dialerRole() }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    // null — пользователь ещё не переключал вкладку: открыта та, что выбрана в Настройках («При запуске открывать»).
    var tabPicked by rememberSaveable { mutableStateOf<Tab?>(null) }
    val tab = tabPicked ?: runCatching { Tab.valueOf(s.startTab) }.getOrDefault(Tab.RECENT)
    LaunchedEffect(openTab.value) { openTab.value?.takeIf { !it.startsWith("SETTINGS_") }?.let { t -> runCatching { Tab.valueOf(t) }.getOrNull()?.let { tabPicked = it }; openTab.value = null } }
    var editId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Новый скрытый контакт: свой редактор, сохранение в хранилище звонилки.
    var newHidden by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(settings) { settings = false }
    // Вышли из Настроек — подстраница не должна открыться сама при следующем входе.
    LaunchedEffect(settings) { if (!settings) app.phoneapps.calls.ui.home.settingsPage.value = null }
    // Подстраница Настроек из уведомления: «Обновления» или «Звонки по LTE».
    LaunchedEffect(openTab.value) {
        val page = when (openTab.value) { "SETTINGS_UPDATES" -> "updates"; "SETTINGS_VOLTE" -> "volte"; else -> null }
        if (page != null) { settings = true; app.phoneapps.calls.ui.home.settingsPage.value = page; openTab.value = null }
    }
    // Контакты: поиск и фильтр «Скрытые» — значками в шапке, чтобы при крупном шрифте не занимать полэкрана.
    var cSearch by rememberSaveable { mutableStateOf(false) }
    var cQuery by rememberSaveable { mutableStateOf("") }
    var cOnlyHidden by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(cSearch && !settings) { cSearch = false; cQuery = "" }
    // Экран Telegram — на весь экран, без шапки «Настройки» над ним.
    var tgSettings by rememberSaveable { mutableStateOf(false) }
    if (tgSettings) { androidx.activity.compose.BackHandler { tgSettings = false }; app.phoneapps.calls.tg.TelegramSettingsScreen(onBack = { tgSettings = false }); return }
    // Списки вкладок и карточка номера живут в HomeViewModel (грузятся в фоне, переживают поворот экрана).
    val vm: HomeViewModel = viewModel()
    val detail by vm.detail.collectAsStateWithLifecycle()
    editId?.let { id -> app.phoneapps.calls.ui.ContactEditor(id, null) { editId = null; vm.refresh() }; return }
    if (newHidden) { app.phoneapps.calls.ui.ContactEditor(null, null, hidden = true) { newHidden = false; vm.refresh() }; return }
    addContact.value?.let { (phone, hid) -> app.phoneapps.calls.ui.ContactEditor(null, phone, hidden = hid) { addContact.value = null; vm.refresh() }; return }
    // Скрытый контакт (id < 0) системный редактор не знает — только свой.
    val edit: (Long) -> Unit = { id -> if (app.phoneapps.calls.BuildConfig.DEMO || id < 0 || s.contactEditor == 1) editId = id else editContact(ctx, id) }
    val toast: (String) -> Unit = { m -> Toast.makeText(ctx, m, Toast.LENGTH_LONG).show() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isDialer = dialerRole(); Graph.identify.clearCache(); app.phoneapps.calls.ui.ContactPhotos.clearNumbers(); vm.refresh()
        val need = arrayOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE).filter { ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                (it != Manifest.permission.POST_NOTIFICATIONS || android.os.Build.VERSION.SDK_INT >= 33) }
        // Спрашиваем один раз за запуск: иначе закрытый диалог возвращает ON_RESUME и спрашивает снова.
        // Демо-сборка разрешений не спрашивает: данные вымышленные.
        if (!app.phoneapps.calls.BuildConfig.DEMO && need.isNotEmpty() && !PermAsk.asked) { PermAsk.asked = true; permLauncher.launch(need.toTypedArray()) }
    }

    Scaffold(
        topBar = {
            val contactsBar = !settings && tab == Tab.CONTACTS
            if (settings && app.phoneapps.calls.ui.home.settingsPage.value != null) Unit // у подстраницы Настроек своя шапка
            else if (contactsBar && cSearch) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { cSearch = false; cQuery = "" }) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Закрыть поиск") } },
                    title = {
                        androidx.compose.material3.TextField(cQuery, { cQuery = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                            placeholder = { Text("Имя или номер", maxLines = 1) },
                            colors = androidx.compose.material3.TextFieldDefaults.colors(
                                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
                    },
                    actions = { if (cQuery.isNotEmpty()) IconButton(onClick = { cQuery = "" }) { Icon(androidx.compose.material.icons.Icons.Outlined.Close, "Очистить") } })
            } else TopAppBar(title = { Text(if (settings) "Настройки" else if (contactsBar && cOnlyHidden) "Скрытые" else "Телефон", maxLines = 1) },
                navigationIcon = { if (settings) IconButton(onClick = { settings = false }) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Назад") } },
                actions = {
                    if (contactsBar) {
                        IconButton(onClick = { cSearch = true }) { Icon(androidx.compose.material.icons.Icons.Outlined.Search, "Поиск") }
                        androidx.compose.material3.IconToggleButton(cOnlyHidden, { cOnlyHidden = it }) {
                            Icon(if (cOnlyHidden) androidx.compose.material.icons.Icons.Filled.Lock else androidx.compose.material.icons.Icons.Outlined.Lock,
                                if (cOnlyHidden) "Показать все контакты" else "Только скрытые контакты")
                        }
                        IconButton(onClick = { newHidden = true }) { Icon(androidx.compose.material.icons.Icons.Outlined.PersonAdd, "Новый скрытый контакт") }
                    }
                    if (!settings) IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Settings, "Настройки") }
                })
        },
        bottomBar = {
            if (!settings) NavigationBar {
                val fresh by vm.newMissed.collectAsStateWithLifecycle()
                for (t in s.tabs.mapNotNull { id -> Tab.entries.firstOrNull { it.name == id } }) NavigationBarItem(selected = tab == t, onClick = { tabPicked = t }, label = { Text(t.title, maxLines = 1) },
                    icon = {
                        val ic = when (t) { Tab.RECENT -> Icons.Outlined.History; Tab.CONTACTS -> Icons.Outlined.Contacts; Tab.SILENT -> Icons.Outlined.NotificationsOff }
                        // Новые пропущенные — число на значке «Недавних», пока их не посмотрели.
                        if (t == Tab.RECENT && fresh > 0) androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge { Text(fresh.toString()) } }) { Icon(ic, "Недавние: новых пропущенных $fresh") }
                        else Icon(ic, null)
                    })
            }
        },
        floatingActionButton = { if (!settings) FloatingActionButton(onClick = { dialFromLink.value = false; dialNumber.value = "" }) { Icon(Icons.Outlined.Dialpad, "Набрать номер") } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!isDialer) Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    Text("Сделать звонилкой по умолчанию", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Тогда приложение показывает звонки, подписывает банки и глушит подозрительные номера без сброса. Вернуть системную звонилку можно в настройках Android.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { roleLauncher.launch(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER)) }) { Text("Выбрать") }
                }
            }
            // Чаты контактов нужны строкам звонков, только если нажатие открывает WhatsApp или Telegram.
            val links = if (!settings && tab != Tab.CONTACTS && s.contactTap >= app.phoneapps.calls.data.TAP_WHATSAPP && s.showMessengers) vm.contacts.collectAsStateWithLifecycle().value.msgr else emptyMap()
            if (settings) SettingsScreen(s, onTelegram = { tgSettings = true }) else when (tab) {
                Tab.RECENT -> {
                    val rows by vm.recents.collectAsStateWithLifecycle()
                    // Новые пропущенные считаются просмотренными, только когда вкладка открыта на экране 2,5 с.
                    val resumed = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle().value.isAtLeast(Lifecycle.State.RESUMED)
                    LaunchedEffect(rows, resumed) { if (resumed && rows.any { it.first.isNew }) { kotlinx.coroutines.delay(2_500); vm.markSeen() } }
                    RecentsTab(rows, s, links, onOpen = { vm.show(it) }, onEdit = edit, onDelete = { vm.deleteEntry(it) { toast("Не удалось удалить: нет доступа к журналу звонков") } })
                }
                Tab.CONTACTS -> {
                    val data by vm.contacts.collectAsStateWithLifecycle()
                    ContactsTab(s, data, cQuery, cOnlyHidden, onOpen = { vm.open(it) }, onEdit = edit)
                }
                Tab.SILENT -> {
                    val (log, hidden) = vm.silent.collectAsStateWithLifecycle().value
                    SilentTab(log, hidden, s, links, onOpen = { vm.open(it) }, onUnhide = { vm.unhide(it) }, onEdit = edit, onDelete = { vm.deleteSilenced(it) })
                }
            }
        }
    }

    dialNumber.value?.let { start -> DialSheet(start, fromLink = dialFromLink.value, onDismiss = { dialNumber.value = null; dialFromLink.value = false }) }
    val rulesScope = rememberCoroutineScope()
    detail?.let { d -> val dk = app.phoneapps.calls.smart.Numbers.key(d.raw)
        // Все номера контакта: закрепить могли по другому номеру.
        val book by vm.contacts.collectAsStateWithLifecycle()
        val pinKeys = remember(book, d.contactId, dk) { listOf(dk) + book.rows.firstOrNull { it.id == d.contactId }?.keys.orEmpty() }
        NumberSheet(d, onDismiss = vm::closeDetail,
        onToggleHidden = {
            // «Без звука» снимает с этого номера «всегда со звуком» и чёрный список.
            if (!d.userHidden && (dk in s.ringAlways || dk in s.blocked)) rulesScope.launch { Graph.settings.update { it.copy(ringAlways = it.ringAlways - dk, blocked = it.blocked - dk) } }
            vm.toggleHidden(d)
        },
        pinned = app.phoneapps.calls.data.Pins.isPinned(s.pinned, pinKeys),
        onTogglePin = {
            val was = app.phoneapps.calls.data.Pins.isPinned(s.pinned, pinKeys)
            rulesScope.launch { Graph.settings.update { it.copy(pinned = app.phoneapps.calls.data.Pins.toggle(it.pinned, dk, pinKeys)) } }
            Toast.makeText(ctx, if (was) "Контакт откреплён" else "Закреплён вверху вкладки «Контакты»", Toast.LENGTH_SHORT).show()
        },
        pause = app.phoneapps.calls.data.CallPauses.own(s.callPauseBy, pinKeys), commonPause = s.callPause,
        onPause = { sec -> rulesScope.launch { Graph.settings.update { it.copy(callPauseBy = app.phoneapps.calls.data.CallPauses.set(it.callPauseBy, pinKeys, sec)) } } },
        always = dk.isNotEmpty() && dk in s.ringAlways,
        onToggleAlways = {
            if (dk.isNotEmpty()) {
                rulesScope.launch { Graph.settings.update { if (dk in it.ringAlways) it.copy(ringAlways = it.ringAlways - dk) else it.copy(ringAlways = it.ringAlways + dk, blocked = it.blocked - dk) } }
                if (dk !in s.ringAlways && d.userHidden) vm.toggleHidden(d)
                Toast.makeText(ctx, if (dk in s.ringAlways) "Обычный звонок" else "Всегда со звуком: даже на беззвучном и в тихом режиме", Toast.LENGTH_SHORT).show()
            }
        },
        blocked = app.phoneapps.calls.smart.RingRules.blocked(s, dk),
        onToggleBlocked = {
            if (dk.isNotEmpty()) {
                val was = dk in s.blocked
                rulesScope.launch { Graph.settings.update { if (was) it.copy(blocked = it.blocked - dk) else app.phoneapps.calls.smart.RingRules.block(it, dk) } }
                if (!was && d.userHidden) vm.toggleHidden(d)
                Toast.makeText(ctx, if (was) "Убран из чёрного списка" else "В чёрном списке: звонки с этого номера будут сбрасываться", Toast.LENGTH_SHORT).show()
            }
        },
        onDeleteFromLog = { vm.deleteFromLog(d.raw) },
        onEdit = { id -> vm.closeDetail(); edit(id) },
        onMakeHidden = { id -> vm.makeHidden(id, d.raw, toast) }, onMakeVisible = { id -> vm.makeVisible(id, d.raw, toast) }) }
}

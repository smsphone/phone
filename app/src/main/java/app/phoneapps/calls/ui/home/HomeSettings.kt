package app.phoneapps.calls.ui.home

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Какая подстраница Настроек открыта поверх списка: "rules" — Режимы звонка, "blocked" — Чёрный список, "updates" — Обновления, "volte" — VoLTE, "record" — Запись звонков. */
internal val settingsPage = mutableStateOf<String?>(null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(s: AppSettings, onTelegram: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var arranging by rememberSaveable { mutableStateOf(false) }
    if (arranging) { ContactOrderEditor(s) { arranging = false }; return }
    // Подстраницы рисуют свою шапку, шапка «Настройки» над ними скрыта (MainActivity смотрит на settingsPage).
    when (settingsPage.value) {
        "rules" -> { RingRulesScreen(s) { settingsPage.value = null }; return }
        "blocked" -> { BlockedScreen(s) { settingsPage.value = null }; return }
        "updates" -> { app.phoneapps.calls.update.UpdatesScreen { settingsPage.value = null }; return }
        "volte" -> { app.phoneapps.calls.volte.VolteScreen { settingsPage.value = null }; return }
        "record" -> { app.phoneapps.calls.record.RecordScreen(s) { settingsPage.value = null }; return }
    }
    fun set(f: (AppSettings) -> AppSettings) = scope.launch { Graph.settings.update(f) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            val quiet = when (s.quietMode) { app.phoneapps.calls.data.QUIET_ALWAYS -> "тихий режим включён"; app.phoneapps.calls.data.QUIET_SCHEDULE -> "тихо " + app.phoneapps.calls.smart.RingRules.hhmm(s.quietFrom) + "–" + app.phoneapps.calls.smart.RingRules.hhmm(s.quietTo); else -> "тихий режим выкл" }
            val always = s.ringAlways.size.let { n -> if (n > 0) "всегда со звуком: $n" else null }
            ListItem(modifier = Modifier.clickable { settingsPage.value = "rules" },
                headlineContent = { Text("Режимы звонка") },
                supportingContent = { Text(listOfNotNull(quiet, always, if (s.silenceUnknown) "незнакомые без звука" else null).joinToString(" · ").replaceFirstChar { it.uppercase() }) },
                leadingContent = { Icon(Icons.Outlined.NotificationsActive, null) })
        }
        item {
            ListItem(modifier = Modifier.clickable { settingsPage.value = "blocked" },
                headlineContent = { Text("Чёрный список") },
                supportingContent = { Text(if (s.blocked.isEmpty()) "Пусто. Звонки с номеров из списка сбрасываются" else "Номеров: ${s.blocked.size}. Звонки с них сбрасываются") },
                leadingContent = { Icon(Icons.Outlined.Block, null) })
        }
        item {
            val up by app.phoneapps.calls.update.Updater.state.collectAsStateWithLifecycle()
            ListItem(modifier = Modifier.clickable { settingsPage.value = "updates" },
                headlineContent = { Text("Обновления") },
                supportingContent = { Text(up.available?.let { "Доступна версия " + it.versionName } ?: "Новые версии с GitHub") },
                leadingContent = { BadgedBox(badge = { if (up.available != null) Badge() }) { Icon(Icons.Outlined.SystemUpdate, null) } })
        }
        if (app.phoneapps.calls.volte.Volte.supported) item {
            val v by app.phoneapps.calls.volte.Volte.state.collectAsStateWithLifecycle()
            ListItem(modifier = Modifier.clickable { settingsPage.value = "volte" },
                headlineContent = { Text("Звонки по LTE (VoLTE)") },
                supportingContent = { Text(if (v.enabled) "Включается само через Shizuku" + (if (v.wfc) ", с VoWiFi" else "") else "Включить VoLTE без root через Shizuku") },
                leadingContent = { Icon(Icons.Outlined.Call, null) })
        }
        if (app.phoneapps.calls.record.CallRecorder.supported) item {
            ListItem(modifier = Modifier.clickable { settingsPage.value = "record" },
                headlineContent = { Text("Запись звонков") },
                supportingContent = { Text(when (s.recordMode) {
                    app.phoneapps.calls.data.REC_BUTTON -> "По кнопке в разговоре"
                    app.phoneapps.calls.data.REC_UNKNOWN -> "Незнакомые номера — сами, остальные по кнопке"
                    app.phoneapps.calls.data.REC_ALL -> "Все разговоры"
                    else -> "Выключена. Обе стороны, без root, через Shizuku"
                }) },
                leadingContent = { Icon(Icons.Outlined.Mic, null) })
        }
        item {
            // Выбор линии по умолчанию хранит сама система; здесь видно, что выбрано, и открывается её экран.
            val sims by app.phoneapps.calls.sim.Sims.state.collectAsStateWithLifecycle()
            if (sims.size > 1) {
                val def by produceState<app.phoneapps.calls.sim.Sim?>(null, sims) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.phoneapps.calls.sim.Sims.default(ctx) }
                }
                ListItem(modifier = Modifier.clickable { runCatching { ctx.startActivity(android.content.Intent(android.telecom.TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS)) } },
                    headlineContent = { Text("SIM для звонков") },
                    supportingContent = { Text((def?.label ?: "Спрашивать каждый раз") + ". Включено линий: " + sims.size) },
                    leadingContent = { Icon(Icons.Outlined.SimCard, null) })
            }
        }
        item { Section("Защита") }
        item { Switch("Похожие на банк номера — без звука", "9000, +900, 7900, 81000 и подобные. Звонок не сбрасывается.", s.silenceLookalikes) { v -> set { it.copy(silenceLookalikes = v) } } }
        item { Switch("Спам по офлайн-базе — без звука", "Только если в базе YACB жалоб не меньше 5 и втрое больше хороших оценок. Звонок не сбрасывается, он попадёт в «Тихие».", s.silenceDbSpam) { v -> set { it.copy(silenceDbSpam = v) } } }
        item { DbSourcesItem() }
        item {
            val st by app.phoneapps.calls.tg.TgLookup.state.collectAsStateWithLifecycle()
            ListItem(modifier = Modifier.clickable { onTelegram() },
                headlineContent = { Text("Имена из Telegram") },
                supportingContent = { Text(if (st == app.phoneapps.calls.tg.TgState.READY) "Включено — имя, которое человек сам указал в Telegram" else "Войти в свой Telegram, чтобы видеть имена незнакомых номеров") },
                leadingContent = { Icon(Icons.Outlined.Info, null) })
        }
        item { Switch("Подписывать банки", "По справочнику официальных номеров. Номер на экране можно подделать.", s.bankLabels) { v -> set { it.copy(bankLabels = v) } } }
        item { Section("Входящие") }
        item { Switch("На весь экран", "Выкл — входящий виден только в уведомлении сверху.", s.fullScreenIncoming) { v -> set { it.copy(fullScreenIncoming = v) } } }
        item {
            val sys = remember { app.phoneapps.calls.incall.RingRamp.systemRampOn(ctx) }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Нарастающий звонок", style = MaterialTheme.typography.bodyLarge)
                Text("Сначала тихо, потом всё громче. Системный есть не на всех телефонах — тогда «своими силами».",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(app.phoneapps.calls.data.RAMP_OFF to "Выкл", app.phoneapps.calls.data.RAMP_SYSTEM to "Системный", app.phoneapps.calls.data.RAMP_APP to "Своими силами"))
                        FilterChip(s.rampMode == m, onClick = { set { it.copy(rampMode = m) } }, label = { Text(t) })
                }
                if (s.rampMode == app.phoneapps.calls.data.RAMP_SYSTEM) {
                    Text("В системе сейчас: " + when (sys) { true -> "включён"; false -> "выключен"; null -> "не удалось узнать" },
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) } }) { Text("Открыть настройки звука") }
                }
                if (s.rampMode == app.phoneapps.calls.data.RAMP_APP) {
                    Text("До полной громкости: ${s.rampSeconds} с", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    Slider(s.rampSeconds.toFloat(), { v -> set { it.copy(rampSeconds = v.toInt()) } }, valueRange = 5f..40f, steps = 6)
                }
            }
        }
        item { Section("Вкладки") }
        item { TabsSettings(s) { f -> set(f) } }
        item { Section("Контакты") }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Нажатие на строку", style = MaterialTheme.typography.bodyLarge)
                Text("Одинаково в «Недавних», «Контактах» и «Тихих». Спаму, похожим на банк и скрытым номерам касание не звонит — открываются сведения.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(0 to "Открыть сведения", 1 to "Позвонить", 2 to "Написать SMS", 3 to "Чат WhatsApp", 4 to "Чат Telegram"))
                        FilterChip(s.contactTap == m, onClick = { set { it.copy(contactTap = m) } }, label = { Text(t) })
                }
                }
                if (s.contactTap >= 3) Text("Если контакта нет в мессенджере — откроются сведения.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Долгое нажатие — меню: подробнее, позвонить, SMS, изменить контакт, удалить запись.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Text("Отсчёт перед звонком", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                Text("Пока он идёт, вызов можно отменить: у собеседника не зазвонит. Для отдельного человека своё время — в его карточке, кнопка «Отсчёт». Экстренные номера набираются сразу.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PauseSlider(s.callPause) { v -> set { it.copy(callPause = v) } }
                Text("Чем изменять контакт", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(0 to "Системный редактор", 1 to "Свой редактор"))
                        FilterChip(s.contactEditor == m, onClick = { set { it.copy(contactEditor = m) } }, label = { Text(t) })
                }
            }
        }
        item {
            ListItem(modifier = Modifier.clickable { arranging = true },
                headlineContent = { Text("Порядок контактов") },
                supportingContent = { Text(when (s.contactSort) { 1 -> "Сначала частые"; 2 -> "Свой порядок"; else -> "По алфавиту" }) },
                leadingContent = { Icon(Icons.Filled.DragHandle, null) })
        }
        item { Switch("WhatsApp и Telegram у контактов", "Значки и кнопки чата и звонка. Данные берутся из контактов телефона: мессенджеры добавляют их сами, если в них включена синхронизация контактов. Список обновляется автоматически.", s.showMessengers) { v -> set { it.copy(showMessengers = v) } } }
        item { MessengerPhotosSettings(s) { f -> set(f) } }
        item { VcfSettings() }
        item { Section("Резервная копия настроек") }
        item { SettingsBackupItems() }
        item { Section("Примеры экрана звонка") }
        items(app.phoneapps.calls.incall.Demo.SAMPLES.size) { i ->
            ListItem(headlineContent = { Text(app.phoneapps.calls.incall.Demo.SAMPLES[i]) },
                supportingContent = { Text("Вымышленный номер, настоящий звонок не идёт") },
                leadingContent = { Icon(Icons.Outlined.Preview, null) },
                modifier = Modifier.clickable { app.phoneapps.calls.incall.Demo.open(ctx, i) })
        }
        item { Section("Оформление") }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((m, t) in listOf(ThemeMode.SYSTEM to "Как в системе", ThemeMode.LIGHT to "Светлая", ThemeMode.DARK to "Тёмная"))
                    FilterChip(selected = s.themeMode == m, onClick = { set { it.copy(themeMode = m) } }, label = { Text(t) })
            }
        }
        item { Switch("Цвета обоев (Material You)", null, s.dynamicColor) { v -> set { it.copy(dynamicColor = v) } } }
        item { Switch("Чёрный фон (AMOLED)", null, s.amoled) { v -> set { it.copy(amoled = v) } } }
        item { Section("Система") }
        item { ListItem(modifier = Modifier.clickable { ctx.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) },
            headlineContent = { Text("Приложения по умолчанию") }, supportingContent = { Text("Вернуть системную звонилку") }) }
        item { ListItem(headlineContent = { Text("Версия") }, supportingContent = { Text(ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "") }) }
    }
}

/** Офлайн-базы: какие слои загружены, даты снимков и условия источников. */
@Composable
private fun DbSourcesItem() {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    ListItem(modifier = Modifier.clickable { open = true },
        headlineContent = { Text("Офлайн-базы номеров") },
        supportingContent = { Text("Репутация, названия организаций, одноразовые номера, реестр операторов — источники и даты") },
        leadingContent = { Icon(Icons.Outlined.Info, null) })
    if (!open) return
    val text by produceState("Загружаю…") {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val layers = runCatching { app.phoneapps.calls.smart.PhoneDb.layers() }.getOrDefault(emptyList()).joinToString("\n") { l ->
                "• " + l.title + ": " + (if (l.status == app.phoneapps.calls.smart.SourceStatus.UNAVAILABLE) "недоступно" + (l.detail?.let { " ($it)" } ?: "") else "%,d записей".format(l.records).replace(',', ' ')) +
                    (l.snapshotDate?.let { ", снимок $it" } ?: "")
            }
            val plan = "• Реестр нумерации Минцифры: " + (app.phoneapps.calls.smart.NumPlan.dataDate ?: "—")
            val about = runCatching { ctx.assets.open("phonedb_sources_ru.txt").bufferedReader().use { it.readText() } }.getOrDefault("")
            layers + "\n" + plan + "\n\n" + about
        }
    }
    AlertDialog(onDismissRequest = { open = false }, confirmButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } },
        title = { Text("Офлайн-базы номеров") },
        text = { Box(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) { Text(text, style = MaterialTheme.typography.bodySmall) } })
}

/** Экспорт и импорт контактов файлом .vcf — для переноса на другой телефон (с фото). */
@Composable
private fun VcfSettings() {
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        Graph.scope.launch {
            val r = runCatching { app.phoneapps.calls.data.VcfBackup.export(ctx, uri) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                busy = false
                result = r.fold({ "Сохранено контактов: ${it.contacts}, с фото: ${it.photos}" }, { "Не получилось сохранить файл" })
            }
        }
    }
    // Скрытые контакты — отдельным файлом: в общий экспорт они не входят.
    var hiddenBusy by remember { mutableStateOf(false) }
    var hiddenResult by remember { mutableStateOf<String?>(null) }
    val saveHidden = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        hiddenBusy = true
        Graph.scope.launch {
            val r = runCatching { app.phoneapps.calls.data.VcfBackup.exportHidden(ctx, uri) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                hiddenBusy = false
                hiddenResult = r.fold({ "Сохранено скрытых контактов: ${it.contacts}, с фото: ${it.photos}" }, { "Не получилось сохранить файл" })
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !app.phoneapps.calls.data.VcfBackup.import(ctx, uri)) result = "Нет приложения, которое умеет импортировать .vcf"
    }
    Column {
        ListItem(modifier = Modifier.clickable(enabled = !busy) { save.launch(app.phoneapps.calls.data.VcfBackup.fileName()) },
            headlineContent = { Text(if (busy) "Сохраняю…" else "Экспорт контактов в файл .vcf") },
            supportingContent = { Text(result ?: "Все контакты телефона с телефонами, почтой, заметками и фото — одним файлом. Его можно открыть на другом телефоне. Скрытые контакты сюда не входят.") },
            leadingContent = { Icon(Icons.Filled.Upload, null) })
        ListItem(modifier = Modifier.clickable(enabled = !hiddenBusy) { saveHidden.launch(app.phoneapps.calls.data.VcfBackup.hiddenFileName()) },
            headlineContent = { Text(if (hiddenBusy) "Сохраняю…" else "Экспорт скрытых контактов") },
            supportingContent = { Text(hiddenResult ?: "Контакты, которые хранятся только в звонилке, — отдельным файлом .vcf. Файл не зашифрован: храните его там, где его не увидят чужие.") },
            leadingContent = { Icon(Icons.Outlined.Lock, null) })
        ListItem(modifier = Modifier.clickable { open.launch(arrayOf("text/x-vcard", "text/vcard", "text/directory", "application/octet-stream")) },
            headlineContent = { Text("Импорт из файла .vcf") },
            supportingContent = { Text("Файл откроет системное приложение «Контакты»") },
            leadingContent = { Icon(Icons.Filled.Download, null) })
    }
}

/** Экспорт и импорт всех настроек приложения файлом .json (без Telegram, фото, журнала и скрытых контактов). */
@Composable
private fun SettingsBackupItems() {
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<app.phoneapps.calls.data.CallsBackup?>(null) }
    fun done(text: String) { busy = false; result = text }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        Graph.scope.launch {
            val r = runCatching { app.phoneapps.calls.data.SettingsBackup.export(ctx, uri) }
            withContext(Dispatchers.Main) {
                done(r.fold({ "Сохранено: настройки, номеров без звука — ${it.silent}, порядок контактов — ${it.order}, иконок и цветов — ${it.looks}" }, { "Не получилось сохранить файл" }))
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        Graph.scope.launch {
            val r = runCatching { app.phoneapps.calls.data.SettingsBackup.read(ctx, uri) }
            withContext(Dispatchers.Main) {
                busy = false
                r.fold({ pending = it }, { result = (it as? app.phoneapps.calls.data.BackupException)?.message ?: "Не получилось прочитать файл" })
            }
        }
    }
    Column {
        ListItem(modifier = Modifier.clickable(enabled = !busy) { save.launch(app.phoneapps.calls.data.SettingsBackup.fileName()) },
            headlineContent = { Text(if (busy) "Подождите…" else "Экспорт настроек") },
            supportingContent = { Text(result ?: "Все настройки, чёрный список, номера «без звука», свой порядок контактов, иконки и цвета номеров — одним файлом .json. Без входа в Telegram, фото, журнала и скрытых контактов.") },
            leadingContent = { Icon(Icons.Filled.Upload, null) })
        ListItem(modifier = Modifier.clickable(enabled = !busy) { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
            headlineContent = { Text("Импорт настроек") },
            supportingContent = { Text("Из файла, сохранённого кнопкой «Экспорт настроек». Перед заменой покажем, что в файле.") },
            leadingContent = { Icon(Icons.Filled.Download, null) })
    }
    pending?.let { b ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Заменить текущие настройки?") },
            text = { Text(app.phoneapps.calls.data.CallsBackupFormat.summary(b).joinToString("\n") { "• $it" } + "\n\nТо, чего нет в файле, останется как есть.") },
            confirmButton = {
                TextButton(onClick = {
                    pending = null; busy = true
                    Graph.scope.launch {
                        val r = runCatching { app.phoneapps.calls.data.SettingsBackup.apply(ctx, b) }
                        withContext(Dispatchers.Main) { done(r.fold({ "Настройки из файла применены" }, { "Не получилось применить файл, настройки не изменились" })) }
                    }
                }) { Text("Заменить") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Отмена") } },
        )
    }
}

/** «Фото из WhatsApp»: переключатель, доступ к уведомлениям, сколько собрано, запись в контакты, удаление. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessengerPhotosSettings(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var granted by remember { mutableStateOf(app.phoneapps.calls.data.AvatarListener.granted(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = app.phoneapps.calls.data.AvatarListener.granted(ctx) }
    val ver by app.phoneapps.calls.data.AvatarStore.version.collectAsStateWithLifecycle()
    val count = remember(ver) { app.phoneapps.calls.data.AvatarStore.count() }
    var confirm by remember { mutableStateOf(false) }
    val writePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) set { it.copy(photosToContacts = true) } }
    Column {
        Switch("Фото из WhatsApp", "Берёт аватарку из уведомления WhatsApp, когда вам пишут. Текст сообщений не читается и не сохраняется. Нужно разрешение «Доступ к уведомлениям».", s.messengerPhotos) { v ->
            set { it.copy(messengerPhotos = v) }
            if (v) { if (granted) app.phoneapps.calls.data.AvatarListener.rebind(ctx) else app.phoneapps.calls.data.AvatarListener.openAccessSettings(ctx) }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Доступ к уведомлениям: " + (if (granted) "есть" else "нет") + " · Сохранено фото: $count", style = MaterialTheme.typography.bodyMedium)
            if (s.messengerPhotos && !granted) Text("Если в настройках Android переключатель серый: «О приложении» → ⋮ → «Разрешить ограниченные настройки».",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (!s.messengerPhotos && granted) Text("Переключатель выключен — уведомления не обрабатываются. Доступ можно отозвать.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Text("Фото можно добавить и вручную: «Поделиться» картинкой → «Фото контакта».", style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            FlowRow(Modifier.padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.phoneapps.calls.data.AvatarListener.openAccessSettings(ctx) }) { Text(if (granted) "Отозвать доступ" else "Дать доступ") }
                OutlinedButton(onClick = { confirm = true }, enabled = count > 0) { Text("Удалить собранные фото") }
            }
        }
        Switch("Записывать фото в контакт телефона", "Тогда фото увидят и другие приложения, в том числе SMS. Фото, которое у контакта уже есть, автоматически не заменяется.", s.photosToContacts) { v ->
            if (v && ctx.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) writePerm.launch(Manifest.permission.WRITE_CONTACTS)
            else set { it.copy(photosToContacts = v) }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Удалить собранные фото?") },
        text = { Text("Удалятся все фото из WhatsApp и добавленные вручную ($count). Фото, уже записанные в контакты телефона, останутся там.") },
        confirmButton = { TextButton(onClick = { confirm = false; Graph.scope.launch { app.phoneapps.calls.data.AvatarStore.clear() } }) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )
}

@Composable private fun Section(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp))

@Composable
private fun Switch(title: String, sub: String?, v: Boolean, on: (Boolean) -> Unit) = ListItem(
    modifier = Modifier.clickable { on(!v) },
    headlineContent = { Text(title) }, supportingContent = sub?.let { { Text(it) } },
    trailingContent = { androidx.compose.material3.Switch(checked = v, onCheckedChange = on) },
)


/** «Вкладки»: какую открывать при запуске и в каком порядке они стоят внизу. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TabsSettings(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) {
    val tabs = s.tabs
    val titles = app.phoneapps.calls.data.TAB_TITLES
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("При запуске открывать", style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in tabs) FilterChip(s.startTab == id, onClick = { set { it.copy(startTab = id) } }, label = { Text(titles[id] ?: id) })
        }
        Text("Порядок вкладок", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
        for ((i, id) in tabs.withIndex()) Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("${i + 1}. " + (titles[id] ?: id), Modifier.weight(1f), maxLines = 1)
            IconButton(onClick = { set { it.copy(tabOrder = tabs.toMutableList().apply { add(i - 1, removeAt(i)) }) } }, enabled = i > 0) {
                Icon(Icons.Outlined.KeyboardArrowUp, "Выше")
            }
            IconButton(onClick = { set { it.copy(tabOrder = tabs.toMutableList().apply { add(i + 1, removeAt(i)) }) } }, enabled = i < tabs.lastIndex) {
                Icon(Icons.Outlined.KeyboardArrowDown, "Ниже")
            }
        }
    }
}

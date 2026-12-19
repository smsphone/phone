package app.phoneapps.calls.tg

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Настройки «Имена из Telegram»: ключи api_id/api_hash, вход, выключатель, кеш и последние проверки (всё только на телефоне). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { TgLookup.init(ctx) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { TgLookup.startLogin() } }
    val state by TgLookup.state.collectAsStateWithLifecycle()
    val hint by TgLookup.hint.collectAsStateWithLifecycle()
    val error by TgLookup.lastError.collectAsStateWithLifecycle()
    val me by TgLookup.me.collectAsStateWithLifecycle()
    val enabled by TgLookup.enabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { TgLookup.found.collect { tick++ } }
    val loggedIn = state == TgState.READY || state == TgState.DISABLED
    val recent by produceState(emptyList<Pair<String, TgResult>>(), tick, loggedIn) {
        value = if (loggedIn) withContext(Dispatchers.IO) { TgLookup.recent(50) } else emptyList()
    }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        // Keystore и загрузка libtdjni.so — не на главном потоке.
        scope.launch { try { withContext(Dispatchers.IO) { block() } } finally { busy = false } }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Имена из Telegram") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") } },
        )
    }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Для незнакомого номера звонилка спрашивает Telegram, какое имя человек сам себе выбрал, через ваш аккаунт. " +
                        "Номер уходит только на серверы Telegram, контакт не добавляется. Не найден — значит, человек скрыл себя от поиска по номеру или его нет в Telegram.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (val s = state) {
                            TgState.NOT_CONFIGURED -> SetupKeys(busy) { id, hash -> run { TgLookup.configure(id, hash)?.let { TgLookup.lastError.value = it } } }
                            TgState.STARTING -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.size(12.dp)); Text("Подключение к Telegram…")
                            }
                            TgState.WAIT_PHONE -> Step("Номер телефона вашего аккаунта Telegram", "Получить код", KeyboardType.Phone, busy = busy) { v ->
                                run { TgLookup.submitPhone(v) }
                            }
                            TgState.WAIT_CODE -> Step("Код из Telegram", "Войти", KeyboardType.NumberPassword, hint = hint, busy = busy) { v ->
                                run { TgLookup.submitCode(v) }
                            }
                            TgState.WAIT_PASSWORD -> Step("Облачный пароль (двухэтапная проверка)", "Войти", KeyboardType.Password, hint = hint, secret = true, busy = busy) { v ->
                                run { TgLookup.submitPassword(v) }
                            }
                            TgState.WAIT_EMAIL -> Step("Telegram просит адрес почты", "Отправить", KeyboardType.Email, busy = busy) { v ->
                                run { TgLookup.submitEmail(v) }
                            }
                            TgState.WAIT_EMAIL_CODE -> Step("Код из письма", "Войти", KeyboardType.NumberPassword, hint = hint, busy = busy) { v ->
                                run { TgLookup.submitEmailCode(v) }
                            }
                            TgState.READY, TgState.DISABLED -> {
                                Text("Вход выполнен" + (me?.let { ": $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Искать имена в Telegram", Modifier.weight(1f))
                                    Switch(checked = enabled, onCheckedChange = { TgLookup.setEnabled(it) })
                                }
                            }
                            is TgState.ERROR -> {
                                Text(s.msg, color = MaterialTheme.colorScheme.error)
                                OutlinedButton(onClick = { run { TgLookup.logoutAndWipe() } }, enabled = !busy) { Text("Начать заново") }
                            }
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            if (loggedIn) {
                item {
                    val used = remember(tick) { TgLookup.usedThisHour() }
                    val flood = remember(tick) { TgLookup.floodUntil() }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Запросов в Telegram за последний час: $used из ${TgLookup.maxPerHour}. Один номер проверяется не чаще раза в 7 дней.",
                            style = MaterialTheme.typography.bodyMedium)
                        if (flood > 0) Text("Telegram попросил подождать до " + DateUtils.formatDateTime(ctx, flood, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE),
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { confirmClear = true }) { Text("Очистить кеш") }
                    }
                }
                item { Text("Последние проверки", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                if (recent.isEmpty()) item { Text("Пока ничего.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(recent, key = { it.first }) { (d, r) ->
                    ListItem(
                        headlineContent = { Text(TgNumbers.pretty(d)) },
                        supportingContent = { Text(describe(r)) },
                        trailingContent = { Text(DateUtils.getRelativeTimeSpanString(r.checkedAt).toString(), style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
            if (state != TgState.NOT_CONFIGURED) item {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { confirmLogout = true }, enabled = !busy) {
                    Text(if (loggedIn) "Выйти" else "Удалить ключи и начать заново", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text(if (loggedIn) "Выйти из Telegram?" else "Удалить ключи?") },
        text = { Text("Сеанс в Telegram будет завершён, ключи api_id/api_hash, база и кеш имён удалятся с телефона.") },
        confirmButton = { TextButton(onClick = { confirmLogout = false; run { TgLookup.logoutAndWipe() } }) { Text("Выйти") } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Отмена") } },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Очистить кеш?") },
        text = { Text("Сохранённые имена и список проверок удалятся. Номера будут проверяться заново (с теми же лимитами).") },
        confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch(Dispatchers.IO) { TgLookup.clearCache(); tick++ } }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
    )
}

private fun describe(r: TgResult): String = when (r.status) {
    TgStatus.FOUND -> listOfNotNull(r.name, r.username?.let { "@$it" }).joinToString(" · ")
    TgStatus.NOT_FOUND -> "не найден"
    TgStatus.RATE_LIMITED -> "лимит запросов"
    else -> "ошибка"
}

@Composable
private fun SetupKeys(busy: Boolean, onSave: (String, String) -> Unit) {
    val ctx = LocalContext.current
    var id by rememberSaveable { mutableStateOf("") }
    var hash by rememberSaveable { mutableStateOf("") }
    Text("Ключи своего приложения Telegram", style = MaterialTheme.typography.titleMedium)
    Text(
        "1. Откройте my.telegram.org и войдите своим номером.\n2. «API development tools» → создайте приложение (название любое, платформа Android).\n3. Перепишите сюда App api_id и App api_hash.",
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) } }) {
        Text("Открыть my.telegram.org")
    }
    OutlinedTextField(id, { id = it.filter(Char::isDigit) }, label = { Text("api_id") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    OutlinedTextField(hash, { hash = it.trim() }, label = { Text("api_hash") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(onClick = { onSave(id, hash) }, enabled = !busy && id.isNotBlank() && hash.isNotBlank()) { Text("Сохранить и войти") }
}

@Composable
private fun Step(
    title: String, action: String, keyboard: KeyboardType,
    hint: String? = null, secret: Boolean = false, busy: Boolean, onSubmit: (String) -> Unit,
) {
    var v by rememberSaveable(title) { mutableStateOf("") }
    Text(title, style = MaterialTheme.typography.titleMedium)
    hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    OutlinedTextField(
        v, { v = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { onSubmit(v) }, enabled = !busy && v.isNotBlank()) { Text(action) }
        if (busy) { Spacer(Modifier.size(12.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
    }
}

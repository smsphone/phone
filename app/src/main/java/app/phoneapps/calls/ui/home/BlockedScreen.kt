package app.phoneapps.calls.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.RingRules
import app.phoneapps.calls.ui.Avatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** «Чёрный список»: номера, звонки с которых сбрасываются. Добавить можно здесь или в карточке номера. */
@Composable
internal fun BlockedScreen(s: AppSettings, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    androidx.activity.compose.BackHandler { onBack() }
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    fun add() {
        val k = RingRules.blockKey(input)
        when {
            k == null -> error = "Введите номер телефона, например +7 900 000-00-00"
            k in s.blocked -> error = "Этот номер уже в списке"
            else -> {
                input = ""; error = null
                scope.launch {
                    Graph.settings.update { RingRules.block(it, k) }
                    withContext(Dispatchers.IO) { runCatching { Graph.store.unhide(k) } }
                }
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                Text("Чёрный список", style = MaterialTheme.typography.titleLarge)
            }
            Text("Звонки с этих номеров сбрасываются: телефон не звонит и не показывает уведомление, а в «Недавних» остаётся запись «Заблокирован». На SMS список не действует.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                OutlinedTextField(input, { input = it; error = null }, Modifier.fillMaxWidth(), label = { Text("Номер") }, singleLine = true,
                    isError = error != null, supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }))
                Button(onClick = { add() }, enabled = input.isNotBlank(), modifier = Modifier.padding(top = 4.dp)) { Text("Добавить") }
            }
        }
        if (s.blocked.isEmpty()) item {
            Text("Пока пусто. Добавить можно и из журнала: нажмите на звонок → «В чёрный список».",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        items(s.blocked.sorted(), key = { it }) { k ->
            var info by remember(k) { mutableStateOf<CallerInfo?>(null) }
            LaunchedEffect(k) { info = withContext(Dispatchers.IO) { runCatching { Graph.identify.info(dial(k), askTg = false) }.getOrNull() } }
            ListItem(
                leadingContent = { info?.let { Avatar(it, 40.dp) } ?: Icon(Icons.Outlined.Person, null) },
                headlineContent = { Text(info?.title ?: dial(k)) },
                supportingContent = { info?.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 2) } },
                trailingContent = { IconButton(onClick = { scope.launch { Graph.settings.update { it.copy(blocked = it.blocked - k) } } }) { Icon(Icons.Outlined.Close, "Убрать из чёрного списка") } },
            )
        }
    }
}

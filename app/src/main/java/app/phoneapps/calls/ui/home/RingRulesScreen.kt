package app.phoneapps.calls.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.*
import app.phoneapps.calls.incall.AlwaysRing
import app.phoneapps.calls.smart.RingRules
import app.phoneapps.calls.ui.Avatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/**
 * «Режимы звонка»: кто звонит всегда со звуком, кто без звука и когда тихо для всех.
 * Звонки не сбрасываются (кроме чёрного списка — BlockedScreen): «тихий» входящий приходит без звука и виден в «Тихих» и в журнале.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun RingRulesScreen(s: AppSettings, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun set(f: (AppSettings) -> AppSettings) = scope.launch { Graph.settings.update(f) }
    androidx.activity.compose.BackHandler { onBack() }
    var pickTime by remember { mutableStateOf<Int?>(null) } // 0 — начало, 1 — конец
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = LocalDateTime.now() } }
    val cs = MaterialTheme.colorScheme

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                Text("Режимы звонка", style = MaterialTheme.typography.titleLarge)
            }
            Text("Эти правила звонки не сбрасывают: «тихий» входящий приходит без звука, его видно в уведомлении, в «Тихих» и в журнале.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }

        // 1. Всегда со звуком
        item { Header("Всегда со звуком", Icons.Outlined.NotificationsActive) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("Звонят всегда: и в тихом режиме, и когда телефон на беззвучном или в «Не беспокоить» — тогда мелодию играет само приложение.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                Text("Кто", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(ALWAYS_MARKED to "Только отмеченные", ALWAYS_STARRED to "+ избранные контакты", ALWAYS_ALL_CONTACTS to "+ все контакты"))
                        FilterChip(s.alwaysScope == m, onClick = { set { it.copy(alwaysScope = m) } }, label = { Text(t) })
                }
                Text("Громкость на беззвучном: ${s.alwaysVolume}%", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                Slider(s.alwaysVolume.toFloat(), { v -> set { it.copy(alwaysVolume = (v / 10).toInt() * 10) } }, valueRange = 10f..100f, steps = 8)
                OutlinedButton(onClick = {
                    // В области приложения, а не экрана: ушли с экрана посреди проверки — мелодия всё равно замолчит через 3 секунды.
                    if (!AlwaysRing.playing) Graph.scope.launch(Dispatchers.Main) {
                        try { AlwaysRing.start(ctx.applicationContext, null, s.alwaysVolume, vibrate = true); delay(3_000) }
                        finally { AlwaysRing.stop(ctx.applicationContext) }
                    }
                }) { Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Проверить: 3 секунды") }
                Text("В «Не беспокоить: полная тишина» Android глушит всё, даже будильник — тогда не прозвонит и «всегда со звуком».",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Text("Отмеченные номера" + if (s.ringAlways.isEmpty()) ": пока нет" else " (${s.ringAlways.size})",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                if (s.ringAlways.isEmpty()) Text("Отметить: карточка номера или контакта → «Всегда со звуком».",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        items(s.ringAlways.sorted(), key = { "a_$it" }) { k ->
            val info by produceState<app.phoneapps.calls.smart.CallerInfo?>(null, k) { value = withContext(Dispatchers.IO) { runCatching { Graph.identify.info(dial(k), askTg = false) }.getOrNull() } }
            ListItem(
                leadingContent = { info?.let { Avatar(it, 40.dp) } ?: Icon(Icons.Outlined.Person, null) },
                headlineContent = { Text(info?.title ?: dial(k)) },
                supportingContent = { info?.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 1) } },
                trailingContent = { IconButton(onClick = { set { it.copy(ringAlways = it.ringAlways - k) } }) { Icon(Icons.Outlined.Close, "Убрать «всегда со звуком»") } },
            )
        }

        // 2. Незнакомые
        item { Header("Незнакомые номера", Icons.Outlined.PersonOff) }
        item { SwitchRow("Без звука по умолчанию", "Звонят только контакты и номера банков из справочника; остальные приходят без звука.", s.silenceUnknown) { v -> set { it.copy(silenceUnknown = v) } } }
        item { SwitchRow("Скрытые номера — без звука", "Номер без определителя.", s.silenceWithheld) { v -> set { it.copy(silenceWithheld = v) } } }

        // 3. Тихий режим
        item { Header("Тихий режим для всех", Icons.Outlined.Bedtime) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(QUIET_OFF to "Выкл", QUIET_SCHEDULE to "По расписанию", QUIET_ALWAYS to "Всегда"))
                        FilterChip(s.quietMode == m, onClick = { set { it.copy(quietMode = m) } }, label = { Text(t) })
                }
                Surface(color = if (RingRules.quietNow(s, now)) cs.tertiaryContainer else cs.surfaceContainerHigh, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.padding(top = 10.dp).fillMaxWidth()) {
                    Text(RingRules.statusText(s, now), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                }
                if (s.quietMode == QUIET_SCHEDULE) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { pickTime = 0 }) { Text("С " + RingRules.hhmm(s.quietFrom)) }
                        OutlinedButton(onClick = { pickTime = 1 }) { Text("До " + RingRules.hhmm(s.quietTo)) }
                    }
                    if (s.quietFrom == s.quietTo) Text("Начало и конец совпадают — тихо весь день в выбранные дни.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Text("Дни", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
                    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((i, d) in listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").withIndex()) {
                            val on = s.quietDays and (1 shl i) != 0
                            FilterChip(on, onClick = { set { it.copy(quietDays = it.quietDays xor (1 shl i)) } }, label = { Text(d) })
                        }
                    }
                    Text("Ночь через полночь относится к дню, в который началась.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        if (s.quietMode != QUIET_OFF) {
            item { Text("Кто всё равно звонит со звуком", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp, top = 12.dp)) }
            item { SwitchRow("Контакты", "Все контакты звонят со звуком; тихо только незнакомые.", s.quietContacts) { v -> set { it.copy(quietContacts = v) } } }
            item { SwitchRow("Повторный звонок", "Если тот же номер звонит снова в течение 3 минут — значит срочно, звонок будет со звуком.", s.quietRepeat) { v -> set { it.copy(quietRepeat = v) } } }
            item { Text("«Всегда со звуком» звонят в любом случае.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp)) }
        }

        // Порядок правил
        item { Header("Как это решается", Icons.Outlined.Rule) }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                for (t in listOf(
                    "0. Чёрный список — звонок сбрасывается (Настройки → «Чёрный список»).",
                    "1. «Всегда со звуком» — звонит, что бы ни было включено ниже.",
                    "2. «Звонить без звука» у номера, защита от подделок под банк, спам по базе, незнакомые и скрытые — без звука, если так выбрано.",
                    "3. Тихий режим — без звука для всех, кроме исключений выше.",
                    "4. Остальные звонят как обычно.",
                )) Text(t, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }

    pickTime?.let { which ->
        val start = if (which == 0) s.quietFrom else s.quietTo
        val st = rememberTimePickerState(start / 60, start % 60, is24Hour = true)
        AlertDialog(onDismissRequest = { pickTime = null },
            title = { Text(if (which == 0) "Тихо с" else "Тихо до") },
            text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = {
                val m = st.hour * 60 + st.minute
                set { if (which == 0) it.copy(quietFrom = m) else it.copy(quietTo = m) }
                pickTime = null
            }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { pickTime = null }) { Text("Отмена") } })
    }
}

/** Ключ номера → номер для поиска и показа. */
internal fun dial(k: String) = app.phoneapps.calls.smart.Numbers.fromKey(k)

@Composable
private fun Header(t: String, icon: androidx.compose.ui.graphics.vector.ImageVector) =
    Row(Modifier.padding(start = 16.dp, top = 24.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }

@Composable
private fun SwitchRow(title: String, sub: String?, v: Boolean, on: (Boolean) -> Unit) = ListItem(
    modifier = Modifier.clickable { on(!v) },
    headlineContent = { Text(title) }, supportingContent = sub?.let { { Text(it) } },
    trailingContent = { Switch(checked = v, onCheckedChange = on) },
)

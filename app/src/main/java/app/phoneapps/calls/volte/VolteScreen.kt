package app.phoneapps.calls.volte

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** Настройки → «Звонки по LTE (VoLTE)». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VolteScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by Volte.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var askReset by remember { mutableStateOf(false) }
    BackHandler { onBack() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { Volte.refresh() } }
    val busy = st.busy != null

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                Text("Звонки по LTE (VoLTE)", style = MaterialTheme.typography.titleLarge)
            }
            Hint("Если оператор не разрешил VoLTE на этом телефоне, звонки идут через 2G/3G: дольше соединяются и звучат хуже. «Телефон» может включить VoLTE сам, без root, — с помощью Shizuku.")
        }
        if (!Volte.supported) { item { Hint("Нужен Android 12 или новее.") }; return@LazyColumn }

        item { ShizukuCard(st.shizuku, "Можно включать.") }

        item {
            Toggle("Включать VoLTE", "И снова после каждой перезагрузки, как только запустится Shizuku. Выключение лишь перестаёт следить: чтобы убрать сразу, нажмите «Вернуть как было».", st.enabled, !busy) { Volte.setEnabled(it) }
            Toggle("Звонки по Wi‑Fi (VoWiFi)", "Включить и VoWiFi. Работает, только если его поддерживает оператор.", st.wfc, !busy) { Volte.setWfc(it) }
        }

        if (st.sims.size > 1) item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("SIM", style = MaterialTheme.typography.bodyLarge)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(st.chosen.isEmpty(), enabled = !busy, onClick = { Volte.setChosen(emptySet()) }, label = { Text("Все") })
                    for (s in st.sims) {
                        val on = st.chosen.isNotEmpty() && s.subId in st.chosen
                        FilterChip(on, enabled = !busy, onClick = {
                            val next = if (on) st.chosen - s.subId else st.chosen + s.subId
                            Volte.setChosen(next)
                        }, label = { Text(s.label) })
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Сейчас", style = MaterialTheme.typography.titleSmall, color = cs.primary)
                if (st.sims.isEmpty()) Text("Нет активных SIM (или нет разрешения «Телефон»).", color = cs.onSurfaceVariant)
                for (s in st.sims) {
                    val parts = listOfNotNull(
                        "VoLTE " + when (s.volte) { true -> "разрешён"; false -> "не разрешён"; null -> "—" },
                        if (st.wfc) "VoWiFi " + when (s.wfc) { true -> "разрешён"; false -> "не разрешён"; null -> "—" } else null,
                        when (s.ims) { true -> "IMS зарегистрирован"; false -> "IMS не зарегистрирован"; null -> null },
                    )
                    Text((if (s.selected) "" else "(не выбрана) ") + s.label, style = MaterialTheme.typography.bodyLarge)
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = if (s.ims == false) cs.error else cs.onSurfaceVariant)
                }
                st.busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                st.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && st.shizuku == ShizukuState.READY, onClick = { scope.launch { Volte.apply(auto = false) } }) { Text("Применить сейчас") }
                OutlinedButton(enabled = !busy && st.shizuku == ShizukuState.READY, onClick = { askReset = true }) { Text("Вернуть как было") }
                FilledTonalButton(enabled = !busy, onClick = { scope.launch { Volte.refresh() } }) { Text("Проверить") }
            }
            Hint("«VoLTE разрешён» — значение в настройках оператора. Звонить по LTE телефон начнёт, когда IMS зарегистрирован; в разговоре это видно по «VoLTE» или «HD».")
        }

        item {
            Head("Чтобы Shizuku запускался сам")
            Hint("Настройку оператора можно поменять только до перезагрузки. После неё «Телефон» включает VoLTE снова, как только запустится Shizuku. Чтобы Shizuku запускался сам (Android 13+, Shizuku 13.6 и новее): в Shizuku включите «Запускать при загрузке» и один раз запустите его через беспроводную отладку в своей Wi‑Fi сети. На некоторых телефонах Android замораживает Shizuku сразу после загрузки, и сам он не запускается.")
            Hint("Если через ${VolteAuto.NOTICE_DELAY_MS / 60_000} минуты после загрузки VoLTE так и не включён, придёт тихое уведомление: «Открыть Shizuku» → «Запустить», затем коснитесь уведомления — VoLTE включится.")
            Head("Если не работает")
            Hint("На Pixel и телефонах с «чистым» Android это обычно работает. У Samsung, Xiaomi и других производителей со своей реализацией IMS замена настроек оператора может ни на что не повлиять — тогда здесь будет «IMS не зарегистрирован». Это значит, что на этом телефоне способ не работает; нажмите «Вернуть как было».")
            Hint("Часть кода основана на Pixel IMS (github.com/kyujin-cho/pixel-volte-patch, GPL-3.0).")
        }
    }

    if (askReset) AlertDialog(onDismissRequest = { askReset = false },
        title = { Text("Вернуть как было?") },
        text = { Text("Замена настроек оператора будет убрана на всех SIM (и та, что поставили другие приложения, например Pixel IMS), автоматика выключится, IMS перезапустится.") },
        confirmButton = { TextButton(onClick = { askReset = false; scope.launch { Volte.reset() } }) { Text("Вернуть") } },
        dismissButton = { TextButton(onClick = { askReset = false }) { Text("Отмена") } })
}

/** Что с Shizuku и что сделать; [ready] — подпись, когда всё готово. Общая для VoLTE и записи звонков. */
@Composable
internal fun ShizukuCard(state: ShizukuState, ready: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var noAsk by remember { mutableStateOf(false) }
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (state == ShizukuState.READY) cs.surfaceContainerHigh else cs.errorContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Volte.shizukuHint(state), style = MaterialTheme.typography.titleMedium)
            when (state) {
                ShizukuState.NOT_INSTALLED -> {
                    Text("Shizuku — бесплатное приложение с открытым кодом. Оно даёт другим приложениям права отладки (как у ADB), root не нужен.")
                    Button(onClick = { runCatching { ctx.startActivity(VolteAuto.siteIntent()) } }) { Text("Скачать Shizuku") }
                }
                ShizukuState.NOT_RUNNING -> {
                    Text("Запустите Shizuku (через беспроводную отладку или ADB), потом вернитесь сюда.")
                    Button(onClick = { openShizuku(ctx) }) { Text("Открыть Shizuku") }
                }
                ShizukuState.NO_PERMISSION -> {
                    Text(if (noAsk) "Shizuku больше не спрашивает: откройте Shizuku → «Приложения с доступом» и включите «Телефон»." else "Разрешите «Телефону» пользоваться Shizuku.")
                    Button(onClick = { if (!Volte.requestPermission()) { noAsk = true; openShizuku(ctx) } }) { Text(if (noAsk) "Открыть Shizuku" else "Разрешить") }
                }
                ShizukuState.READY -> Text(ready, color = cs.onSurfaceVariant)
            }
        }
    }
}

private fun openShizuku(ctx: android.content.Context) {
    val i = ctx.packageManager.getLaunchIntentForPackage(Volte.SHIZUKU_PACKAGE) ?: VolteAuto.siteIntent()
    runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun Head(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp))

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

@Composable
private fun Toggle(title: String, sub: String?, v: Boolean, enabled: Boolean, on: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) }, supportingContent = sub?.let { { Text(it) } },
    // Переключается касанием всей строки, а не только самого переключателя.
    modifier = Modifier.toggleable(value = v, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = on),
    trailingContent = { Switch(checked = v, onCheckedChange = null, enabled = enabled) })

package app.phoneapps.calls.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.ui.requestCall
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.ui.Avatar
import app.phoneapps.calls.ui.Dialpad
import app.phoneapps.calls.ui.FactsList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DialSheet(start: String, fromLink: Boolean = false, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var num by rememberSaveable(start) { mutableStateOf(start) }
    // Ссылка tel: извне со служебным кодом (*21*…#, ##002# и т. п.): предупреждение и отдельное подтверждение перед звонком.
    val serviceCode = fromLink && Numbers.isServiceCode(num)
    var askCode by remember { mutableStateOf(false) }
    // Больше одной SIM: с какой звонить. null — как в настройках телефона.
    val sims by app.phoneapps.calls.sim.Sims.state.collectAsStateWithLifecycle()
    var sim by remember { mutableStateOf<app.phoneapps.calls.sim.Sim?>(null) }
    LaunchedEffect(sims) {
        val def = withContext(Dispatchers.IO) { app.phoneapps.calls.sim.Sims.default(ctx) }
        sim = sims.firstOrNull { it.handle == sim?.handle } ?: def
    }
    if (askCode) AlertDialog(onDismissRequest = { askCode = false },
        icon = { Icon(Icons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Набрать служебный код?") },
        text = { Text("Код «$num» пришёл из ссылки. Он может, например, включить переадресацию ваших звонков на чужой номер. Набирайте, только если знаете, что он делает.") },
        confirmButton = { TextButton(onClick = { askCode = false; requestCall(ctx, num, sim?.handle); onDismiss() }) { Text("Набрать код", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askCode = false }) { Text("Отмена") } })
    // Поиск контакта и банка — в фоне и с паузой 150 мс, чтобы быстрый набор не тормозил клавиатуру.
    val info = produceState<CallerInfo?>(null, num) {
        value = if (Numbers.key(num).length >= 3) { kotlinx.coroutines.delay(150); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Graph.identify.info(num) } } else null
    }.value
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Всё после , или ; модем наберёт сам после соединения — показываем это отдельной строкой, чтобы было видно до звонка.
            val (main, post) = Numbers.splitPostDial(num)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(main.ifEmpty { " " }, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f), maxLines = 2)
                IconButton(onClick = { num = num.dropLast(1) }, enabled = num.isNotEmpty()) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.Backspace, "Стереть") }
            }
            if (post.isNotEmpty()) Text("После соединения наберёт ещё: $post", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth())
            if (serviceCode) Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Warning, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text("Это служебный код оператора (например, переадресация звонков), а не номер телефона", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (info != null && (info.contactName != null || info.bank != null || info.lookalikeOf != null || info.plan != null ||
                    info.db?.results?.any { it.status == app.phoneapps.calls.smart.SourceStatus.FOUND } == true))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(info, 36.dp); Spacer(Modifier.width(10.dp))
                    Text(listOf(info.title, info.subtitle).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                        color = if (info.lookalikeOf != null || info.verdict?.level == app.phoneapps.calls.smart.Level.SPAM) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            Spacer(Modifier.height(12.dp))
            Dialpad { num += it }
            if (sims.size > 1) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in sims) FilterChip(selected = s.handle == sim?.handle, onClick = { sim = if (s.handle == sim?.handle) null else s }, label = { Text(s.label) })
            }
            Spacer(Modifier.height(16.dp))
            FloatingActionButton(onClick = { if (serviceCode) askCode = true else { requestCall(ctx, num, sim?.handle); onDismiss() } }, containerColor = androidx.compose.ui.graphics.Color(0xFF2E7D32),
                contentColor = androidx.compose.ui.graphics.Color.White) { Icon(Icons.Filled.Call, "Позвонить") }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NumberSheet(info: CallerInfo, onDismiss: () -> Unit, onToggleHidden: () -> Unit, onDeleteFromLog: () -> Unit,
                         onEdit: (Long) -> Unit = {}, onMakeHidden: (Long) -> Unit = {}, onMakeVisible: (Long) -> Unit = {},
                         always: Boolean = false, onToggleAlways: () -> Unit = {}, blocked: Boolean = false, onToggleBlocked: () -> Unit = {}, pinned: Boolean = false, onTogglePin: () -> Unit = {},
                         pause: Int? = null, commonPause: Int = 0, onPause: (Int?) -> Unit = {}) {
    val ctx = LocalContext.current
    var lookEditor by remember { mutableStateOf(false) }
    var askHide by remember { mutableStateOf(false) }
    var askPause by remember { mutableStateOf(false) }
    if (askPause) PauseDialog(info.title, pause, commonPause, onDismiss = { askPause = false }) { askPause = false; onPause(it) }
    var askUnhide by remember { mutableStateOf(false) }
    if (askHide) info.contactId?.let { id -> MakeHiddenDialog(info.title, onDismiss = { askHide = false }) { askHide = false; onMakeHidden(id) } }
    if (askUnhide) info.contactId?.let { id -> MakeVisibleDialog(info.title, onDismiss = { askUnhide = false }) { askUnhide = false; onMakeVisible(id) } }
    if (lookEditor) app.phoneapps.calls.ui.LookEditor(Numbers.key(info.raw), info.title, info.contactName?.firstOrNull { it.isLetter() }, onDismiss = { lookEditor = false })
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = info.contactId ?: return@rememberLauncherForActivityResult
        if (r.resultCode != android.app.Activity.RESULT_OK) return@rememberLauncherForActivityResult
        if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return@rememberLauncherForActivityResult }
        val uri: Uri? = if (android.os.Build.VERSION.SDK_INT >= 33) r.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            else @Suppress("DEPRECATION") r.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        // Мелодию контакта играет сама система при входящем (CALL07).
        val ok = runCatching {
            ctx.contentResolver.update(ContactsContract.Contacts.CONTENT_URI, ContentValues().apply { put(ContactsContract.Contacts.CUSTOM_RINGTONE, uri?.toString()) },
                "${ContactsContract.Contacts._ID}=?", arrayOf(id.toString()))
        }.isSuccess
        Toast.makeText(ctx, if (ok) "Мелодия контакта сохранена" else "Нет доступа к контактам", Toast.LENGTH_SHORT).show()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(info, 56.dp); Spacer(Modifier.width(16.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(info.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f, fill = false))
                        if (info.hidden) { Spacer(Modifier.width(8.dp)); Icon(Icons.Outlined.Lock, "Скрытый контакт", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
                    }
                    if (info.subtitle.isNotBlank()) Text(info.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (blocked) Text("В чёрном списке: звонки сбрасываются", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(16.dp))
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.padding(16.dp)) { FactsList(info.facts()) }
            }
            Spacer(Modifier.height(16.dp))
            // Мессенджеры этого контакта: чат, звонок, видео — открываются в самом приложении.
            val links by produceState(emptyList<app.phoneapps.calls.data.MessengerLink>(), info.contactId) {
                value = info.contactId?.let { app.phoneapps.calls.data.Messengers.forContact(ctx, it) }.orEmpty()
            }
            for ((m, ls) in links.groupBy { it.messenger }) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        app.phoneapps.calls.data.Messengers.icon(ctx, m)?.let { androidx.compose.foundation.Image(it, null, Modifier.size(32.dp).clip(CircleShape)) }
                        Spacer(Modifier.width(10.dp))
                        Text(m.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        for (l in ls) FilledTonalButton(onClick = { app.phoneapps.calls.data.Messengers.open(ctx, l); onDismiss() }, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.padding(start = 6.dp)) {
                            Icon(when (l.kind) { app.phoneapps.calls.data.LinkKind.CHAT -> Icons.Outlined.Sms; app.phoneapps.calls.data.LinkKind.CALL -> Icons.Filled.Call; else -> Icons.Outlined.Videocam }, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp)); Text(l.kind.title)
                        }
                    }
                }
            }
            // Незнакомый номер: посмотреть имя в установленных приложениях (Telegram, WhatsApp, определители).
            val digits = Numbers.e164(info.raw)?.removePrefix("+")
            if (info.contactId == null && !info.withheld && digits != null && digits.length >= 11) {
                val targets = remember { app.phoneapps.calls.data.NumberLookup.targets(ctx) }
                if (targets.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Кто это? Посмотреть имя по номеру", style = MaterialTheme.typography.titleSmall)
                        Text("Имя покажет само приложение, если человек разрешил находить себя по номеру. «Аккаунт не существует» значит: номера нет в этом мессенджере или поиск по нему скрыт — у спам-номеров так почти всегда.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // Вошли в Telegram в «Именах из Telegram» — ответ уже есть здесь, открывать мессенджер не нужно.
                        info.tg?.let { tg ->
                            val line = when (tg.status) {
                                "FOUND" -> "Telegram: " + (tg.name ?: "есть аккаунт") + (tg.username?.let { " (@$it)" } ?: "")
                                "NOT_FOUND" -> "Telegram: номера нет или он скрыт от поиска"
                                "PENDING" -> "Telegram: проверяю…"
                                else -> null
                            }
                            line?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
                        }
                        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (t in targets.filterNot { it.kind == app.phoneapps.calls.data.LookupTarget.Kind.TELEGRAM && info.tg?.status == "NOT_FOUND" }) FilledTonalButton(onClick = { app.phoneapps.calls.data.NumberLookup.open(ctx, t, digits, info.tg?.username) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                                val icon = remember(t.pkg) { runCatching { ctx.packageManager.getApplicationIcon(t.pkg).toBitmap(64, 64).asImageBitmap() }.getOrNull() }
                                icon?.let { androidx.compose.foundation.Image(it, null, Modifier.size(20.dp).clip(CircleShape)); Spacer(Modifier.width(6.dp)) }
                                Text(t.title)
                            }
                        }
                    }
                }
            }
            if (!info.withheld) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { requestCall(ctx, info.raw); onDismiss() }) { Icon(Icons.Filled.Call, null); Spacer(Modifier.width(6.dp)); Text("Позвонить") }
                    // Больше одной SIM: позвонить с нужной, не меняя настройку телефона.
                    val sims by app.phoneapps.calls.sim.Sims.state.collectAsStateWithLifecycle()
                    if (sims.size > 1) for (s in sims) OutlinedButton(onClick = { requestCall(ctx, info.raw, s.handle); onDismiss() }) {
                        Icon(Icons.Outlined.SimCard, null); Spacer(Modifier.width(6.dp)); Text(s.label)
                    }
                    OutlinedButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Номер", Numbers.e164(info.raw) ?: info.raw))
                        Toast.makeText(ctx, "Номер скопирован", Toast.LENGTH_SHORT).show()
                    }) { Icon(Icons.Outlined.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text("Копировать") }
                    // Свой отсчёт перед звонком этому человеку; без ✓ — общий из настроек.
                    if (pause != null) FilledTonalButton(onClick = { askPause = true }) { Icon(Icons.Outlined.Timer, null); Spacer(Modifier.width(6.dp)); Text("Отсчёт: ${app.phoneapps.calls.data.CallPauses.label(pause)} ✓") }
                    else OutlinedButton(onClick = { askPause = true }) { Icon(Icons.Outlined.Timer, null); Spacer(Modifier.width(6.dp)); Text("Отсчёт: ${app.phoneapps.calls.data.CallPauses.label(commonPause)}") }
                    // Закрепить можно только контакт: он встанет вверху вкладки «Контакты».
                    if (info.contactId != null) {
                        if (pinned) FilledTonalButton(onClick = onTogglePin) { Icon(Icons.Outlined.PushPin, null); Spacer(Modifier.width(6.dp)); Text("Закреплён ✓") }
                        else OutlinedButton(onClick = onTogglePin) { Icon(Icons.Outlined.PushPin, null); Spacer(Modifier.width(6.dp)); Text("Закрепить") }
                    }
                    // Как звонит этот номер: «всегда со звуком», «без звука» и чёрный список исключают друг друга.
                    if (always) FilledTonalButton(onClick = onToggleAlways) { Icon(Icons.Outlined.NotificationsActive, null); Spacer(Modifier.width(6.dp)); Text("Всегда со звуком ✓") }
                    else OutlinedButton(onClick = onToggleAlways) { Icon(Icons.Outlined.NotificationsActive, null); Spacer(Modifier.width(6.dp)); Text("Всегда со звуком") }
                    OutlinedButton(onClick = onToggleHidden) { Icon(if (info.userHidden) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff, null); Spacer(Modifier.width(6.dp)); Text(if (info.userHidden) "Вернуть звук" else "Звонить без звука") }
                    OutlinedButton(onClick = onToggleBlocked) { Icon(Icons.Outlined.Block, null); Spacer(Modifier.width(6.dp)); Text(if (blocked) "Убрать из чёрного списка" else "В чёрный список") }
                    OutlinedButton(onClick = { lookEditor = true }) { Icon(Icons.Outlined.Palette, null); Spacer(Modifier.width(6.dp)); Text("Иконка и цвет") }
                    // Мелодию контакта играет система, а скрытый контакт ей не виден — поэтому только у обычных.
                    if (info.contactId != null && !info.hidden) OutlinedButton(onClick = {
                        picker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Мелодия: ${info.title}"))
                    }) { Icon(Icons.Outlined.MusicNote, null); Spacer(Modifier.width(6.dp)); Text("Мелодия контакта") }
                    info.contactId?.let { id ->
                        OutlinedButton(onClick = { onEdit(id) }) { Icon(Icons.Outlined.Edit, null); Spacer(Modifier.width(6.dp)); Text("Изменить") }
                        if (info.hidden) OutlinedButton(onClick = { askUnhide = true }) { Icon(Icons.Outlined.LockOpen, null); Spacer(Modifier.width(6.dp)); Text("Сделать обычным") }
                        else OutlinedButton(onClick = { askHide = true }) { Icon(Icons.Outlined.Lock, null); Spacer(Modifier.width(6.dp)); Text("Сделать скрытым") }
                    }
                    OutlinedButton(onClick = onDeleteFromLog) { Icon(Icons.Outlined.Delete, null); Spacer(Modifier.width(6.dp)); Text("Удалить из журнала") }
                }
            }
        }
    }
}

/** Подтверждение «Сделать скрытым»: что произойдёт с контактом, понятным языком. */
@Composable
internal fun MakeHiddenDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Lock, null) },
        title = { Text("Сделать контакт скрытым?") },
        text = {
            Text("«$name» будет храниться только в этой звонилке и исчезнет из контактов телефона. WhatsApp, Telegram и другие приложения " +
                "перестанут его видеть; если контакт синхронизировался с аккаунтом (например, Google), он удалится и оттуда.\n\n" +
                "Звонки, SMS, имя на входящем и в журнале останутся как у обычного контакта. Скрытые контакты не попадают в резервную копию " +
                "и общий экспорт: при удалении звонилки они пропадут. Сохранить их можно в «Настройки → Экспорт скрытых контактов».")
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Скрыть") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Подтверждение «Сделать обычным». */
@Composable
internal fun MakeVisibleDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.LockOpen, null) },
        title = { Text("Сделать контакт обычным?") },
        text = { Text("«$name» вернётся в контакты телефона (в аккаунт по умолчанию). Его снова увидят WhatsApp, Telegram и другие приложения.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Перенести") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

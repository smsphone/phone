package app.phoneapps.calls.record

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.REC_ALL
import app.phoneapps.calls.data.REC_BUTTON
import app.phoneapps.calls.data.REC_OFF
import app.phoneapps.calls.data.REC_UNKNOWN
import app.phoneapps.calls.volte.ShizukuCard
import app.phoneapps.calls.volte.Volte
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Строка списка: запись и имя собеседника (как его знает звонилка сейчас). */
private data class Row(val rec: Recording, val title: String)

/** Настройки → «Запись звонков»: когда писать и сами записи. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordScreen(s: AppSettings, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val shizuku by Volte.state.collectAsStateWithLifecycle()
    val version by CallRecorder.changes.collectAsStateWithLifecycle()
    val rows by produceState<List<Row>?>(null, version) {
        value = withContext(Dispatchers.IO) {
            Recordings.list(ctx).map { r -> Row(r, if (r.name.number.isEmpty()) "Номер скрыт" else Graph.identify.info(r.name.number, askTg = false).title) }
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf<Recording?>(null) }
    var saving by remember { mutableStateOf<File?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        val f = saving; saving = null
        if (uri != null && f != null) scope.launch { note = if (copy(ctx, f, uri)) "Сохранено" else "Не получилось сохранить файл" }
    }
    BackHandler { onBack() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { Volte.refreshShizuku() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
                Text("Запись звонков", style = MaterialTheme.typography.titleLarge)
            }
            Hint("Android не даёт обычным приложениям слышать разговор. «Телефон» записывает его через Shizuku, без root: слышно обе стороны, собеседнику ничего не проигрывается.")
        }
        if (!CallRecorder.supported) { item { Hint("Нужен Android 12 или новее.") }; return@LazyColumn }
        item { ShizukuCard(shizuku.shizuku, "Можно записывать.") }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Записывать", style = MaterialTheme.typography.bodyLarge)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, t) in listOf(REC_OFF to "Выкл", REC_BUTTON to "По кнопке", REC_UNKNOWN to "Незнакомые сами", REC_ALL to "Все сами"))
                        FilterChip(s.recordMode == m, onClick = { scope.launch { Graph.settings.update { it.copy(recordMode = m) } } }, label = { Text(t) })
                }
            }
            Hint(when (s.recordMode) {
                REC_OFF -> "Кнопки записи на экране разговора нет."
                REC_BUTTON -> "Во время разговора под временем появится кнопка «Записать»."
                REC_UNKNOWN -> "Разговоры с номерами не из контактов пишутся сами. Остальные — по кнопке."
                else -> "Все разговоры пишутся сами, кроме конференций. Остановить можно на экране разговора."
            })
            Hint("Записи лежат внутри приложения: другие приложения их не видят, но при удалении «Телефона» они пропадут. Нужную сохраните или отправьте. Правила записи разговоров в странах разные: где-то собеседника нужно предупредить.")
        }
        item {
            val list = rows.orEmpty()
            Text(if (list.isEmpty()) "Записи" else "Записи: ${list.size}, " + Formatter.formatShortFileSize(ctx, list.sumOf { it.rec.file.length() }),
                style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp))
            note?.let { Hint(it) }
            if (rows?.isEmpty() == true) Hint("Пока пусто.")
        }
        items(rows.orEmpty(), key = { it.rec.file.name }) { row ->
            val n = row.rec.name
            val id = row.rec.file.name
            Column {
                ListItem(modifier = Modifier.clickable { open = if (open == id) null else id },
                    headlineContent = { Text(row.title, maxLines = 1) },
                    supportingContent = {
                        val at = DateUtils.formatDateTime(ctx, n.startedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
                        Text(listOfNotNull(at, DateUtils.formatElapsedTime(n.seconds.toLong()), n.number.takeIf { it.isNotEmpty() && it != row.title }).joinToString(" · "))
                    },
                    leadingContent = { Icon(if (n.incoming) Icons.AutoMirrored.Outlined.CallReceived else Icons.AutoMirrored.Outlined.CallMade, if (n.incoming) "Входящий" else "Исходящий") })
                if (open == id) {
                    Player(row.rec)
                    FlowRow(Modifier.padding(horizontal = 8.dp)) {
                        TextButton(onClick = { share(ctx, row.rec.file) }) { Text("Отправить") }
                        TextButton(onClick = { saving = row.rec.file; note = null; save.launch(id) }) { Text("Сохранить в файл") }
                        TextButton(onClick = { ask = row.rec }) { Text("Удалить", color = cs.error) }
                    }
                }
            }
        }
    }

    ask?.let { r ->
        AlertDialog(onDismissRequest = { ask = null },
            title = { Text("Удалить запись?") }, text = { Text("Вернуть её будет нельзя.") },
            confirmButton = { TextButton(onClick = {
                ask = null; open = null
                scope.launch { withContext(Dispatchers.IO) { r.file.delete() }; CallRecorder.changed() }
            }) { Text("Удалить", color = cs.error) } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Отмена") } })
    }
}

/** Проигрыватель раскрытой записи; закрыли строку или экран — звук останавливается. */
@Composable
private fun Player(rec: Recording) {
    var player by remember(rec.file) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(rec.file) { mutableStateOf(false) }
    var failed by remember(rec.file) { mutableStateOf(false) }
    var pos by remember(rec.file) { mutableFloatStateOf(0f) }
    var drag by remember(rec.file) { mutableStateOf(false) }
    val total = rec.name.seconds.coerceAtLeast(1) * 1000f
    DisposableEffect(rec.file) {
        val p = MediaPlayer()
        val ok = runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(rec.file.path)
            p.setOnCompletionListener { playing = false; pos = 0f; runCatching { it.seekTo(0) } }
            p.prepare() // файл на диске, готовится за миллисекунды
        }.isSuccess
        if (ok) player = p else failed = true
        onDispose { player = null; p.release() }
    }
    LaunchedEffect(playing) {
        while (playing) { if (!drag) runCatching { player?.let { pos = it.currentPosition.toFloat() } }; delay(200) }
    }
    if (failed) { Hint("Файл не открывается."); return }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            val p = player ?: return@IconButton
            runCatching { if (playing) p.pause() else p.start() }.onSuccess { playing = !playing }
        }) { Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Пауза" else "Слушать") }
        Slider(pos.coerceIn(0f, total), { drag = true; pos = it }, Modifier.weight(1f), valueRange = 0f..total,
            onValueChangeFinished = { drag = false; runCatching { player?.seekTo(pos.toInt()) } })
        Text(DateUtils.formatElapsedTime((pos / 1000).toLong()), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
    }
}

private suspend fun copy(ctx: Context, from: File, to: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching { ctx.contentResolver.openOutputStream(to)!!.use { o -> from.inputStream().use { it.copyTo(o) } } }.isSuccess
}

private fun share(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".recordings", f)
    val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
}

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

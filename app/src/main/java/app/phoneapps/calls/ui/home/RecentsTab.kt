package app.phoneapps.calls.ui.home

import android.provider.CallLog
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallMissed
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.LogEntry
import app.phoneapps.calls.data.MessengerLink
import app.phoneapps.calls.data.Recents
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.ui.Avatar
import app.phoneapps.calls.ui.GroupHeader
import app.phoneapps.calls.ui.segment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** links — мессенджеры контактов по id; нужны, только если нажатие открывает чат. */
@Composable
internal fun RecentsTab(rows: List<Pair<LogEntry, CallerInfo>>, s: AppSettings, links: Map<Long, List<MessengerLink>>,
                        onOpen: (CallerInfo) -> Unit, onEdit: (Long) -> Unit, onDelete: (LogEntry) -> Unit) {
    val ctx = LocalContext.current
    if (rows.isEmpty()) { Empty(if (Recents.allowed(ctx)) "Журнал звонков пуст" else "Нет доступа к журналу звонков"); return }
    // По дням: «Сегодня», «Вчера», дальше дата — так проще найти нужный звонок.
    val groups = remember(rows) { rows.groupBy { dayLabel(it.first.date) }.toList() }
    // Список держится за ключ верхней строки, и первый звонок нового дня вставал бы выше экрана. Стояли в начале — там и остаёмся.
    val list = rememberLazyListState()
    val top = rows.first().first.id
    val shownTop = remember { longArrayOf(top) }
    SideEffect { if (shownTop[0] != top) { shownTop[0] = top; if (list.firstVisibleItemIndex == 0) list.requestScrollToItem(0) } }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 96.dp)) {
        for ((day, calls) in groups) {
            item(key = "h_" + day) { GroupHeader(day) }
            itemsIndexed(calls, key = { _, it -> it.first.id }) { i, (e, info) ->
                CallRow(e, info, s.contactTap, links[info.contactId].orEmpty(), Modifier.animateItem().segment(i, calls.size), { onOpen(info) }, onEdit) { onDelete(e) }
            }
        }
    }
}

private val hhmm = java.text.SimpleDateFormat("HH:mm", java.util.Locale("ru"))
private val dayFmt = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale("ru"))

private fun dayLabel(t: Long): String {
    val c = java.util.Calendar.getInstance(); val d = java.util.Calendar.getInstance().apply { timeInMillis = t }
    fun same(a: java.util.Calendar, b: java.util.Calendar) = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    if (same(c, d)) return "Сегодня"
    c.add(java.util.Calendar.DAY_OF_YEAR, -1)
    if (same(c, d)) return "Вчера"
    return dayFmt.format(java.util.Date(t)).replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CallRow(e: LogEntry, info: CallerInfo, mode: Int, links: List<MessengerLink>, modifier: Modifier, onDetails: () -> Unit, onEdit: (Long) -> Unit, onDelete: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    // Звонящий сбросил сразу (прозвенело меньше 2,5 с): не красный «Пропущенный», а серое «Сбросили сразу».
    val flash = e.type == CallLog.Calls.MISSED_TYPE && remember(e.id) { app.phoneapps.calls.incall.FlashCalls.isFlash(ctx, app.phoneapps.calls.smart.Numbers.key(e.number), e.date) }
    val missed = !flash && (e.type == CallLog.Calls.MISSED_TYPE || e.type == CallLog.Calls.REJECTED_TYPE)
    // Больше одной SIM — видно, на какую звонили.
    val sims by app.phoneapps.calls.sim.Sims.state.collectAsStateWithLifecycle()
    val sim = remember(sims, e.simId) { app.phoneapps.calls.sim.Sims.labelById(e.simId) }
    // Новый пропущенный (ещё не смотрели): строка подсвечена, имя жирное, красная точка.
    val fresh = e.isNew && missed && !e.silencedByScreening
    val (icon, kind, tint) = when {
        e.silencedByScreening -> Triple(Icons.AutoMirrored.Outlined.CallMissed, "Тихий", cs.onSurfaceVariant)
        flash -> Triple(Icons.AutoMirrored.Outlined.CallMissed, if (info.contactName == null) "Сбросили сразу · не перезванивайте незнакомым" else "Сбросили сразу", cs.onSurfaceVariant)
        e.type == CallLog.Calls.OUTGOING_TYPE -> Triple(Icons.AutoMirrored.Outlined.CallMade, "Исходящий", cs.primary)
        e.type == CallLog.Calls.INCOMING_TYPE -> Triple(Icons.AutoMirrored.Outlined.CallReceived, "Входящий", Color(0xFF34A853))
        e.type == CallLog.Calls.BLOCKED_TYPE -> Triple(Icons.Outlined.Block, "Заблокирован", cs.onSurfaceVariant)
        e.type == CallLog.Calls.REJECTED_TYPE -> Triple(Icons.AutoMirrored.Outlined.CallMissed, "Отклонён", cs.error)
        else -> Triple(Icons.AutoMirrored.Outlined.CallMissed, "Пропущенный", cs.error)
    }
    // «Сбросили сразу» с незнакомого номера: на перезвон и рассчитано, поэтому касание открывает сведения.
    val chat = tapChat(mode, links)
    val tap = rowTap(mode, info.withheld, info.risky || flash && info.contactName == null, chat != null)
    var menu by remember { mutableStateOf(false) }
    Box(modifier) { ListItem(
        modifier = Modifier.combinedClickable(onLongClickLabel = "Меню", onLongClick = { menu = true }) { runTap(ctx, tap, e.number, chat, onDetails) },
        colors = ListItemDefaults.colors(containerColor = if (fresh) cs.errorContainer.copy(alpha = 0.55f) else Color.Transparent),
        leadingContent = { Avatar(info, 46.dp) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fresh) { Box(Modifier.size(10.dp).background(cs.error, androidx.compose.foundation.shape.CircleShape).semantics { contentDescription = "Новый" }); Spacer(Modifier.width(8.dp)) }
                Text(info.title + if (e.count > 1) " (${e.count})" else "", maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, color = if (missed && !e.silencedByScreening) cs.error else cs.onSurface,
                    fontWeight = if (fresh) androidx.compose.ui.text.font.FontWeight.Bold else null)
            }
        },
        supportingContent = {
            Column {
                // Метка и полный номер — всегда.
                if (info.subtitle.isNotBlank()) Text(info.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Icon(icon, null, Modifier.size(16.dp), tint = tint)
                    Spacer(Modifier.width(4.dp))
                    Text(kind + " · " + hhmm.format(Date(e.date)) + (if (e.duration > 0) " · " + dur(e.duration) else "") + (sim?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium, color = if (tint == cs.error) cs.error else cs.onSurfaceVariant)
                }
            }
        },
        trailingContent = { RowButton(tap, e.number, info.withheld, onDetails) },
    )
        RowMenu(menu, { menu = false }, info, onDetails, onEdit, if (e.count > 1) "Удалить записи (${e.count})" else "Удалить запись", onDelete)
    }
}

private fun dur(s: Long) = if (s >= 60) "${s / 60} мин ${s % 60} с" else "$s с"

@Composable
internal fun Empty(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

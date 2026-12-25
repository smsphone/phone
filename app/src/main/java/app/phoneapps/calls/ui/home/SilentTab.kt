package app.phoneapps.calls.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.HiddenNumber
import app.phoneapps.calls.data.MessengerLink
import app.phoneapps.calls.data.SilencedCall
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFmt = SimpleDateFormat("d MMM, HH:mm", Locale("ru"))

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SilentTab(log: List<Pair<SilencedCall, CallerInfo>>, hidden: List<HiddenNumber>, s: AppSettings, links: Map<Long, List<MessengerLink>>,
                       onOpen: (String) -> Unit, onUnhide: (String) -> Unit, onEdit: (Long) -> Unit, onDelete: (SilencedCall) -> Unit) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize()) {
        item { Text("Здесь звонки, которые прозвонили без звука. Они не сброшены: их видно в журнале, можно перезвонить.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        if (hidden.isNotEmpty()) {
            item { Text("Скрытые вами номера", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            items(hidden, key = { "h" + it.key }) { h ->
                ListItem(modifier = Modifier.clickable { onOpen(h.label) }, headlineContent = { Text(Numbers.technical(h.label)) },
                    trailingContent = { TextButton(onClick = { onUnhide(h.key) }) { Text("Вернуть звук") } })
            }
        }
        item { Text("Тихие звонки", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        if (log.isEmpty()) item { Text("Пока не было", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp)) }
        items(log, key = { "s" + it.first.id }) { (e, info) ->
            val chat = tapChat(s.contactTap, links[info.contactId].orEmpty())
            val tap = rowTap(s.contactTap, info.withheld, info.risky, chat != null)
            val details = { onOpen(e.number) }
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.animateItem()) {
            ListItem(modifier = Modifier.combinedClickable(onLongClickLabel = "Меню", onLongClick = { menu = true }) { runTap(ctx, tap, e.number, chat, details) },
                headlineContent = { Text(e.label) },
                trailingContent = { RowButton(tap, e.number, info.withheld, details) },
                supportingContent = { Text(listOf(Numbers.technical(e.number), e.reason, timeFmt.format(Date(e.time))).filter { it.isNotBlank() }.distinct().joinToString(" · ")) })
            RowMenu(menu, { menu = false }, info, details, onEdit, "Удалить из «Тихих»") { onDelete(e) }
            }
        }
    }
}

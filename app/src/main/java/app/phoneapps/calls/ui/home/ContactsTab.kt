package app.phoneapps.calls.ui.home

import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone as P
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.AppSettings
import app.phoneapps.calls.data.ContactOrder
import app.phoneapps.calls.data.HiddenContacts
import app.phoneapps.calls.placeCall
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.ui.Avatar
import app.phoneapps.calls.ui.GroupHeader
import app.phoneapps.calls.ui.segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** hidden — скрытый контакт (id отрицательный): хранится только в звонилке. */
internal data class ContactRow(val id: Long, val name: String, val number: String, val starred: Boolean = false, val photo: String? = null, val hidden: Boolean = false,
    /** Ключи всех номеров контакта (в строке показан первый): по ним ищутся закреплённые. */
    val keys: List<String> = listOf(Numbers.key(number)))

/** Контакты (системные и скрытые) + сколько раз звонили (по журналу) + свой порядок — читается в фоне. */
internal suspend fun loadContacts(ctx: android.content.Context, order: app.phoneapps.calls.data.ContactOrder): ContactsData = withContext(Dispatchers.IO) {
    // Демо-сборка: вымышленные контакты и частота по демо-журналу; книга телефона и журнал не читаются.
    if (app.phoneapps.calls.BuildConfig.DEMO) return@withContext ContactsData(app.phoneapps.calls.demo.DemoMode.contactRows(), app.phoneapps.calls.demo.DemoMode.frequency(), order.load(), true, app.phoneapps.calls.data.Messengers.all(ctx))
    // Скрытые видны и без доступа к контактам телефона: они в памяти приложения.
    val hidden = HiddenContacts.store.list().filter { it.firstNumber.isNotBlank() }
        .map { h -> ContactRow(h.id, h.name, h.firstNumber, h.draft.starred, HiddenContacts.photoUri(h), hidden = true,
            keys = h.draft.phones.map { Numbers.key(it.value) }.filter { it.isNotEmpty() }.distinct()) }
    val system = if (!Graph.identify.canReadContacts()) emptyList() else runCatching {
        ctx.contentResolver.query(P.CONTENT_URI, arrayOf(P.CONTACT_ID, P.DISPLAY_NAME, P.NUMBER, P.STARRED, P.PHOTO_THUMBNAIL_URI), null, null, "${P.DISPLAY_NAME} COLLATE LOCALIZED ASC")?.use { c ->
            buildList { while (c.moveToNext()) add(ContactRow(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3) == 1, c.getString(4))) }
        }
    }.getOrNull().orEmpty().groupBy { it.id }.values.map { g -> if (g.size == 1) g[0] else g[0].copy(keys = g.map { Numbers.key(it.number) }.distinct()) }
    if (system.isEmpty() && hidden.isEmpty()) return@withContext ContactsData(loaded = true)
    val collator = java.text.Collator.getInstance(java.util.Locale("ru"))
    val rows = if (hidden.isEmpty()) system else (system + hidden).sortedWith { a, b -> collator.compare(a.name, b.name) }
    val freq = runCatching {
        ctx.contentResolver.query(android.provider.CallLog.Calls.CONTENT_URI, arrayOf(android.provider.CallLog.Calls.NUMBER), null, null, null)?.use { c ->
            val m = HashMap<String, Int>(); while (c.moveToNext()) { val k = Numbers.key(c.getString(0).orEmpty()); m[k] = (m[k] ?: 0) + 1 }; m
        }
    }.getOrNull().orEmpty()
    ContactsData(rows, freq, order.load(), true, app.phoneapps.calls.data.Messengers.all(ctx))
}

private fun ContactsData.sorted(mode: Int): List<ContactRow> = when (mode) {
    1 -> rows.sortedByDescending { freq[Numbers.key(it.number)] ?: 0 }
    2 -> rows.withIndex().sortedBy { (i, r) -> order[r.id] ?: (100_000 + i) }.map { it.value }
    else -> rows
}

/** Список контактов: только смотреть и звонить. Порядок меняется в Настройках — случайно ничего не сломать. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ContactsTab(s: AppSettings, data: ContactsData, q: String, onlyHidden: Boolean, onOpen: (String) -> Unit, onEdit: (Long) -> Unit) {
    // Поиск, фильтр «Скрытые» (замок) и «Новый скрытый контакт» — значки в шапке (MainActivity).
    val ctx = LocalContext.current
    // Список приходит из HomeViewModel: он сам следит за изменениями контактов (в т.ч. когда WhatsApp/Telegram досинхронизировали свои записи).
    val sorted = remember(data, s.contactSort, onlyHidden) { data.sorted(s.contactSort).let { l -> if (onlyHidden) l.filter { it.hidden } else l } }
    val list = remember(sorted, q) { val t = q.trim().lowercase(); if (t.isEmpty()) sorted else sorted.filter { it.name.lowercase().contains(t) || Numbers.key(it.number).contains(t.filter(Char::isDigit).ifEmpty { "\u0000" }) } }
    Column {
        if (data.loaded && list.isEmpty()) Empty(when {
            onlyHidden && q.isBlank() -> "Скрытых контактов нет. Их видит только звонилка: WhatsApp, Telegram и другие приложения — нет."
            onlyHidden -> "Не найдено"
            Graph.identify.canReadContacts() -> "Нет контактов"
            else -> "Нет доступа к контактам"
        })
        else LazyColumn {
            // Закреплённые — первыми при любой сортировке; в общем списке ниже они тоже остаются на своём месте.
            val pins = if (q.isBlank()) app.phoneapps.calls.data.Pins.pick(list, s.pinned) { it.keys } else emptyList()
            if (pins.isNotEmpty()) {
                item(key = "pin_h") { GroupHeader("Закреплённые") }
                itemsIndexed(pins, key = { _, c -> "p" + c.id }) { i, c -> ContactItem(c, s, ctx, onOpen, onEdit, Modifier.animateItem().segment(i, pins.size), if (s.showMessengers) data.msgr[c.id].orEmpty() else emptyList(), pin = true) }
            }
            val fav = if (q.isBlank() && s.contactSort != 2) list.filter { it.starred && it !in pins } else emptyList()
            if (fav.isNotEmpty()) {
                item(key = "fav_h") { GroupHeader("Избранные") }
                itemsIndexed(fav, key = { _, c -> "f" + c.id }) { i, c -> ContactItem(c, s, ctx, onOpen, onEdit, Modifier.animateItem().segment(i, fav.size), if (s.showMessengers) data.msgr[c.id].orEmpty() else emptyList()) }
            }
            // По алфавиту — группы по первой букве; иначе — одна группа.
            val groups = if (s.contactSort == 0 && q.isBlank()) list.groupBy { it.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#" }.toList()
                         else listOf((if (q.isBlank()) "Все контакты" else "Найдено") to list)
            for ((h, g) in groups) {
                item(key = "h_" + h) { GroupHeader(h) }
                itemsIndexed(g, key = { _, c -> c.id }) { i, c -> ContactItem(c, s, ctx, onOpen, onEdit, Modifier.animateItem().segment(i, g.size), if (s.showMessengers) data.msgr[c.id].orEmpty() else emptyList()) }
            }
        }
    }
}

/** Окно «Порядок контактов» (только из Настроек): сортировка и перетаскивание за ≡. */
@Composable
internal fun ContactOrderEditor(s: AppSettings, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val order = remember { app.phoneapps.calls.data.ContactOrder(ctx) }
    val data by produceState(ContactsData()) { value = loadContacts(ctx, order) }
    val items = remember(data, s.contactSort) { data.sorted(s.contactSort).toMutableStateList() }
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 72.dp.toPx() }
    androidx.activity.compose.BackHandler { onDone() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Порядок контактов", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = onDone) { Text("Готово") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, t) in listOf("А–Я", "Частые", "Свой порядок").withIndex())
                FilterChip(s.contactSort == i, onClick = { scope.launch { Graph.settings.update { it.copy(contactSort = i) } } }, label = { Text(t) },
                    leadingIcon = if (s.contactSort == i) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null)
        }
        val reorder = s.contactSort == 2
        Text(if (reorder) "Перетаскивайте контакты за ≡. Порядок сохраняется сразу." else "Чтобы расставить вручную, выберите «Свой порядок».",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { c ->
                val dragging = dragId == c.id
                val info = remember(c.id, c.photo) { CallerInfo(c.number, c.name, c.id, null, c.photo, null, null, false, hidden = c.hidden) }
                ListItem(
                    modifier = if (dragging) Modifier.zIndex(1f).graphicsLayer { translationY = dragDy; shadowElevation = 12f; scaleX = 1.02f; scaleY = 1.02f } else Modifier.animateItem(),
                    leadingContent = { Avatar(info, 40.dp) },
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (c.hidden) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.Lock, "Скрытый контакт", Modifier.size(16.dp)) }
                        }
                    },
                    supportingContent = { Text(Numbers.technical(c.number), maxLines = 1) },
                    trailingContent = {
                        if (reorder) Icon(Icons.Filled.DragHandle, "Перетащить", Modifier.size(48.dp).padding(12.dp).pointerInput(c.id) {
                            detectDragGestures(
                                onDragStart = { dragId = c.id; dragDy = 0f },
                                onDrag = { ch, d -> ch.consume(); dragDy += d.y
                                    val from = items.indexOfFirst { it.id == c.id }
                                    val to = (from + (dragDy / rowPx).toInt()).coerceIn(0, items.lastIndex)
                                    if (to != from) { items.add(to, items.removeAt(from)); dragDy -= (to - from) * rowPx } },
                                onDragEnd = { dragId = null; dragDy = 0f; scope.launch { order.save(items.map { it.id }) } },
                                onDragCancel = { dragId = null; dragDy = 0f },
                            )
                        })
                    },
                )
            }
        }
    }
}

internal data class ContactsData(val rows: List<ContactRow> = emptyList(), val freq: Map<String, Int> = emptyMap(), val order: Map<Long, Int> = emptyMap(), val loaded: Boolean = false,
    val msgr: Map<Long, List<app.phoneapps.calls.data.MessengerLink>> = emptyMap())

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ContactItem(c: ContactRow, s: AppSettings, ctx: android.content.Context, onOpen: (String) -> Unit, onEdit: (Long) -> Unit, modifier: Modifier,
                        links: List<app.phoneapps.calls.data.MessengerLink> = emptyList(), pin: Boolean = false) {
    fun chat(m: Set<app.phoneapps.calls.data.Messenger>) = links.firstOrNull { it.messenger in m && it.kind == app.phoneapps.calls.data.LinkKind.CHAT }
    val wa = setOf(app.phoneapps.calls.data.Messenger.WHATSAPP, app.phoneapps.calls.data.Messenger.WA_BUSINESS)
    val tg = setOf(app.phoneapps.calls.data.Messenger.TELEGRAM)
    val tap: () -> Unit = {
        when (s.contactTap) {
            app.phoneapps.calls.data.TAP_CALL -> placeCall(ctx, c.number)
            app.phoneapps.calls.data.TAP_SMS -> if (app.phoneapps.calls.BuildConfig.DEMO) app.phoneapps.calls.demo.DemoMode.toast(ctx) else runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + c.number))) }
            app.phoneapps.calls.data.TAP_WHATSAPP -> chat(wa)?.let { app.phoneapps.calls.data.Messengers.open(ctx, it) } ?: onOpen(c.number)
            app.phoneapps.calls.data.TAP_TELEGRAM -> chat(tg)?.let { app.phoneapps.calls.data.Messengers.open(ctx, it) } ?: onOpen(c.number)
            else -> onOpen(c.number)
        }
    }
    val info = remember(c.id, c.number, c.photo, c.hidden) { CallerInfo(c.number, c.name, c.id, null, c.photo, null, null, false, hidden = c.hidden) }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.combinedClickable(
            onClick = tap,
            onLongClick = { onEdit(c.id) },
        ),
        leadingContent = { Avatar(info, 44.dp) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                if (pin) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.PushPin, "Закреплён", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                // Замок — скрытый контакт: его видит только звонилка.
                if (c.hidden) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.Lock, "Скрытый контакт", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                // Значки мессенджеров, в которых есть этот контакт.
                for (m in links.map { it.messenger }.distinct()) app.phoneapps.calls.data.Messengers.icon(ctx, m)?.let {
                    Spacer(Modifier.width(6.dp)); androidx.compose.foundation.Image(it, m.title, Modifier.size(18.dp).clip(CircleShape))
                }
            }
        },
        supportingContent = { Text(Numbers.technical(c.number), maxLines = 1) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.contactTap != app.phoneapps.calls.data.TAP_DETAILS) IconButton(onClick = { onOpen(c.number) }) { Icon(Icons.Outlined.Info, "Сведения") }
                else FilledTonalIconButton(onClick = { placeCall(ctx, c.number) }) { Icon(Icons.Filled.Call, "Позвонить") }
            }
        },
    )
}

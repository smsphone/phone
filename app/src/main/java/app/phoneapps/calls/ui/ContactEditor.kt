package app.phoneapps.calls.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.data.ContactDate
import app.phoneapps.calls.data.ContactDraft
import app.phoneapps.calls.data.ContactLabels
import app.phoneapps.calls.data.ContactsWriter
import app.phoneapps.calls.data.HiddenContacts
import app.phoneapps.calls.ui.home.MakeHiddenDialog
import app.phoneapps.calls.ui.home.MakeVisibleDialog
import app.phoneapps.calls.data.LabelKind
import app.phoneapps.calls.data.Labeled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// ---------------- Состояние формы ----------------

/** Строка списка (телефон, почта…) со своим ключом и состоянием анимации появления/исчезновения. */
private class RowState(val key: Long, value: String, type: Int, label: String?, val primary: Boolean, animateIn: Boolean) {
    var value by mutableStateOf(value)
    var type by mutableStateOf(type)
    var label by mutableStateOf(label)
    val visible = MutableTransitionState(!animateIn).apply { targetState = true }
    val alive get() = visible.targetState
    fun toLabeled() = Labeled(value, type, label, primary)
}

private class EditorForm(val base: ContactDraft) {
    private var seq = 0L
    fun row(l: Labeled, animateIn: Boolean = false) = RowState(++seq, l.value, l.type, l.label, l.primary, animateIn)

    var given by mutableStateOf(base.given)
    var family by mutableStateOf(base.family)
    var middle by mutableStateOf(base.middle)
    var prefix by mutableStateOf(base.prefix)
    var suffix by mutableStateOf(base.suffix)
    var nickname by mutableStateOf(base.nickname)
    var organization by mutableStateOf(base.organization)
    var jobTitle by mutableStateOf(base.jobTitle)
    var department by mutableStateOf(base.department)
    var note by mutableStateOf(base.note)
    var starred by mutableStateOf(base.starred)
    var photo by mutableStateOf(base.photo)
    var photoChanged by mutableStateOf(false)

    val phones = rows(base.phones)
    val emails = rows(base.emails)
    val addresses = rows(base.addresses)
    /** Дни рождения и события одним списком; первый непустой день рождения уходит в ContactDraft.birthday. */
    val events = rows(listOfNotNull(base.birthday?.let { Labeled(it, ContactLabels.BIRTHDAY) }) + base.events)
    val websites = rows(base.websites)
    val relations = rows(base.relations)

    private fun rows(list: List<Labeled>) = mutableStateListOf<RowState>().apply { addAll(list.map { row(it) }) }

    fun add(list: SnapshotStateList<RowState>, type: Int) { list += row(Labeled("", type), animateIn = true) }

    fun toDraft(): ContactDraft {
        val ev = events.filter { it.alive }.map { it.toLabeled() }
        val bday = ev.firstOrNull { it.type == ContactLabels.BIRTHDAY && it.value.isNotBlank() }
        return base.copy(
            given = given, family = family, middle = middle, prefix = prefix, suffix = suffix, nickname = nickname,
            organization = organization, jobTitle = jobTitle, department = department, note = note, starred = starred,
            phones = phones.live(), emails = emails.live(), addresses = addresses.live(),
            birthday = bday?.value, events = if (bday == null) ev else ev - bday,
            websites = websites.live(), relations = relations.live(),
            photo = photo, photoUri = null, photoChanged = photoChanged,
        )
    }

    private fun List<RowState>.live() = filter { it.alive }.map { it.toLabeled() }
}

private sealed interface LoadState {
    data object Loading : LoadState
    data object NotFound : LoadState
    data class Failed(val message: String) : LoadState
    data class Ready(val form: EditorForm, val pristine: ContactDraft) : LoadState
}

// ---------------- Экран ----------------

/**
 * Полноэкранный редактор контакта. contactId == null — новый контакт (initialPhone подставляется первым номером);
 * при правке initialPhone добавляется к номерам, если его там ещё нет.
 * Скрытый контакт (contactId < 0 или новый с hidden = true) читается и сохраняется в HiddenContacts, а не в книгу телефона.
 * onDone(true) — контакт сохранён или удалён, onDone(false) — закрыт без изменений.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactEditor(contactId: Long?, initialPhone: String?, hidden: Boolean = false, onDone: (saved: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val writer = remember { ContactsWriter(ctx) }
    var state by remember { mutableStateOf<LoadState>(LoadState.Loading) }
    val hiddenMode = hidden || (contactId != null && contactId < 0)

    LaunchedEffect(contactId) {
        val phone = initialPhone?.trim()?.takeIf { it.isNotEmpty() }
        state = if (contactId == null) {
            val d = ContactDraft(phones = listOf(Labeled(phone.orEmpty(), ContactLabels.defaultType(LabelKind.PHONE))), emails = listOf(Labeled("", ContactLabels.defaultType(LabelKind.EMAIL))))
            LoadState.Ready(EditorForm(d), d.normalized())
        } else {
            runCatching { if (app.phoneapps.calls.BuildConfig.DEMO) app.phoneapps.calls.demo.DemoMode.draft(contactId) else if (contactId < 0) withContext(Dispatchers.IO) { HiddenContacts.store.draft(contactId) } else writer.load(contactId) }.fold(
                onSuccess = { loaded ->
                    if (loaded == null) LoadState.NotFound else {
                        val digits = phone?.filter { it.isDigit() }
                        val has = digits == null || loaded.phones.any { it.value.filter { c -> c.isDigit() }.takeLast(10) == digits.takeLast(10) }
                        val start = if (has) loaded else loaded.copy(phones = loaded.phones + Labeled(phone!!, ContactLabels.defaultType(LabelKind.PHONE)))
                        LoadState.Ready(EditorForm(start), loaded.normalized())
                    }
                },
                onFailure = { LoadState.Failed(it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    when (val s = state) {
        is LoadState.Ready -> EditorScreen(contactId, s.form, s.pristine, writer, hiddenMode, onDone)
        else -> Scaffold(topBar = {
            TopAppBar(
                title = { Text(editorTitle(contactId, hiddenMode)) },
                navigationIcon = { IconButton(onClick = { onDone(false) }) { Icon(Icons.Filled.Close, "Закрыть") } },
            )
        }) { pad ->
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                when (s) {
                    LoadState.Loading -> CircularProgressIndicator()
                    LoadState.NotFound -> Message("Контакт не найден") { onDone(false) }
                    is LoadState.Failed -> Message("Не удалось открыть контакт\n${s.message}") { onDone(false) }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, onClose: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        FilledTonalButton(onClick = onClose) { Text("Закрыть") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(contactId: Long?, form: EditorForm, pristine: ContactDraft, writer: ContactsWriter, hiddenMode: Boolean, onDone: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // «Сделать скрытым» / «Сделать обычным» — после подтверждения.
    var askMove by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    var saving by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val savable by remember { derivedStateOf { form.toDraft().isSavable } }
    val dirty by remember { derivedStateOf { form.toDraft().normalized() != pristine } }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()

    fun close() { if (dirty) askDiscard = true else onDone(false) }
    fun save() {
        if (saving || !savable) return
        // Демо-сборка: ни книга телефона, ни скрытые контакты не меняются.
        if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); onDone(false); return }
        saving = true
        scope.launch {
            // Скрытый — в хранилище звонилки; обычный — в книгу телефона.
            runCatching { if (hiddenMode) withContext(Dispatchers.IO) { HiddenContacts.store.save(form.toDraft()) } else writer.save(form.toDraft()) }
                .onSuccess { onDone(true) }
                .onFailure { saving = false; snack.showSnackbar("Не удалось сохранить: " + (it.message ?: it.javaClass.simpleName)) }
        }
    }

    BackHandler(enabled = !saving) { close() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            runCatching { writer.preparePhoto(uri) }
                .onSuccess { form.photo = it; form.photoChanged = true }
                .onFailure { snack.showSnackbar("Не удалось открыть фото") }
        }
    }
    val pickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text(editorTitle(contactId, hiddenMode), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { close() }, enabled = !saving) { Icon(Icons.Filled.Close, "Закрыть") } },
                actions = {
                    if (saving) {
                        Box(Modifier.padding(horizontal = 20.dp)) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp) }
                    } else {
                        TextButton(onClick = { save() }, enabled = savable) { Text("Сохранить", fontWeight = FontWeight.SemiBold) }
                    }
                    if (contactId != null) Box {
                        IconButton(onClick = { menu = true }, enabled = !saving) { Icon(Icons.Filled.MoreVert, "Ещё") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (hiddenMode) "Сделать обычным" else "Сделать скрытым") },
                                leadingIcon = { Icon(if (hiddenMode) Icons.Outlined.LockOpen else Icons.Outlined.Lock, null) },
                                enabled = savable,
                                onClick = { menu = false; askMove = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Удалить контакт") },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                onClick = { menu = false; askDelete = true },
                            )
                        }
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PhotoHeader(form, pickPhoto)
            if (hiddenMode) HiddenNotice()
            if (form.base.readOnlySource && !hiddenMode) ReadOnlyNotice()
            NameSection(form)
            ListSection(Icons.Outlined.Phone, "Телефоны", form.phones, LabelKind.PHONE, "Телефон", "Добавить телефон",
                KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next)) { form.add(form.phones, ContactLabels.defaultType(LabelKind.PHONE)) }
            ListSection(Icons.Outlined.Email, "Эл. почта", form.emails, LabelKind.EMAIL, "Адрес эл. почты", "Добавить почту",
                KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)) { form.add(form.emails, ContactLabels.defaultType(LabelKind.EMAIL)) }
            SectionCard(Icons.Outlined.Business, "Организация") {
                Field(form.organization, { form.organization = it }, "Компания", words)
                Field(form.jobTitle, { form.jobTitle = it }, "Должность", sentences)
                Field(form.department, { form.department = it }, "Отдел", sentences)
            }
            ListSection(Icons.Outlined.LocationOn, "Адреса", form.addresses, LabelKind.POSTAL, "Адрес", "Добавить адрес",
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false) { form.add(form.addresses, ContactLabels.defaultType(LabelKind.POSTAL)) }
            EventsSection(form)
            ListSection(Icons.Outlined.Language, "Сайты", form.websites, LabelKind.WEBSITE, "Адрес сайта", "Добавить сайт",
                KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)) { form.add(form.websites, ContactLabels.defaultType(LabelKind.WEBSITE)) }
            ListSection(Icons.Outlined.People, "Связи", form.relations, LabelKind.RELATION, "Имя", "Добавить связь", words) {
                form.add(form.relations, ContactLabels.defaultType(LabelKind.RELATION))
            }
            SectionCard(Icons.Outlined.EditNote, "Заметка") {
                Field(form.note, { form.note = it }, "Заметка", KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false, minLines = 3)
            }
            FavoriteCard(form.starred) { form.starred = it }
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }

    if (askDiscard) AlertDialog(
        onDismissRequest = { askDiscard = false },
        title = { Text("Отменить изменения?") },
        text = { Text("Изменения в контакте не сохранены.") },
        confirmButton = { TextButton(onClick = { askDiscard = false; onDone(false) }) { Text("Не сохранять") } },
        dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Продолжить") } },
    )

    if (askDelete && contactId != null) AlertDialog(
        onDismissRequest = { askDelete = false },
        icon = { Icon(Icons.Outlined.Delete, null) },
        title = { Text("Удалить контакт?") },
        text = { Text(if (hiddenMode) "Скрытый контакт будет удалён из звонилки. Других копий у него нет." else "Контакт будет удалён с устройства и из аккаунтов, с которыми он синхронизируется.") },
        confirmButton = {
            TextButton(onClick = {
                askDelete = false
                saving = true
                scope.launch {
                    runCatching { if (hiddenMode) withContext(Dispatchers.IO) { HiddenContacts.store.delete(contactId) } else writer.delete(contactId) }
                        .onSuccess { onDone(true) }
                        .onFailure { saving = false; snack.showSnackbar("Не удалось удалить: " + (it.message ?: it.javaClass.simpleName)) }
                }
            }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Отмена") } },
    )

    // Перенос берёт текущую форму, со всеми правками.
    if (askMove && contactId != null) {
        val name = form.toDraft().displayName.ifEmpty { "Контакт" }
        val move = {
            askMove = false
            saving = true
            scope.launch {
                runCatching { if (hiddenMode) HiddenContacts.unhide(ctx, contactId, form.toDraft()) else HiddenContacts.hide(ctx, contactId, form.toDraft()) }
                    .onSuccess { onDone(true) }
                    .onFailure { saving = false; snack.showSnackbar("Не удалось перенести: " + (it.message ?: it.javaClass.simpleName)) }
            }
            Unit
        }
        if (hiddenMode) MakeVisibleDialog(name, onDismiss = { askMove = false }, onConfirm = move)
        else MakeHiddenDialog(name, onDismiss = { askMove = false }, onConfirm = move)
    }
}

private fun editorTitle(contactId: Long?, hidden: Boolean) = when {
    contactId == null && hidden -> "Новый скрытый контакт"
    contactId == null -> "Новый контакт"
    hidden -> "Скрытый контакт"
    else -> "Изменить контакт"
}

@Composable
private fun HiddenNotice() {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Text("Скрытый контакт хранится только в звонилке. В контактах телефона его нет, поэтому WhatsApp, Telegram и другие приложения его не видят.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

private val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)
private val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

// ---------------- Фото ----------------

@Composable
private fun PhotoHeader(form: EditorForm, pick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val bytes = form.photo
    val image by produceState<ImageBitmap?>(null, bytes) {
        value = bytes?.let { b -> withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
    }
    val letter = (form.given.ifBlank { form.family }.ifBlank { form.organization }).firstOrNull { it.isLetter() }?.uppercaseChar()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(
                Modifier.size(136.dp).clip(CircleShape).background(cs.primaryContainer)
                    .clickable { if (bytes == null) pick() else menu = true },
                contentAlignment = Alignment.Center,
            ) {
                val img = image
                when {
                    img != null -> Image(img, "Фото контакта", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    letter != null -> Text(letter.toString(), style = MaterialTheme.typography.displayMedium, color = cs.onPrimaryContainer)
                    else -> Icon(Icons.Outlined.Person, null, Modifier.size(64.dp), tint = cs.onPrimaryContainer)
                }
            }
            FilledTonalIconButton(
                onClick = { if (bytes == null) pick() else menu = true },
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp).size(44.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
            ) { Icon(if (bytes == null) Icons.Outlined.AddAPhoto else Icons.Outlined.PhotoCamera, "Фото", Modifier.size(22.dp)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Выбрать другое фото") }, leadingIcon = { Icon(Icons.Outlined.Image, null) }, onClick = { menu = false; pick() })
                DropdownMenuItem(text = { Text("Удалить фото") }, leadingIcon = { Icon(Icons.Outlined.HideImage, null) },
                    onClick = { menu = false; form.photo = null; form.photoChanged = true })
            }
        }
        TextButton(onClick = { if (bytes == null) pick() else menu = true }, modifier = Modifier.padding(top = 4.dp)) {
            Text(if (bytes == null) "Добавить фото" else "Изменить фото")
        }
    }
}

@Composable
private fun ReadOnlyNotice() {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(12.dp))
            Text("Контакт из аккаунта только для чтения. Изменения сохранятся в новую копию и будут объединены с ним.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

// ---------------- Секции ----------------

@Composable
private fun SectionCard(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(22.dp), tint = cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(14.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
            }
            content()
        }
    }
}

@Composable
private fun NameSection(form: EditorForm) {
    var more by remember { mutableStateOf(listOf(form.middle, form.prefix, form.suffix, form.nickname).any { it.isNotBlank() }) }
    SectionCard(Icons.Outlined.Person, "Имя") {
        Field(form.given, { form.given = it }, "Имя", words)
        Field(form.family, { form.family = it }, "Фамилия", words)
        AnimatedVisibility(visible = more, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(form.middle, { form.middle = it }, "Отчество", words)
                Field(form.prefix, { form.prefix = it }, "Префикс (напр. «д-р»)", words)
                Field(form.suffix, { form.suffix = it }, "Суффикс", words)
                Field(form.nickname, { form.nickname = it }, "Псевдоним", words)
            }
        }
        TextButton(onClick = { more = !more }) {
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (more) "Меньше полей" else "Ещё поля")
        }
    }
}

@Composable
private fun ListSection(
    icon: ImageVector, title: String, rows: SnapshotStateList<RowState>, kind: LabelKind, fieldLabel: String, addText: String,
    keyboard: KeyboardOptions, singleLine: Boolean = true, onAdd: () -> Unit,
) {
    SectionCard(icon, title) {
        for (row in rows) key(row.key) {
            AnimatedRow(rows, row) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Только что добавленная строка сразу получает фокус: иначе ввод уходит в поле, где курсор был раньше.
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        val fresh = remember { row.value.isBlank() && !row.visible.currentState }
                        Field(row.value, { row.value = it }, fieldLabel, keyboard, Modifier.weight(1f).focusRequester(focus), singleLine = singleLine, maxLines = if (singleLine) 1 else 4)
                        LaunchedEffect(Unit) { if (fresh) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } } }
                        RemoveButton { row.visible.targetState = false }
                    }
                    TypeChip(kind, row.type, row.label) { t, l -> row.type = t; row.label = l }
                }
            }
        }
        AddButton(addText, onAdd)
    }
}

@Composable
private fun EventsSection(form: EditorForm) {
    SectionCard(Icons.Outlined.Cake, "Дни рождения и события") {
        for (row in form.events) key(row.key) {
            AnimatedRow(form.events, row) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DateField(row.value, Modifier.weight(1f), autoOpen = row.value.isBlank() && !row.visible.currentState) { row.value = it }
                        RemoveButton { row.visible.targetState = false }
                    }
                    TypeChip(LabelKind.EVENT, row.type, row.label) { t, l -> row.type = t; row.label = l }
                }
            }
        }
        AddButton("Добавить дату") {
            val hasBirthday = form.events.any { it.alive && it.type == ContactLabels.BIRTHDAY }
            form.add(form.events, if (hasBirthday) ContactLabels.defaultType(LabelKind.EVENT) else ContactLabels.BIRTHDAY)
        }
    }
}

@Composable
private fun AnimatedRow(rows: SnapshotStateList<RowState>, row: RowState, content: @Composable () -> Unit) {
    AnimatedVisibility(visibleState = row.visible, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { content() }
    // Строка убрана и анимация закончилась — удаляем её из списка.
    if (!row.visible.targetState && row.visible.isIdle) LaunchedEffect(row.key) { rows.remove(row) }
}

@Composable
private fun RemoveButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Outlined.RemoveCircleOutline, "Удалить", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun AddButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, shape = RoundedCornerShape(16.dp)) {
        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}

@Composable
private fun FavoriteCard(starred: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth(), onClick = { onChange(!starred) }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (starred) cs.primary else cs.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder, null, Modifier.size(22.dp), tint = if (starred) cs.onPrimary else cs.onSecondaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Избранное", style = MaterialTheme.typography.titleMedium)
                Text("Показывать контакт в начале списка", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Switch(checked = starred, onCheckedChange = onChange)
        }
    }
}

// ---------------- Поля ----------------

@Composable
private fun Field(
    value: String, onChange: (String) -> Unit, label: String, keyboard: KeyboardOptions,
    modifier: Modifier = Modifier.fillMaxWidth(), singleLine: Boolean = true, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else 8,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, label = { Text(label) },
        singleLine = singleLine, minLines = minLines, maxLines = maxLines, keyboardOptions = keyboard, shape = RoundedCornerShape(16.dp),
    )
}

/** Выбор типа строки: выпадающее меню с русскими типами и «Своя метка…». */
@Composable
private fun TypeChip(kind: LabelKind, type: Int, label: String?, onChange: (Int, String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(ContactLabels.label(kind, type, label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(AssistChipDefaults.IconSize)) },
            shape = RoundedCornerShape(12.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((t, name) in ContactLabels.options(kind)) DropdownMenuItem(
                text = { Text(name) },
                leadingIcon = { if (t == type) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                onClick = { open = false; onChange(t, null) },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(ContactLabels.CUSTOM_TITLE) },
                leadingIcon = { if (type == ContactLabels.CUSTOM) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                onClick = { open = false; custom = true },
            )
        }
    }
    if (custom) CustomLabelDialog(if (type == ContactLabels.CUSTOM) label.orEmpty() else "", onDismiss = { custom = false }) {
        custom = false
        onChange(ContactLabels.CUSTOM, it)
    }
}

@Composable
private fun CustomLabelDialog(initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Своя метка") },
        text = { Field(text, { text = it }, "Название", KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)) },
        confirmButton = { TextButton(onClick = { onOk(text.trim()) }, enabled = text.isNotBlank()) { Text("ОК") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Поле даты: по нажатию открывает DatePickerDialog; хранит yyyy-MM-dd или --MM-dd. */
@Composable
private fun DateField(value: String, modifier: Modifier, autoOpen: Boolean, onPick: (String) -> Unit) {
    var show by remember { mutableStateOf(autoOpen) }
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is PressInteraction.Release) show = true }
    }
    OutlinedTextField(
        value = ContactDate.display(value), onValueChange = {}, readOnly = true, modifier = modifier,
        label = { Text("Дата") }, placeholder = { Text("Выберите дату") }, singleLine = true,
        trailingIcon = { Icon(Icons.Outlined.CalendarMonth, null) },
        interactionSource = interaction, shape = RoundedCornerShape(16.dp),
    )
    if (show) EventDateDialog(value, onDismiss = { show = false }) { show = false; onPick(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventDateDialog(initial: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val parsed = ContactDate.parse(initial)
    var noYear by remember { mutableStateOf(parsed != null && parsed.year == null) }
    val startMillis = parsed?.let { LocalDate.of(it.year ?: 2000, it.month, it.day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    val picker = rememberDatePickerState(initialSelectedDateMillis = startMillis, initialDisplayedMonthMillis = startMillis)
    fun picked(): ContactDate? = picker.selectedDateMillis?.let {
        val d = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
        ContactDate(if (noYear) null else d.year, d.monthValue, d.dayOfMonth)
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { picked()?.let { onPick(it.toStorage()) } }, enabled = picker.selectedDateMillis != null) { Text("ОК") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    ) {
        DatePicker(
            state = picker,
            title = {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Дата", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    FilterChip(
                        selected = noYear, onClick = { noYear = !noYear }, label = { Text("Без года") },
                        leadingIcon = if (noYear) ({ Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }) else null,
                    )
                }
            },
            headline = {
                Text(picked()?.toDisplay() ?: "Выберите дату", style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            showModeToggle = false,
        )
    }
}

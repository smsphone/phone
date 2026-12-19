package app.phoneapps.calls.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.Graph
import app.phoneapps.calls.data.AvatarStore
import app.phoneapps.calls.data.ContactsWriter
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.MessengerIds
import app.phoneapps.calls.smart.Numbers
import app.phoneapps.calls.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * «Поделиться» картинкой → «Фото контакта»: выбрать контакт, посмотреть круглый кадр и сохранить фото
 * как аватарку звонилки для всех номеров контакта; по галочке — ещё и в контакт телефона.
 * Картинка копируется в приложение и никуда не отправляется.
 */
class AvatarImportActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uri = sharedUri(intent)
        if (uri == null) { Toast.makeText(this, "Нет картинки", Toast.LENGTH_SHORT).show(); finish(); return }
        setContent {
            val s by Graph.settingsState.collectAsStateWithLifecycle()
            AppTheme(s) { ImportScreen(uri) { finish() } }
        }
    }

    private fun sharedUri(i: Intent?): Uri? {
        if (i?.action != Intent.ACTION_SEND) return null
        val extra = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
        val uri = extra ?: i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: return null
        return uri.takeIf { sharedSourceAllowed(it.scheme, it.authority, packageName) }
    }
}

/**
 * Картинку берём только из чужого content://. file:// не принимаем (чужое приложение могло бы так указать
 * на наши же файлы), свои провайдеры (app.phoneapps.calls.*) — тоже.
 */
internal fun sharedSourceAllowed(scheme: String?, authority: String?, ownPkg: String): Boolean {
    if (!scheme.equals("content", ignoreCase = true) || authority.isNullOrEmpty()) return false
    // «10@authority» — тот же провайдер в другом профиле: префикс пользователя отбрасываем.
    val a = authority.lowercase().substringAfterLast('@')
    return a.split(';').none { it == ownPkg || it.startsWith("$ownPkg.") }
}

/** hidden — скрытый контакт звонилки (id отрицательный). */
private data class PickContact(val id: Long, val name: String, val numbers: List<String>, val photo: String?, val hidden: Boolean = false)

/** Контакты телефона и скрытые контакты звонилки, по имени. */
private fun loadPickContacts(ctx: Context): List<PickContact> {
    val hidden = app.phoneapps.calls.data.HiddenContacts.store.list().filter { it.keys.isNotEmpty() }
        .map { PickContact(it.id, it.name, it.draft.phones.map { p -> p.value }, app.phoneapps.calls.data.HiddenContacts.photoUri(it), hidden = true) }
    val system = loadSystemContacts(ctx)
    if (hidden.isEmpty()) return system
    val collator = java.text.Collator.getInstance(java.util.Locale("ru"))
    return (system + hidden).sortedWith { a, b -> collator.compare(a.name, b.name) }
}

private fun loadSystemContacts(ctx: Context): List<PickContact> = runCatching {
    ctx.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI), null, null,
        "${Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC")?.use { c ->
        val byId = LinkedHashMap<Long, PickContact>()
        while (c.moveToNext()) {
            val id = c.getLong(0)
            val num = c.getString(2).orEmpty()
            val old = byId[id]
            byId[id] = if (old == null) PickContact(id, c.getString(1).orEmpty(), listOf(num), c.getString(3))
                else if (old.numbers.none { Numbers.key(it) == Numbers.key(num) }) old.copy(numbers = old.numbers + num) else old
        }
        byId.values.toList()
    }
}.getOrNull().orEmpty()

/** Картинка по ссылке: обычный Bitmap, квадрат по центру до 720 px (для предпросмотра и сохранения). */
private fun decodeSquare(ctx: Context, uri: Uri): Bitmap? = runCatching {
    val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width; val h = info.size.height
        val scale = ContactsWriter.MAX_PHOTO.toFloat() / min(w, h).coerceAtLeast(1)
        if (scale < 1f) dec.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
    }
    AvatarStore.square(bmp, ContactsWriter.MAX_PHOTO)
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportScreen(uri: Uri, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var canRead by remember { mutableStateOf(has(Manifest.permission.READ_CONTACTS)) }
    val readPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canRead = it }
    LaunchedEffect(Unit) { if (!canRead) readPerm.launch(Manifest.permission.READ_CONTACTS) }

    // first — картинка, second — попытка прочитать уже была.
    val decoded by produceState<Pair<Bitmap?, Boolean>>(null to false, uri) { value = withContext(Dispatchers.IO) { decodeSquare(ctx, uri) } to true }
    val picture = decoded.first
    val pictureFailed = decoded.second && picture == null
    val contacts by produceState(emptyList<PickContact>(), canRead) { if (canRead) value = withContext(Dispatchers.IO) { loadPickContacts(ctx) } }
    var q by rememberSaveable { mutableStateOf("") }
    var chosenId by rememberSaveable { mutableStateOf<Long?>(null) }
    val chosen = contacts.firstOrNull { it.id == chosenId }
    // Галочка «и в контакт телефона» по умолчанию — как в Настройках.
    var toContacts by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { if (toContacts == null) toContacts = Graph.settings.current().photosToContacts }
    var busy by remember { mutableStateOf(false) }

    fun save(c: PickContact, bmp: Bitmap, writeContact: Boolean) {
        busy = true
        scope.launch {
            val keys = c.numbers.mapNotNull { MessengerIds.avatarKey(it) }.distinct()
            if (keys.isEmpty() && !writeContact) {
                busy = false
                Toast.makeText(ctx, "У контакта нет полного номера телефона", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    keys.forEach { AvatarStore.save(it, bmp, manual = true) }
                    var sysOk = false
                    if (writeContact && c.hidden) {
                        // Скрытый контакт: фото пишется в его карточку в звонилке, в книгу телефона — нет.
                        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                        val store = app.phoneapps.calls.data.HiddenContacts.store
                        sysOk = store.draft(c.id)?.let { d -> runCatching { store.save(d.copy(photo = bytes, photoChanged = true)) }.isSuccess } == true
                    } else if (writeContact) {
                        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                        val id = runCatching { ContactsWriter(ctx).setPhoto(c.id, bytes) }.getOrNull()
                        if (id != null) { sysOk = true; keys.forEach { AvatarStore.setSysPhotoId(it, id) } }
                    }
                    sysOk
                }
            }
            busy = false
            val msg = when {
                result.isFailure -> "Не удалось сохранить фото"
                writeContact && result.getOrNull() != true -> "Фото сохранено в приложении, в контакт телефона записать не удалось"
                writeContact -> "Фото сохранено и записано в контакт"
                else -> "Фото сохранено"
            }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            if (result.isSuccess) onDone()
        }
    }
    val writePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val c = chosen; val b = picture
        if (c != null && b != null) save(c, b, ok)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Фото контакта") }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.Outlined.Close, "Закрыть") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when {
                pictureFailed -> Hint("Не удалось открыть картинку.")
                !canRead -> Column(Modifier.padding(16.dp)) {
                    Text("Нужен доступ к контактам, чтобы выбрать, чьё это фото.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { readPerm.launch(Manifest.permission.READ_CONTACTS) }) { Text("Разрешить") }
                }
                chosen == null -> {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundPicture(picture, 56)
                        Spacer(Modifier.width(12.dp))
                        Text("Чьё это фото? Выберите контакт.", style = MaterialTheme.typography.bodyLarge)
                    }
                    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), placeholder = { Text("Поиск по имени или номеру") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, shape = RoundedCornerShape(50))
                    val t = q.trim().lowercase()
                    val digits = t.filter(Char::isDigit)
                    val list = remember(contacts, t) {
                        if (t.isEmpty()) contacts else contacts.filter { c -> c.name.lowercase().contains(t) || (digits.isNotEmpty() && c.numbers.any { Numbers.key(it).contains(digits) }) }
                    }
                    if (list.isEmpty()) Hint(if (contacts.isEmpty()) "Нет контактов" else "Ничего не найдено")
                    else LazyColumn(Modifier.fillMaxSize()) {
                        items(list, key = { it.id }) { c ->
                            val info = remember(c.id) { CallerInfo(c.numbers.first(), c.name, c.id, null, c.photo, null, null, false, hidden = c.hidden) }
                            ListItem(modifier = Modifier.clickable { chosenId = c.id },
                                leadingContent = { Avatar(info, 40.dp) },
                                headlineContent = { Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(c.numbers.joinToString(", ") { Numbers.technical(it) }, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
                else -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    RoundPicture(picture, 180)
                    Spacer(Modifier.height(16.dp))
                    Text(chosen.name, style = MaterialTheme.typography.titleLarge)
                    Text(chosen.numbers.joinToString(", ") { Numbers.technical(it) }, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { toContacts = toContacts != true }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(toContacts == true, { toContacts = it })
                        Column {
                            Text(if (chosen.hidden) "Записать и в скрытый контакт" else "Записать и в контакт телефона", style = MaterialTheme.typography.bodyLarge)
                            Text(if (chosen.hidden) "Фото станет фото контакта в звонилке; другие приложения его не увидят. Прежнее фото заменится."
                                else "Тогда фото увидят и другие приложения, в том числе SMS. Прежнее фото контакта заменится.",
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        TextButton(onClick = { chosenId = null }, enabled = !busy) { Text("Другой контакт") }
                        Button(enabled = !busy && picture != null, onClick = {
                            val b = picture ?: return@Button
                            val write = toContacts == true
                            if (write && !chosen.hidden && !has(Manifest.permission.WRITE_CONTACTS)) writePerm.launch(Manifest.permission.WRITE_CONTACTS)
                            else save(chosen, b, write)
                        }) { Text("Сохранить") }
                    }
                }
            }
        }
    }
}

/** Круглый кадр — так фото будет выглядеть в звонилке. */
@Composable
private fun RoundPicture(bmp: Bitmap?, sizeDp: Int) {
    val img = remember(bmp) { bmp?.asImageBitmap() }
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else CircularProgressIndicator(Modifier.size((sizeDp / 3).dp))
    }
}

@Composable
private fun Hint(t: String) = Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

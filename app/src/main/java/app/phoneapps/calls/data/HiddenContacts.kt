package app.phoneapps.calls.data

import android.content.Context
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Скрытый контакт: живёт только в звонилке, в системную книгу (ContactsContract) не попадает,
 * поэтому WhatsApp, Telegram и другие приложения его не видят. id всегда отрицательный.
 * draft — те же поля, что у редактора; фото лежит отдельным файлом (draft.photo здесь пустое).
 */
data class HiddenContact(val id: Long, val draft: ContactDraft, val updated: Long, val hasPhoto: Boolean) {
    /** Имя для списков: части имени, псевдоним, организация, иначе первый номер. */
    val name: String get() = draft.displayName.ifEmpty { firstNumber }
    /** Ключи номеров (Numbers.key): по ним контакт опознаётся. */
    val keys: List<String> get() = draft.phones.map { Numbers.key(it.value) }.filter { it.isNotEmpty() }.distinct()
    /** Основной номер, иначе первый. */
    val firstNumber: String get() = draft.phones.firstOrNull { it.primary }?.value ?: draft.phones.firstOrNull()?.value.orEmpty()
}

/**
 * Хранилище скрытых контактов во внутренней памяти приложения: dir/contacts.json и dir/<n>.jpg (фото).
 * Без Android API (только File и org.json), поэтому проверяется юнит-тестами. Резервная копия Android
 * для приложения выключена, файлы никуда не уходят. Потокобезопасно; первое обращение читает файл,
 * поэтому звать не из главного потока.
 */
class HiddenContactStore(private val dir: File) {
    private val lock = Any()
    @Volatile private var loaded = false
    private val byId = LinkedHashMap<Long, HiddenContact>()
    private val byKey = HashMap<String, Long>()
    /** Следующий id (отрицательный); id удалённых не переиспользуются. */
    private var next = -1L
    private val _all = MutableStateFlow<List<HiddenContact>>(emptyList())

    /** Все скрытые контакты по алфавиту; меняется при каждом сохранении и удалении. */
    val all: StateFlow<List<HiddenContact>> get() { ensureLoaded(); return _all }

    private val file get() = File(dir, "contacts.json")
    fun photoFile(id: Long): File = File(dir, "${-id}.jpg")

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            dir.mkdirs()
            runCatching {
                if (file.exists()) {
                    val o = JSONObject(file.readText())
                    next = o.optLong("next", -1L).coerceAtMost(-1L)
                    val arr = o.optJSONArray("contacts") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val c = fromJson(arr.getJSONObject(i)) ?: continue
                        byId[c.id] = c.copy(hasPhoto = photoFile(c.id).exists())
                        if (c.id <= next) next = c.id - 1
                    }
                }
            }
            reindex()
            loaded = true
        }
    }

    fun list(): List<HiddenContact> { ensureLoaded(); return _all.value }
    fun get(id: Long): HiddenContact? { ensureLoaded(); return synchronized(lock) { byId[id] } }

    /** Скрытый контакт по номеру (тот же ключ, что у обычных: Numbers.key). */
    fun find(raw: String?): HiddenContact? {
        if (Numbers.isWithheld(raw)) return null
        ensureLoaded()
        return synchronized(lock) { byKey[Numbers.key(raw)]?.let { byId[it] } }
    }

    /** Черновик для редактора, с фото из файла. null — контакта нет. */
    fun draft(id: Long): ContactDraft? {
        val c = get(id) ?: return null
        val photo = if (c.hasPhoto) runCatching { photoFile(id).readBytes() }.getOrNull() else null
        return c.draft.copy(id = id, photo = photo)
    }

    /**
     * Сохраняет черновик, возвращает id. draft.id отрицательный и такой контакт есть — правка, иначе новый.
     * Фото: у нового берётся draft.photo; у старого меняется, только если photoChanged (photo == null — удалить).
     */
    fun save(draft: ContactDraft): Long {
        val d = draft.normalized()
        require(d.isSavable) { "Пустой контакт" }
        ensureLoaded()
        synchronized(lock) {
            val existing = d.id?.takeIf { it < 0 }?.let { byId[it] }
            val id = existing?.id ?: next--
            val photo = photoFile(id)
            if (existing == null || d.photoChanged) {
                val bytes = d.photo
                if (bytes != null && bytes.isNotEmpty()) writeAtomic(photo, bytes) else photo.delete()
            }
            val clean = d.copy(id = id, rawId = null, photo = null, photoUri = null, photoChanged = false, readOnlySource = false)
            byId[id] = HiddenContact(id, clean, System.currentTimeMillis(), photo.exists())
            persist()
            return id
        }
    }

    /** Удаляет контакт вместе с фото. */
    fun delete(id: Long): Boolean {
        ensureLoaded()
        synchronized(lock) {
            byId.remove(id) ?: return false
            photoFile(id).delete()
            persist()
            return true
        }
    }

    // Под lock.
    private fun persist() {
        val arr = JSONArray()
        for (c in byId.values) arr.put(toJson(c))
        writeAtomic(file, JSONObject().put("v", 1).put("next", next).put("contacts", arr).toString().toByteArray(Charsets.UTF_8))
        reindex()
    }

    // Под lock: индекс номеров и поток для экранов. Номер у двух контактов — побеждает первый по алфавиту.
    private fun reindex() {
        byKey.clear()
        val sorted = byId.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        for (c in sorted) for (k in c.keys) byKey.putIfAbsent(k, c.id)
        _all.value = sorted
    }

    private fun writeAtomic(f: File, bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { tmp.delete(); error("Не удалось записать " + f.name) } }
    }

    private fun toJson(c: HiddenContact): JSONObject {
        val d = c.draft
        fun list(l: List<Labeled>) = JSONArray().apply {
            for (x in l) put(JSONObject().put("v", x.value).put("t", x.type).put("p", x.primary).apply { x.label?.let { put("l", it) } })
        }
        return JSONObject().put("id", c.id).put("u", c.updated)
            .put("given", d.given).put("family", d.family).put("middle", d.middle).put("prefix", d.prefix).put("suffix", d.suffix)
            .put("nickname", d.nickname).put("org", d.organization).put("title", d.jobTitle).put("dept", d.department)
            .put("note", d.note).put("starred", d.starred).apply { d.birthday?.let { put("bday", it) } }
            .put("phones", list(d.phones)).put("emails", list(d.emails)).put("addresses", list(d.addresses))
            .put("events", list(d.events)).put("websites", list(d.websites)).put("relations", list(d.relations))
    }

    private fun fromJson(o: JSONObject): HiddenContact? {
        val id = o.optLong("id", 0L).takeIf { it < 0 } ?: return null
        fun s(k: String) = o.optString(k, "")
        fun list(k: String): List<Labeled> {
            val a = o.optJSONArray(k) ?: return emptyList()
            return List(a.length()) { i ->
                val x = a.getJSONObject(i)
                Labeled(x.optString("v", ""), x.optInt("t", 0), if (x.has("l")) x.optString("l") else null, x.optBoolean("p", false))
            }
        }
        val d = ContactDraft(
            id = id, given = s("given"), family = s("family"), middle = s("middle"), prefix = s("prefix"), suffix = s("suffix"),
            nickname = s("nickname"), organization = s("org"), jobTitle = s("title"), department = s("dept"), note = s("note"),
            starred = o.optBoolean("starred", false), birthday = if (o.has("bday")) o.optString("bday") else null,
            phones = list("phones"), emails = list("emails"), addresses = list("addresses"), events = list("events"),
            websites = list("websites"), relations = list("relations"),
        )
        return HiddenContact(id, d, o.optLong("u", 0L), false)
    }
}

/** Хранилище приложения: filesDir/hidden_contacts. init — в CallsApp.onCreate. */
object HiddenContacts {
    @Volatile private var instance: HiddenContactStore? = null
    val store: HiddenContactStore get() = instance ?: error("HiddenContacts.init не вызван")
    /** null до init: опознавание тогда просто не видит скрытых. */
    val storeOrNull: HiddenContactStore? get() = instance

    fun init(ctx: Context) {
        if (instance != null) return
        instance = HiddenContactStore(File(ctx.applicationContext.filesDir, "hidden_contacts"))
    }

    /** Ссылка на фото для CallerInfo.photoUri: file:// и метка времени, чтобы кеш картинок заметил новое фото. */
    fun photoUri(c: HiddenContact): String? = if (!c.hasPhoto) null else "file://" + store.photoFile(c.id).absolutePath + "?v=" + c.updated

    /**
     * «Сделать скрытым»: сначала копия в хранилище, потом удаление из системной книги.
     * draft — открытый в редакторе черновик (с правками); null — прочитать из книги. Возвращает id скрытого.
     */
    suspend fun hide(ctx: Context, contactId: Long, draft: ContactDraft? = null): Long {
        val writer = ContactsWriter(ctx)
        val d = draft ?: writer.load(contactId) ?: error("Контакт не найден")
        val photo = if (d.photoUri != null) writer.preparePhoto(d.photoUri) else d.photo
        val id = withContext(Dispatchers.IO) {
            store.save(d.copy(id = null, rawId = null, photo = photo, photoUri = null, photoChanged = true, readOnlySource = false))
        }
        // Из книги удалить не вышло — убираем копию, чтобы не было двух контактов.
        val deleted = runCatching { writer.delete(contactId) }.getOrDefault(false)
        if (!deleted) {
            withContext(Dispatchers.IO) { store.delete(id) }
            error("Не удалось удалить контакт из книги телефона")
        }
        return id
    }

    /** «Сделать обычным»: запись в системную книгу через ContactsWriter, потом удаление из хранилища. Возвращает id нового контакта. */
    suspend fun unhide(ctx: Context, hiddenId: Long, draft: ContactDraft? = null): Long {
        val d = draft ?: withContext(Dispatchers.IO) { store.draft(hiddenId) } ?: error("Контакт не найден")
        val newId = ContactsWriter(ctx).save(d.copy(id = null, rawId = null, photoChanged = d.photo != null || d.photoUri != null, readOnlySource = false))
        withContext(Dispatchers.IO) { store.delete(hiddenId) }
        return newId
    }
}

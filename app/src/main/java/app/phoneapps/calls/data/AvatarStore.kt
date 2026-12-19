package app.phoneapps.calls.data

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.min

/**
 * Аватарки контактов, собранные из уведомлений мессенджеров или добавленные вручную («Поделиться» → «Фото контакта»).
 * Хранится только на телефоне: filesDir/avatars/<цифры номера>.png (до 256 px) и index.json — хэш, время, откуда фото.
 * Ни текста сообщений, ни имён здесь нет: только «номер → картинка».
 */
object AvatarStore {
    const val SIZE = 256

    /** manual — выбрано пользователем: автоматический сбор его не заменяет. sysPhotoId — строка фото, которую мы записали в контакт телефона. */
    data class Entry(val hash: String, val updated: Long, val manual: Boolean, val sysPhotoId: Long? = null)

    private lateinit var dir: File
    private val lock = Any()
    private val entries = HashMap<String, Entry>()
    @Volatile private var loaded = false
    private val _version = MutableStateFlow(0)
    /** Меняется при каждом изменении: экраны перечитывают аватарки. */
    val version: StateFlow<Int> get() = _version

    fun init(ctx: Context) {
        if (::dir.isInitialized) return
        dir = File(ctx.applicationContext.filesDir, "avatars").apply { mkdirs() }
        Thread { ensureLoaded() }.start()
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val f = File(dir, "index.json")
                if (f.exists()) {
                    val o = JSONObject(f.readText())
                    for (k in o.keys()) {
                        val e = o.getJSONObject(k)
                        if (validKey(k) && File(dir, "$k.png").exists())
                            entries[k] = Entry(e.getString("h"), e.optLong("t"), e.optBoolean("m"), e.optLong("p", 0L).takeIf { it != 0L })
                    }
                }
            }
            loaded = true
        }
        _version.update { it + 1 }
    }

    private fun validKey(k: String) = k.length in 7..15 && k.all(Char::isDigit)

    /** Без обращения к диску (для экрана): пока индекс не прочитан — null. */
    fun entry(key: String): Entry? = if (!loaded) null else synchronized(lock) { entries[key] }
    fun file(key: String): File = File(dir, "$key.png")
    fun count(): Int = if (!loaded) 0 else synchronized(lock) { entries.size }
    fun isEmpty(): Boolean = count() == 0

    /**
     * Сохраняет картинку для номера (квадрат по центру, до 256 px, PNG). Возвращает true, если файл изменился.
     * Та же картинка (по хэшу) не перезаписывается; выбранную вручную автоматический сбор не трогает.
     */
    fun save(key: String, src: Bitmap, manual: Boolean): Boolean {
        require(validKey(key)) { "ключ — только цифры номера" }
        ensureLoaded()
        val png = squarePng(src)
        val hash = MessageDigest.getInstance("SHA-1").digest(png).joinToString("") { "%02x".format(it) }
        synchronized(lock) {
            val old = entries[key]
            if (!manual && old?.manual == true) return false
            if (old != null && old.hash == hash && old.manual == manual) return false
            val tmp = File(dir, "$key.tmp")
            tmp.writeBytes(png)
            if (!tmp.renameTo(file(key))) { tmp.delete(); return false }
            entries[key] = Entry(hash, System.currentTimeMillis(), manual, old?.sysPhotoId)
            writeIndex()
        }
        _version.update { it + 1 }
        return true
    }

    /** Запомнить, какую строку фото мы записали в контакт телефона (чтобы потом не трогать чужое фото). */
    fun setSysPhotoId(key: String, id: Long?) {
        ensureLoaded()
        synchronized(lock) {
            val e = entries[key] ?: return
            entries[key] = e.copy(sysPhotoId = id)
            writeIndex()
        }
    }

    /** Удалить все собранные и добавленные фото (фото, уже записанные в контакты телефона, остаются там). */
    fun clear() {
        ensureLoaded()
        synchronized(lock) {
            entries.clear()
            dir.listFiles()?.forEach { it.delete() }
        }
        _version.update { it + 1 }
    }

    private fun writeIndex() {
        val o = JSONObject()
        for ((k, e) in entries) o.put(k, JSONObject().put("h", e.hash).put("t", e.updated).put("m", e.manual).apply { e.sysPhotoId?.let { put("p", it) } })
        val tmp = File(dir, "index.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(File(dir, "index.json"))
    }

    /** Квадрат по центру, не больше 256 px (маленькую не увеличиваем). */
    fun square(src: Bitmap, max: Int = SIZE): Bitmap {
        val side = min(src.width, src.height)
        val sq = if (src.width != src.height) Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side) else src
        val target = min(side, max)
        return if (target != side) Bitmap.createScaledBitmap(sq, target, target, true) else sq
    }

    private fun squarePng(src: Bitmap): ByteArray = ByteArrayOutputStream().also { square(src).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

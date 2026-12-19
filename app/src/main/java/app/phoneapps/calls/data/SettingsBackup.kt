package app.phoneapps.calls.data

import android.content.Context
import android.net.Uri
import app.phoneapps.calls.Graph
import app.phoneapps.calls.ui.Look
import app.phoneapps.calls.ui.Looks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/**
 * «Резервная копия настроек»: файл .json, который пользователь сам выбирает в системном окне.
 * Без сети и без новых разрешений. Формат и разбор — CallsBackupFormat.
 */
object SettingsBackup {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private val lock = Mutex()
    private val _imported = MutableStateFlow(0)
    /** Растёт после каждого импорта: экраны перечитывают списки. */
    val imported: StateFlow<Int> get() = _imported

    fun fileName(): String = CallsBackupFormat.fileName(LocalDate.now())

    class Saved(val settings: Int, val silent: Int, val order: Int, val looks: Int)

    suspend fun export(ctx: Context, out: Uri): Saved = withContext(Dispatchers.IO) {
        val s = Graph.settings.current()
        val silent = Graph.store.hidden()
        val order = ContactOrder(ctx).ids()
        val looks = Looks.all.value
        val text = CallsBackupFormat.encode(s, silent, order, looks, OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString())
        val os = ctx.contentResolver.openOutputStream(out) ?: error("нет доступа к файлу")
        os.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        Saved(CallsBackupFormat.settingsFields.size, silent.size, order.size, looks.values.count { it.color != null || it.icon != null || it.emoji != null })
    }

    /** Прочитать и проверить файл; ничего не меняет. Ошибка — BackupException с текстом для пользователя. */
    suspend fun read(ctx: Context, uri: Uri): CallsBackup = withContext(Dispatchers.IO) {
        val bytes = try {
            ctx.contentResolver.openInputStream(uri)?.use { readLimited(it) }
        } catch (e: BackupException) { throw e } catch (e: Exception) { null }
        CallsBackupFormat.decode((bytes ?: throw BackupException("Не получилось прочитать файл")).toString(Charsets.UTF_8))
    }

    /** Применить файл. Если запись сорвётся посередине — вернуть всё как было до импорта. */
    suspend fun apply(ctx: Context, b: CallsBackup) = withContext(Dispatchers.IO) {
        lock.withLock {
            val order = ContactOrder(ctx)
            val before = Snapshot(Graph.settings.current(), Graph.store.hidden(), order.ids(), Looks.all.value)
            val unused = try {
                b.settings?.let { p -> Graph.settings.update { p.applyTo(it) } }
                b.silentNumbers?.let { Graph.store.replaceHidden(it) }
                b.contactOrder?.let { order.save(it) }
                b.looks?.let { Looks.replaceAll(CallsBackupFormat.mergeLooks(Looks.all.value, it)) } ?: emptyList()
            } catch (t: Throwable) {
                runCatching { restore(before, order) }
                throw t
            }
            // Фото, заменённые значком или эмодзи из файла, удаляются только после удачного импорта.
            unused.forEach { runCatching { File(it).delete() } }
            Graph.identify.clearCache()
            _imported.update { it + 1 }
        }
    }

    private class Snapshot(val settings: AppSettings, val silent: List<HiddenNumber>, val order: List<Long>, val looks: Map<String, Look>)

    private suspend fun restore(s: Snapshot, order: ContactOrder) {
        Graph.settings.update { s.settings }
        Graph.store.replaceHidden(s.silent)
        order.save(s.order)
        Looks.replaceAll(s.looks)
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw BackupException("Файл слишком большой для файла настроек")
        }
        return out.toByteArray()
    }
}

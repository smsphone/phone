package app.phoneapps.calls.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.PhoneLookup
import android.util.Log
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Разовый импорт фото, положенных в личную папку приложения (Android/data/…/files/avatars_import,
 * имя файла — цифры номера). Фото уходит в хранилище приложения и в контакт телефона, если у контакта
 * своего фото нет. После обработки файл удаляется: в папке ничего не остаётся. В APK фото не попадают.
 * Работает только при включённой настройке «Записывать фото в контакт телефона»; выключена — файлы ждут в папке.
 * Только Android 11+: до него в эту папку могут писать и другие приложения (с доступом к памяти), и фото подложил бы кто угодно.
 */
object AvatarImport {
    suspend fun run(ctx: Context): Int = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30) return@withContext 0
        if (!app.phoneapps.calls.Graph.settings.current().photosToContacts) return@withContext 0
        val dir = ctx.getExternalFilesDir("avatars_import") ?: return@withContext 0
        val files = dir.listFiles { f -> f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }.orEmpty()
        if (files.isEmpty()) return@withContext 0
        val writer = ContactsWriter(ctx)
        var done = 0
        for (f in files) {
            runCatching {
                val key = Numbers.key("+" + f.nameWithoutExtension.filter(Char::isDigit))
                val bytes = f.readBytes()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching
                AvatarStore.save(key, bmp, manual = false)
                // Настройку могли выключить во время импорта: в контакты телефона пишем, только пока она включена.
                if (app.phoneapps.calls.Graph.settings.current().photosToContacts) contactId(ctx, f.nameWithoutExtension.filter(Char::isDigit))?.let { id ->
                    val owned = AvatarStore.entry(key)?.sysPhotoId
                    writer.setPhoto(id, bytes, keepForeign = true, ownedPhotoId = owned)?.let { AvatarStore.setSysPhotoId(key, it) }
                }
                done++
            }.onFailure { Log.w("calls", "avatar import: " + it.javaClass.simpleName) }
            f.delete()
        }
        done
    }

    private fun contactId(ctx: Context, digits: String): Long? = runCatching {
        ctx.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+" + digits)),
            arrayOf(PhoneLookup._ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
    }.getOrNull()
}

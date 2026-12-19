package app.phoneapps.calls.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.phoneapps.calls.data.AvatarStore
import app.phoneapps.calls.smart.CallerInfo
import app.phoneapps.calls.smart.Numbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Фото контакта для всей звонилки. Порядок: своё оформление (Looks, решает Avatar) → фото из контакта телефона →
 * фото, собранное из мессенджера или добавленное вручную → буква. Картинки читаются в фоне и держатся в LruCache.
 */
object ContactPhotos {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    /** Ключи всех номеров контакта: аватарка из WhatsApp могла прийти на другой его номер. */
    private val numbers = LruCache<Long, List<String>>(512)

    /** Фото не показываем у скрытых номеров и у номеров, похожих на банк (там важнее предупреждение). */
    private fun eligible(info: CallerInfo) = !info.withheld && info.lookalikeOf == null

    private fun sysKey(info: CallerInfo) = info.photoUri?.let { "c:$it" }
    private fun msgKey(key: String) = AvatarStore.entry(key)?.let { "m:$key:" + it.hash }

    /** Только из памяти, без диска — для первого кадра и для уведомления в главном потоке. */
    fun cached(info: CallerInfo): Bitmap? {
        if (!eligible(info)) return null
        // Есть фото в контакте — показываем только его (собранное не мелькает перед ним).
        sysKey(info)?.let { k -> return cache.get(k) }
        if (info.contactId == null) return null
        return msgKey(Numbers.key(info.raw))?.let { cache.get(it) }
    }

    /** Загрузка (фоновый поток): фото из контакта телефона, иначе собранное. */
    fun load(ctx: Context, info: CallerInfo): Bitmap? {
        if (!eligible(info)) return null
        info.photoUri?.let { u ->
            val k = "c:$u"
            (cache.get(k) ?: decodeUri(ctx, u)?.also { cache.put(k, it) })?.let { return it }
        }
        val key = messengerKey(ctx, info) ?: return null
        val k = msgKey(key) ?: return null
        return cache.get(k) ?: runCatching { BitmapFactory.decodeFile(AvatarStore.file(key).path) }.getOrNull()?.also { cache.put(k, it) }
    }

    /** Собранное фото — только у контактов (чужие номера не подписываем чужими картинками). */
    private fun messengerKey(ctx: Context, info: CallerInfo): String? {
        val id = info.contactId ?: return null
        if (AvatarStore.isEmpty()) return null
        val own = Numbers.key(info.raw)
        if (AvatarStore.entry(own) != null) return own
        // У скрытого контакта (id < 0) номера берём из хранилища, у обычного — из книги.
        val keys = numbers.get(id) ?: (if (id < 0) app.phoneapps.calls.data.HiddenContacts.store.get(id)?.keys.orEmpty() else contactKeys(ctx, id))
            .also { numbers.put(id, it) }
        return keys.firstOrNull { AvatarStore.entry(it) != null }
    }

    private fun contactKeys(ctx: Context, id: Long): List<String> = runCatching {
        ctx.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.NUMBER), "${Phone.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
            buildList { while (c.moveToNext()) add(Numbers.key(c.getString(0))) }.distinct()
        }
    }.getOrNull().orEmpty()

    private fun decodeUri(ctx: Context, uri: String): Bitmap? = runCatching {
        val u = Uri.parse(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AvatarStore.SIZE) sample *= 2
        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()

    /** Контакты поменялись — номера контактов перечитаем. */
    fun clearNumbers() = numbers.evictAll()

    /**
     * Круглая картинка для уведомления о звонке. Своё оформление: фото — оно; эмодзи или значок — ничего (система покажет свой кружок).
     * allowIo = false — только из памяти (главный поток); заранее прогревается вызовом с allowIo = true в фоне.
     */
    fun notificationIcon(ctx: Context, info: CallerInfo, allowIo: Boolean): Bitmap? {
        if (!eligible(info)) return null
        val look = Looks.get(Numbers.key(info.raw))?.takeUnless { it.isEmpty }
        val src = when {
            look?.image != null -> { val k = "l:" + look.image; cache.get(k) ?: if (allowIo) runCatching { BitmapFactory.decodeFile(look.image) }.getOrNull()?.also { cache.put(k, it) } else null }
            look?.emoji != null || look?.icon != null -> null
            allowIo -> load(ctx, info)
            else -> cached(info)
        } ?: return null
        val k = "n:" + src.generationId + ":" + System.identityHashCode(src)
        return cache.get(k) ?: circle(src).also { cache.put(k, it) }
    }

    private fun circle(src: Bitmap): Bitmap {
        val sq = AvatarStore.square(src)
        val out = Bitmap.createBitmap(sq.width, sq.height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(out).drawCircle(sq.width / 2f, sq.height / 2f, sq.width / 2f, p)
        return out
    }
}

/** Фото для номера (или null): из памяти сразу, иначе читается в фоне; обновляется, когда приходит новая аватарка. */
@Composable
fun rememberContactPhoto(info: CallerInfo): ImageBitmap? {
    val ctx = LocalContext.current
    val ver by AvatarStore.version.collectAsStateWithLifecycle()
    val state = remember(info.raw, info.photoUri, info.contactId, info.lookalikeOf) { mutableStateOf(ContactPhotos.cached(info)) }
    LaunchedEffect(info.raw, info.photoUri, info.contactId, info.lookalikeOf, ver) {
        state.value = withContext(Dispatchers.IO) { ContactPhotos.load(ctx, info) }
    }
    val bmp = state.value
    return remember(bmp) { bmp?.asImageBitmap() }
}

/** Круглое фото в том же стиле, что LookAvatar. */
@Composable
fun PhotoAvatar(img: ImageBitmap, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

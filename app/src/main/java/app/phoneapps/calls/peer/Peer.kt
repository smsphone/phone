package app.phoneapps.calls.peer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Process
import java.security.MessageDigest

/**
 * «Сообщения» — второе приложение проекта: тот же ключ подписи, общее разрешение NUMBER_INFO (signature).
 * Связь только через провайдеры, и с обеих сторон проверяется подпись:
 * - входящий вызов провайдера — звонящий подписан тем же ключом (callerTrusted);
 * - исходящий — провайдер принадлежит ожидаемому пакету с той же подписью (trustedProvider), иначе молча пропускаем.
 * Подпись сравнивается по SHA-256 текущих сертификатов (signingInfo.apkContentsSigners, при нескольких — всех),
 * а не через checkSignatures: тот засчитывает и сертификаты из истории ротации ключа.
 */
object Peer {
    const val SMS_PKG = "app.phoneapps.sms"

    /** Вызов провайдера пришёл от приложения с нашей подписью (или от нас самих). У uid с несколькими пакетами — все с нашей. */
    fun callerTrusted(ctx: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return true
        val mine = signers(ctx, ctx.packageName) ?: return false
        val pkgs = ctx.packageManager.getPackagesForUid(uid)
        if (pkgs.isNullOrEmpty()) return false
        return pkgs.all { sameSigners(mine, signers(ctx, it)) }
    }

    /** Провайдер с этим authority есть, он из пакета pkg, и pkg подписан тем же ключом. */
    fun trustedProvider(ctx: Context, authority: String, pkg: String): Boolean {
        val info = runCatching { ctx.packageManager.resolveContentProvider(authority, 0) }.getOrNull() ?: return false
        return info.packageName == pkg && sameSigners(signers(ctx, ctx.packageName), signers(ctx, pkg))
    }

    /** Наборы сертификатов совпадают целиком; пустой или неизвестный набор не совпадает ни с чем. */
    fun sameSigners(a: Set<String>?, b: Set<String>?): Boolean = !a.isNullOrEmpty() && a == b

    /** SHA-256 (hex) текущих сертификатов подписи пакета; null — пакета нет или подпись не прочитать. */
    private fun signers(ctx: Context, pkg: String): Set<String>? = runCatching {
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() }?.map { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }?.toSet()
    }.getOrNull()
}

package app.phoneapps.calls.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.Contacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Перенос контактов файлом .vcf (vCard). Карточки собирает сама система — с телефонами, почтой,
 * адресами, заметками и фото. Файл пишется туда, куда укажет пользователь; в сеть ничего не уходит.
 */
object VcfBackup {
    fun fileName(): String = "Контакты-" + java.time.LocalDate.now() + ".vcf"
    fun hiddenFileName(): String = "Скрытые контакты-" + java.time.LocalDate.now() + ".vcf"

    /** Экспорт всех контактов телефона в выбранный файл (скрытые сюда не попадают: их нет в книге). Возвращает число карточек. */
    suspend fun export(ctx: Context, out: Uri): Result = withContext(Dispatchers.IO) {
        if (app.phoneapps.calls.BuildConfig.DEMO) error(app.phoneapps.calls.demo.DemoMode.TEXT)
        val cr = ctx.contentResolver
        val keys = cr.query(Contacts.CONTENT_URI, arrayOf(Contacts.LOOKUP_KEY), null, null, Contacts.DISPLAY_NAME + " COLLATE LOCALIZED")?.use { c ->
            buildList { while (c.moveToNext()) c.getString(0)?.let(::add) }
        }.orEmpty()
        var n = 0; var photos = 0
        cr.openOutputStream(out, "wt")?.use { os ->
            for (k in keys) {
                // По одному контакту: длинный список не упирается в длину адреса, битая карточка не ломает файл.
                val text = runCatching {
                    cr.openAssetFileDescriptor(Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, Uri.encode(k)), "r")?.use { fd ->
                        fd.createInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
                    }
                }.getOrNull() ?: continue
                val card = merge(text) ?: continue
                if (card.contains("\nPHOTO")) photos++
                os.write(card.toByteArray(Charsets.UTF_8))
                n++
            }
        } ?: error("не удалось открыть файл")
        Result(n, photos)
    }

    data class Result(val contacts: Int, val photos: Int)

    /** Отдельный экспорт скрытых контактов в тот же формат .vcf (vCard 3.0, UTF-8, фото внутри). */
    suspend fun exportHidden(ctx: Context, out: Uri): Result = withContext(Dispatchers.IO) {
        if (app.phoneapps.calls.BuildConfig.DEMO) error(app.phoneapps.calls.demo.DemoMode.TEXT)
        val store = HiddenContacts.store
        var n = 0; var photos = 0
        ctx.contentResolver.openOutputStream(out, "wt")?.use { os ->
            for (c in store.list()) {
                val photo = if (c.hasPhoto) runCatching { store.photoFile(c.id).readBytes() }.getOrNull() else null
                if (photo != null) photos++
                os.write(card(c.draft, photo).toByteArray(Charsets.UTF_8))
                n++
            }
        } ?: error("не удалось открыть файл")
        Result(n, photos)
    }

    /** Карточка vCard 3.0 из черновика контакта. Чистая функция (проверяется тестом). */
    internal fun card(d: ContactDraft, photo: ByteArray?): String {
        val nl = "\r\n"
        val sb = StringBuilder("BEGIN:VCARD").append(nl).append("VERSION:3.0").append(nl)
        fun line(s: String) { sb.append(s).append(nl) }
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")
        line("N:" + listOf(d.family, d.given, d.middle, d.prefix, d.suffix).joinToString(";") { esc(it) })
        line("FN:" + esc(d.displayName.ifEmpty { d.phones.firstOrNull()?.value.orEmpty() }))
        if (d.nickname.isNotBlank()) line("NICKNAME:" + esc(d.nickname))
        for (p in d.phones) line("TEL;TYPE=" + telType(p.type) + (if (p.primary) ",PREF" else "") + ":" + esc(p.value))
        for (e in d.emails) line("EMAIL;TYPE=" + emailType(e.type) + (if (e.primary) ",PREF" else "") + ":" + esc(e.value))
        if (d.organization.isNotBlank() || d.department.isNotBlank()) line("ORG:" + esc(d.organization) + (if (d.department.isNotBlank()) ";" + esc(d.department) else ""))
        if (d.jobTitle.isNotBlank()) line("TITLE:" + esc(d.jobTitle))
        for (a in d.addresses) line("ADR;TYPE=" + adrType(a.type) + ":;;" + esc(a.value) + ";;;;")
        d.birthday?.let { line("BDAY:$it") }
        for (w in d.websites) line("URL:" + esc(w.value))
        if (d.note.isNotBlank()) line("NOTE:" + esc(d.note))
        if (photo != null) {
            // Base64 строками по 75 символов, продолжение начинается с пробела (свёртка vCard).
            val b64 = java.util.Base64.getEncoder().encodeToString(photo)
            sb.append("PHOTO;ENCODING=b;TYPE=JPEG:")
            b64.chunked(75).forEachIndexed { i, part -> if (i > 0) sb.append(nl).append(' '); sb.append(part) }
            sb.append(nl)
        }
        line("END:VCARD")
        return sb.toString()
    }

    // Типы ContactsContract (CommonDataKinds) → типы vCard.
    private fun telType(t: Int) = when (t) { 1 -> "HOME"; 2 -> "CELL"; 3 -> "WORK"; 4 -> "WORK,FAX"; 5 -> "HOME,FAX"; 6 -> "PAGER"; 12 -> "MAIN"; 17 -> "WORK,CELL"; else -> "VOICE" }
    private fun emailType(t: Int) = when (t) { 1 -> "HOME"; 2 -> "WORK"; 4 -> "CELL"; else -> "INTERNET" }
    private fun adrType(t: Int) = when (t) { 1 -> "HOME"; 2 -> "WORK"; else -> "POSTAL" }

    /**
     * Система отдаёт по карточке на каждую запись контакта (своя, WhatsApp, Telegram…), и при импорте
     * получились бы дубли. Оставляем одну: основную (с фото или самую полную) и дописываем в неё
     * телефоны из остальных, которых в ней нет.
     */
    internal fun merge(vcf: String): String? {
        val blocks = Regex("BEGIN:VCARD.*?END:VCARD\\r?\\n?", RegexOption.DOT_MATCHES_ALL).findAll(vcf).map { it.value }.toList()
        if (blocks.isEmpty()) return null
        if (blocks.size == 1) return blocks[0].let { if (it.endsWith("\n")) it else it + "\r\n" }
        val main = blocks.maxBy { (if (it.contains("\nPHOTO")) 1_000_000 else 0) + it.length }
        val nl = if (main.contains("\r\n")) "\r\n" else "\n"
        fun tels(b: String) = b.lines().filter { it.startsWith("TEL") }
        fun digits(l: String) = l.substringAfterLast(':').filter(Char::isDigit).takeLast(10)
        val have = tels(main).map(::digits).toMutableSet()
        val extra = blocks.filter { it !== main }.flatMap(::tels).filter { have.add(digits(it)) }
        if (extra.isEmpty()) return main.let { if (it.endsWith("\n")) it else it + nl }
        val end = main.lastIndexOf("END:VCARD")
        return main.substring(0, end) + extra.joinToString("") { it + nl } + "END:VCARD" + nl
    }

    /** Импорт: файл открывает системное приложение «Контакты» (оно спросит, куда сохранить). */
    fun import(ctx: Context, file: Uri): Boolean = runCatching {
        if (app.phoneapps.calls.BuildConfig.DEMO) { app.phoneapps.calls.demo.DemoMode.toast(ctx); return@runCatching true }
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(file, "text/x-vcard")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
}

package app.phoneapps.calls.data

import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.ContactsContract.AggregationExceptions
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.Relation
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Одна строка с типом: телефон, почта, адрес, событие, сайт, связь. value — номер / адрес / дата / ссылка / имя. */
data class Labeled(
    val value: String = "",
    val type: Int,
    /** Своя метка; учитывается только при type == TYPE_CUSTOM (0). */
    val label: String? = null,
    /** Основной номер/адрес (IS_PRIMARY) — сохраняется при перезаписи строк. */
    val primary: Boolean = false,
) {
    fun normalized() = copy(value = value.trim(), label = if (type == ContactLabels.CUSTOM) label?.trim()?.takeIf { it.isNotEmpty() } else null)
}

/** Черновик контакта: всё, что умеет редактор. id — ID агрегированного контакта, rawId — ID редактируемого raw contact. */
data class ContactDraft(
    val id: Long? = null,
    val rawId: Long? = null,
    val given: String = "",
    val family: String = "",
    val middle: String = "",
    val prefix: String = "",
    val suffix: String = "",
    val nickname: String = "",
    val phones: List<Labeled> = emptyList(),
    val emails: List<Labeled> = emptyList(),
    val organization: String = "",
    val jobTitle: String = "",
    val department: String = "",
    val addresses: List<Labeled> = emptyList(),
    /** yyyy-MM-dd или --MM-dd (без года). */
    val birthday: String? = null,
    /** Прочие события (годовщина, другое, своя метка; лишние дни рождения тоже сюда). value — дата в том же формате, что birthday. */
    val events: List<Labeled> = emptyList(),
    val websites: List<Labeled> = emptyList(),
    val relations: List<Labeled> = emptyList(),
    val note: String = "",
    /** Текущее фото (JPEG). Если photoUri != null, при сохранении берётся картинка по нему. */
    val photo: ByteArray? = null,
    val photoUri: Uri? = null,
    /** true — фото выбрано заново или удалено; иначе фото не трогаем. */
    val photoChanged: Boolean = false,
    val starred: Boolean = false,
    /** Данные прочитаны из аккаунта только для чтения: сохранение создаст новую копию и склеит её с контактом. */
    val readOnlySource: Boolean = false,
) {
    /** Можно ли сохранять: есть имя, телефон, почта или организация. */
    val isSavable: Boolean
        get() = listOf(given, family, middle, prefix, suffix, nickname, organization, jobTitle, department).any { it.isNotBlank() } ||
            phones.any { it.value.isNotBlank() } || emails.any { it.value.isNotBlank() }

    /** Обрезает пробелы и выкидывает пустые строки списков. */
    fun normalized(): ContactDraft = copy(
        given = given.trim(), family = family.trim(), middle = middle.trim(), prefix = prefix.trim(), suffix = suffix.trim(),
        nickname = nickname.trim(), organization = organization.trim(), jobTitle = jobTitle.trim(), department = department.trim(),
        note = note.trim(), birthday = birthday?.trim()?.takeIf { it.isNotEmpty() },
        phones = phones.clean(), emails = emails.clean(), addresses = addresses.clean(), events = events.clean(),
        websites = websites.clean(), relations = relations.clean(),
    )

    /** Имя для заголовков: части имени, иначе псевдоним, иначе организация. */
    val displayName: String
        get() = listOf(prefix, given, middle, family, suffix).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            .ifEmpty { nickname.trim() }.ifEmpty { organization.trim() }

    // ByteArray в data class сравнивается по ссылке — сравниваем по содержимому.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContactDraft) return false
        return id == other.id && rawId == other.rawId && given == other.given && family == other.family && middle == other.middle &&
            prefix == other.prefix && suffix == other.suffix && nickname == other.nickname && phones == other.phones &&
            emails == other.emails && organization == other.organization && jobTitle == other.jobTitle && department == other.department &&
            addresses == other.addresses && birthday == other.birthday && events == other.events && websites == other.websites &&
            relations == other.relations && note == other.note && (photo === other.photo || photo.contentEquals(other.photo)) &&
            photoUri == other.photoUri && photoChanged == other.photoChanged && starred == other.starred && readOnlySource == other.readOnlySource
    }

    override fun hashCode(): Int {
        val h = listOf(id, rawId, given, family, middle, prefix, suffix, nickname, phones, emails, organization, jobTitle, department,
            addresses, birthday, events, websites, relations, note, photoUri, photoChanged, starred, readOnlySource).hashCode()
        return 31 * h + (photo?.contentHashCode() ?: 0)
    }
}

private fun List<Labeled>.clean() = map { it.normalized() }.filter { it.value.isNotEmpty() }

/** Виды строк с типом. */
enum class LabelKind { PHONE, EMAIL, POSTAL, EVENT, WEBSITE, RELATION }

/** Русские названия типов ContactsContract. Только константы (инлайнятся компилятором), поэтому годится для JVM-тестов. */
object ContactLabels {
    const val CUSTOM = 0 // BaseTypes.TYPE_CUSTOM
    const val CUSTOM_TITLE = "Своя метка…"
    const val BIRTHDAY = Event.TYPE_BIRTHDAY

    val phone: List<Pair<Int, String>> = listOf(
        Phone.TYPE_MOBILE to "Мобильный", Phone.TYPE_HOME to "Домашний", Phone.TYPE_WORK to "Рабочий",
        Phone.TYPE_MAIN to "Основной", Phone.TYPE_WORK_MOBILE to "Рабочий мобильный", Phone.TYPE_FAX_WORK to "Рабочий факс",
        Phone.TYPE_FAX_HOME to "Домашний факс", Phone.TYPE_PAGER to "Пейджер", Phone.TYPE_OTHER to "Другой",
    )
    private val phoneExtra: Map<Int, String> = mapOf(
        Phone.TYPE_CALLBACK to "Обратный вызов", Phone.TYPE_CAR to "Автомобильный", Phone.TYPE_COMPANY_MAIN to "Основной рабочий",
        Phone.TYPE_ISDN to "ISDN", Phone.TYPE_OTHER_FAX to "Другой факс", Phone.TYPE_RADIO to "Радиотелефон", Phone.TYPE_TELEX to "Телекс",
        Phone.TYPE_TTY_TDD to "Телетайп", Phone.TYPE_WORK_PAGER to "Рабочий пейджер", Phone.TYPE_ASSISTANT to "Ассистент", Phone.TYPE_MMS to "MMS",
    )
    val email: List<Pair<Int, String>> = listOf(
        Email.TYPE_HOME to "Личная", Email.TYPE_WORK to "Рабочая", Email.TYPE_MOBILE to "Мобильная", Email.TYPE_OTHER to "Другая",
    )
    val postal: List<Pair<Int, String>> = listOf(
        StructuredPostal.TYPE_HOME to "Домашний", StructuredPostal.TYPE_WORK to "Рабочий", StructuredPostal.TYPE_OTHER to "Другой",
    )
    val event: List<Pair<Int, String>> = listOf(
        Event.TYPE_BIRTHDAY to "День рождения", Event.TYPE_ANNIVERSARY to "Годовщина", Event.TYPE_OTHER to "Другое",
    )
    val website: List<Pair<Int, String>> = listOf(
        Website.TYPE_HOMEPAGE to "Сайт", Website.TYPE_BLOG to "Блог", Website.TYPE_PROFILE to "Профиль", Website.TYPE_HOME to "Личный",
        Website.TYPE_WORK to "Рабочий", Website.TYPE_FTP to "FTP", Website.TYPE_OTHER to "Другой",
    )
    val relation: List<Pair<Int, String>> = listOf(
        Relation.TYPE_SPOUSE to "Супруг(а)", Relation.TYPE_PARTNER to "Партнёр", Relation.TYPE_DOMESTIC_PARTNER to "Гражданский партнёр",
        Relation.TYPE_MOTHER to "Мать", Relation.TYPE_FATHER to "Отец", Relation.TYPE_PARENT to "Родитель", Relation.TYPE_CHILD to "Ребёнок",
        Relation.TYPE_BROTHER to "Брат", Relation.TYPE_SISTER to "Сестра", Relation.TYPE_RELATIVE to "Родственник",
        Relation.TYPE_FRIEND to "Друг", Relation.TYPE_MANAGER to "Руководитель", Relation.TYPE_ASSISTANT to "Ассистент",
        Relation.TYPE_REFERRED_BY to "По рекомендации",
    )

    /** Типы для выпадающего списка (без «Своя метка…», её меню добавляет отдельным пунктом). */
    fun options(kind: LabelKind): List<Pair<Int, String>> = when (kind) {
        LabelKind.PHONE -> phone
        LabelKind.EMAIL -> email
        LabelKind.POSTAL -> postal
        LabelKind.EVENT -> event
        LabelKind.WEBSITE -> website
        LabelKind.RELATION -> relation
    }

    /** Тип по умолчанию для новой строки. */
    fun defaultType(kind: LabelKind): Int = when (kind) {
        LabelKind.PHONE -> Phone.TYPE_MOBILE
        LabelKind.EMAIL -> Email.TYPE_HOME
        LabelKind.POSTAL -> StructuredPostal.TYPE_HOME
        LabelKind.EVENT -> Event.TYPE_ANNIVERSARY
        LabelKind.WEBSITE -> Website.TYPE_HOMEPAGE
        LabelKind.RELATION -> Relation.TYPE_SPOUSE
    }

    /** Подпись типа: своя метка (если задана), русское название, иначе «Другой/Другая/Другое». */
    fun label(kind: LabelKind, type: Int, custom: String? = null): String {
        if (type == CUSTOM) return custom?.trim()?.takeIf { it.isNotEmpty() } ?: "Своя метка"
        options(kind).firstOrNull { it.first == type }?.let { return it.second }
        if (kind == LabelKind.PHONE) phoneExtra[type]?.let { return it }
        return when (kind) {
            LabelKind.EMAIL -> "Другая"
            LabelKind.EVENT -> "Другое"
            else -> "Другой"
        }
    }
}

/** Дата события контакта. year == null — «без года» (--MM-dd). */
data class ContactDate(val year: Int?, val month: Int, val day: Int) {
    init {
        require(month in 1..12) { "month" }
        require(day in 1..daysIn(month, year)) { "day" }
    }

    /** Формат хранения ContactsContract: yyyy-MM-dd или --MM-dd. */
    fun toStorage(): String = if (year != null) String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day)
    else String.format(Locale.ROOT, "--%02d-%02d", month, day)

    /** «5 марта 1990» / «5 марта». */
    fun toDisplay(): String = "$day ${MONTHS_GEN[month - 1]}" + (year?.let { " $it" } ?: "")

    companion object {
        private val MONTHS_GEN = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")
        private val ISO = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})(?:[T ].*)?$""")
        private val NO_YEAR = Regex("""^--(\d{1,2})-?(\d{1,2})$""")
        private val COMPACT = Regex("""^(\d{4})(\d{2})(\d{2})$""")
        private val DOTTED = Regex("""^(\d{1,2})\.(\d{1,2})(?:\.(\d{4}))?$""")

        fun daysIn(month: Int, year: Int?): Int = when (month) {
            2 -> if (year == null || (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0))) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }

        /** Разбирает yyyy-MM-dd, --MM-dd, yyyyMMdd, dd.MM.yyyy, dd.MM и ISO со временем. Неверная дата — null. */
        fun parse(s: String?): ContactDate? {
            val t = s?.trim().orEmpty()
            if (t.isEmpty()) return null
            return runCatching {
                ISO.matchEntire(t)?.let { m -> return@runCatching withYear(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
                NO_YEAR.matchEntire(t)?.let { m -> return@runCatching ContactDate(null, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
                COMPACT.matchEntire(t)?.let { m -> return@runCatching withYear(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
                DOTTED.matchEntire(t)?.let { m ->
                    val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()
                    return@runCatching if (y == null) ContactDate(null, m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    else withYear(y, m.groupValues[2].toInt(), m.groupValues[1].toInt())
                }
                null
            }.getOrNull()
        }

        /** Некоторые аккаунты пишут год 0000 или 1604 вместо «без года». */
        private fun withYear(y: Int, m: Int, d: Int) = ContactDate(if (y <= 1604) null else y, m, d)

        /** Нормализует дату для хранения; если разобрать нельзя — оставляет строку как есть, чтобы не терять данные. */
        fun normalize(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }?.let { parse(it)?.toStorage() ?: it }

        /** Подпись даты для интерфейса; непонятный формат показывается как есть. */
        fun display(s: String?): String = parse(s)?.toDisplay() ?: s.orEmpty()
    }
}

/** Чтение и запись контакта через ContactsContract. Весь ввод-вывод — suspend на Dispatchers.IO. Нужны READ_CONTACTS и WRITE_CONTACTS. */
class ContactsWriter(context: Context) {
    private val ctx = context.applicationContext
    // Демо-сборка: книгу телефона не читаем и не меняем — любая операция заканчивается ошибкой «Демо-режим».
    private val cr: ContentResolver get() = if (app.phoneapps.calls.BuildConfig.DEMO) error(app.phoneapps.calls.demo.DemoMode.TEXT) else ctx.contentResolver

    private data class RawRef(val id: Long, val accountType: String?, val accountName: String?)

    // ---------------- Загрузка ----------------

    /**
     * Загружает контакт: все поддерживаемые mimetype первого записываемого raw contact
     * (если записываемых нет — первого любого, с readOnlySource = true и rawId = null). null — контакт не найден.
     */
    suspend fun load(contactId: Long): ContactDraft? = withContext(Dispatchers.IO) {
        val raws = rawContacts(contactId)
        if (raws.isEmpty()) return@withContext null
        val writable = raws.firstOrNull { isWritable(it.accountType) }
        val source = writable ?: raws.first()
        val starred = cr.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, contactId), arrayOf(Contacts.STARRED), null, null, null)
            ?.use { c -> c.moveToFirst() && c.getInt(0) != 0 } ?: false
        val d = readRaw(source.id).copy(id = contactId, rawId = writable?.id, starred = starred, readOnlySource = writable == null)
        val big = readDisplayPhoto(source.id)
        if (big != null) d.copy(photo = big) else d
    }

    private fun rawContacts(contactId: Long): List<RawRef> {
        val out = ArrayList<RawRef>()
        cr.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME),
            "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf(contactId.toString()), RawContacts._ID)?.use { c ->
            while (c.moveToNext()) out += RawRef(c.getLong(0), c.getString(1), c.getString(2))
        }
        return out
    }

    /** Аккаунт без sync-адаптера (локальный, «телефон» производителя) считаем записываемым; с адаптером — если тот умеет выгружать. */
    private fun isWritable(accountType: String?): Boolean {
        if (accountType.isNullOrEmpty()) return true
        val adapter = ContentResolver.getSyncAdapterTypes().firstOrNull { it.authority == ContactsContract.AUTHORITY && it.accountType == accountType }
        return adapter?.supportsUploading() ?: true
    }

    private fun readRaw(rawId: Long): ContactDraft {
        val cols = arrayOf(Data._ID, Data.MIMETYPE, Data.IS_PRIMARY) + (1..15).map { "data$it" }
        var d = ContactDraft(rawId = rawId)
        val phones = ArrayList<Labeled>(); val emails = ArrayList<Labeled>(); val addresses = ArrayList<Labeled>()
        val events = ArrayList<Labeled>(); val websites = ArrayList<Labeled>(); val relations = ArrayList<Labeled>()
        var birthday: String? = null
        var thumb: ByteArray? = null
        var haveName = false; var haveOrg = false; var haveNick = false; var haveNote = false
        cr.query(Data.CONTENT_URI, cols, "${Data.RAW_CONTACT_ID}=?", arrayOf(rawId.toString()), Data._ID)?.use { c ->
            fun s(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) "" else c.getString(it).orEmpty() }
            fun i(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) 0 else c.getInt(it) }
            val iMime = c.getColumnIndexOrThrow(Data.MIMETYPE)
            while (c.moveToNext()) {
                val primary = i(Data.IS_PRIMARY) != 0
                when (c.getString(iMime)) {
                    StructuredName.CONTENT_ITEM_TYPE -> if (!haveName) {
                        haveName = true
                        d = d.copy(given = s(StructuredName.GIVEN_NAME), family = s(StructuredName.FAMILY_NAME), middle = s(StructuredName.MIDDLE_NAME),
                            prefix = s(StructuredName.PREFIX), suffix = s(StructuredName.SUFFIX))
                        // Есть только отображаемое имя без частей — кладём его в «Имя», чтобы не потерять.
                        if (listOf(d.given, d.family, d.middle, d.prefix, d.suffix).all { it.isBlank() }) d = d.copy(given = s(StructuredName.DISPLAY_NAME))
                    }
                    Nickname.CONTENT_ITEM_TYPE -> if (!haveNick) { haveNick = true; d = d.copy(nickname = s(Nickname.NAME)) }
                    Phone.CONTENT_ITEM_TYPE -> phones += Labeled(s(Phone.NUMBER), i(Phone.TYPE), s(Phone.LABEL), primary)
                    Email.CONTENT_ITEM_TYPE -> emails += Labeled(s(Email.ADDRESS), i(Email.TYPE), s(Email.LABEL), primary)
                    Organization.CONTENT_ITEM_TYPE -> if (!haveOrg) {
                        haveOrg = true
                        d = d.copy(organization = s(Organization.COMPANY), jobTitle = s(Organization.TITLE), department = s(Organization.DEPARTMENT))
                    }
                    StructuredPostal.CONTENT_ITEM_TYPE -> {
                        val formatted = s(StructuredPostal.FORMATTED_ADDRESS).ifBlank {
                            listOf(StructuredPostal.STREET, StructuredPostal.POBOX, StructuredPostal.NEIGHBORHOOD, StructuredPostal.CITY,
                                StructuredPostal.REGION, StructuredPostal.POSTCODE, StructuredPostal.COUNTRY)
                                .map { s(it).trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                        }
                        addresses += Labeled(formatted, i(StructuredPostal.TYPE), s(StructuredPostal.LABEL), primary)
                    }
                    Event.CONTENT_ITEM_TYPE -> {
                        val date = ContactDate.normalize(s(Event.START_DATE)).orEmpty()
                        val type = i(Event.TYPE)
                        if (type == Event.TYPE_BIRTHDAY && birthday == null && date.isNotEmpty()) birthday = date
                        else events += Labeled(date, type, s(Event.LABEL))
                    }
                    Website.CONTENT_ITEM_TYPE -> websites += Labeled(s(Website.URL), i(Website.TYPE), s(Website.LABEL))
                    Relation.CONTENT_ITEM_TYPE -> relations += Labeled(s(Relation.NAME), i(Relation.TYPE), s(Relation.LABEL))
                    Note.CONTENT_ITEM_TYPE -> if (!haveNote) { haveNote = true; d = d.copy(note = s(Note.NOTE)) }
                    Photo.CONTENT_ITEM_TYPE -> if (thumb == null) {
                        val idx = c.getColumnIndex(Photo.PHOTO)
                        if (idx >= 0 && !c.isNull(idx)) thumb = c.getBlob(idx)
                    }
                }
            }
        }
        return d.copy(phones = phones, emails = emails, addresses = addresses, events = events, websites = websites, relations = relations,
            birthday = birthday, photo = thumb).normalized()
    }

    /** Полноразмерное фото raw contact (если провайдер его хранит). */
    private fun readDisplayPhoto(rawId: Long): ByteArray? = runCatching {
        val uri = Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId), RawContacts.DisplayPhoto.CONTENT_DIRECTORY)
        cr.openAssetFileDescriptor(uri, "r")?.use { fd -> fd.createInputStream().use { it.readBytes() } }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    // ---------------- Сохранение ----------------

    /**
     * Сохраняет черновик и возвращает ID контакта.
     * rawId == null (новый контакт или контакт только из read-only аккаунтов) — вставка нового raw contact: в аккаунт записываемого
     * raw contact этого контакта, иначе в ContactsContract.Settings.getDefaultAccount, иначе локальный; read-only контакт склеивается с копией.
     * rawId != null — по каждому изменившемуся виду данных строки удаляются и вставляются заново; StructuredName обновляется на месте (ID не меняется).
     */
    suspend fun save(draft: ContactDraft): Long = withContext(Dispatchers.IO) {
        val d = draft.normalized()
        require(d.isSavable) { "Пустой контакт" }
        val photoBytes: ByteArray? = when {
            !d.photoChanged -> null
            d.photoUri != null -> preparePhotoBlocking(d.photoUri)
            d.photo != null -> scalePhotoBytes(d.photo)
            else -> null
        }
        val ops = ArrayList<ContentProviderOperation>()
        val rawId = d.rawId
        if (rawId == null) {
            val account = accountForNew(d.id)
            ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, account?.type)
                .withValue(RawContacts.ACCOUNT_NAME, account?.name)
                .withValue(RawContacts.STARRED, if (d.starred) 1 else 0)
                .build()
            val target = RowTarget.Back(0)
            insertName(ops, target, d)
            for (mime in GROUPS) insertGroup(ops, target, mime, d)
            if (photoBytes != null) insertPhoto(ops, target, photoBytes)
            val joinWith = d.id?.let { rawContacts(it).firstOrNull()?.id }
            if (joinWith != null) {
                ops += ContentProviderOperation.newUpdate(AggregationExceptions.CONTENT_URI)
                    .withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER)
                    .withValue(AggregationExceptions.RAW_CONTACT_ID1, joinWith)
                    .withValueBackReference(AggregationExceptions.RAW_CONTACT_ID2, 0)
                    .build()
            }
        } else {
            val old = readRaw(rawId)
            val target = RowTarget.Fixed(rawId)
            val nameId = structuredNameId(rawId)
            val nameBlank = listOf(d.given, d.family, d.middle, d.prefix, d.suffix).all { it.isEmpty() }
            when {
                nameId != null && nameBlank -> ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(Data.CONTENT_URI, nameId)).build()
                nameId != null && nameChanged(old, d) -> ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, nameId))
                    .withValue(StructuredName.GIVEN_NAME, d.given.ifEmpty { null })
                    .withValue(StructuredName.FAMILY_NAME, d.family.ifEmpty { null })
                    .withValue(StructuredName.MIDDLE_NAME, d.middle.ifEmpty { null })
                    .withValue(StructuredName.PREFIX, d.prefix.ifEmpty { null })
                    .withValue(StructuredName.SUFFIX, d.suffix.ifEmpty { null })
                    .withValue(StructuredName.DISPLAY_NAME, null) // провайдер пересоберёт отображаемое имя из частей
                    .build()
                nameId == null && !nameBlank -> insertName(ops, target, d)
            }
            for (mime in GROUPS) if (groupChanged(mime, old, d)) {
                ops += ContentProviderOperation.newDelete(Data.CONTENT_URI)
                    .withSelection("${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf(rawId.toString(), mime)).build()
                insertGroup(ops, target, mime, d)
            }
            if (d.photoChanged) {
                ops += ContentProviderOperation.newDelete(Data.CONTENT_URI)
                    .withSelection("${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf(rawId.toString(), Photo.CONTENT_ITEM_TYPE)).build()
                if (photoBytes != null) insertPhoto(ops, target, photoBytes)
            }
        }
        val savedRaw = if (ops.isEmpty()) rawId!! else {
            val res = cr.applyBatch(ContactsContract.AUTHORITY, ops)
            rawId ?: res.firstOrNull()?.uri?.let { ContentUris.parseId(it) } ?: error("Не удалось создать контакт")
        }
        val contactId = cr.query(ContentUris.withAppendedId(RawContacts.CONTENT_URI, savedRaw), arrayOf(RawContacts.CONTACT_ID), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null } ?: d.id ?: error("Контакт не найден после сохранения")
        cr.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, contactId),
            ContentValues().apply { put(Contacts.STARRED, if (d.starred) 1 else 0) }, null, null)
        contactId
    }

    /** Удаляет контакт целиком (все его raw contacts; синхронизируемые аккаунты получат удаление при синхронизации). */
    suspend fun delete(contactId: Long): Boolean = withContext(Dispatchers.IO) {
        cr.delete(ContentUris.withAppendedId(Contacts.CONTENT_URI, contactId), null, null) > 0
    }

    /**
     * Ставит фото в контакт телефона — тем же путём, что и редактор (строка Photo в записываемом raw contact).
     * keepForeign = true (автоматический сбор): не трогаем фото, которое поставили не мы (ownedPhotoId — строка, записанная нами раньше),
     * и не создаём копию контакта, если записываемого raw contact нет. Возвращает id новой строки фото или null, если не записали.
     */
    suspend fun setPhoto(contactId: Long, bytes: ByteArray, keepForeign: Boolean = false, ownedPhotoId: Long? = null): Long? = withContext(Dispatchers.IO) {
        if (keepForeign) photoId(contactId)?.let { if (it != ownedPhotoId) return@withContext null }
        val d = load(contactId) ?: return@withContext null
        if (keepForeign && d.readOnlySource) return@withContext null
        photoId(save(d.copy(photo = bytes, photoUri = null, photoChanged = true)))
    }

    /** Строка фото, которую показывает контакт (Contacts.PHOTO_ID); null — фото нет. */
    fun photoId(contactId: Long): Long? = cr.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, contactId), arrayOf(Contacts.PHOTO_ID), null, null, null)
        ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0).takeIf { it > 0 } else null }

    /** Аккаунт по умолчанию для новых контактов (Android 14+); null — локальный контакт на устройстве. */
    suspend fun defaultAccount(): Account? = withContext(Dispatchers.IO) { systemDefaultAccount() }

    /** Читает картинку по Uri, обрезает по центру до квадрата и ужимает до 720 px JPEG (для предпросмотра и сохранения). */
    suspend fun preparePhoto(uri: Uri): ByteArray = withContext(Dispatchers.IO) { preparePhotoBlocking(uri) }

    private fun systemDefaultAccount(): Account? =
        if (Build.VERSION.SDK_INT >= 34) runCatching { ContactsContract.Settings.getDefaultAccount(cr) }.getOrNull() else null

    private fun accountForNew(contactId: Long?): Account? {
        val existing = contactId?.let { id ->
            rawContacts(id).firstOrNull { !it.accountType.isNullOrEmpty() && !it.accountName.isNullOrEmpty() && isWritable(it.accountType) }
        }
        if (existing != null) return Account(existing.accountName!!, existing.accountType!!)
        return systemDefaultAccount()
    }

    private fun structuredNameId(rawId: Long): Long? = cr.query(Data.CONTENT_URI, arrayOf(Data._ID),
        "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf(rawId.toString(), StructuredName.CONTENT_ITEM_TYPE), Data._ID)
        ?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    private sealed interface RowTarget {
        data class Fixed(val rawId: Long) : RowTarget
        data class Back(val index: Int) : RowTarget
    }

    private fun newRow(target: RowTarget, mime: String): ContentProviderOperation.Builder {
        val b = ContentProviderOperation.newInsert(Data.CONTENT_URI)
        when (target) {
            is RowTarget.Fixed -> b.withValue(Data.RAW_CONTACT_ID, target.rawId)
            is RowTarget.Back -> b.withValueBackReference(Data.RAW_CONTACT_ID, target.index)
        }
        return b.withValue(Data.MIMETYPE, mime)
    }

    private fun insertName(ops: MutableList<ContentProviderOperation>, t: RowTarget, d: ContactDraft) {
        if (listOf(d.given, d.family, d.middle, d.prefix, d.suffix).all { it.isEmpty() }) return
        ops += newRow(t, StructuredName.CONTENT_ITEM_TYPE)
            .withValue(StructuredName.GIVEN_NAME, d.given.ifEmpty { null })
            .withValue(StructuredName.FAMILY_NAME, d.family.ifEmpty { null })
            .withValue(StructuredName.MIDDLE_NAME, d.middle.ifEmpty { null })
            .withValue(StructuredName.PREFIX, d.prefix.ifEmpty { null })
            .withValue(StructuredName.SUFFIX, d.suffix.ifEmpty { null })
            .build()
    }

    private fun insertPhoto(ops: MutableList<ContentProviderOperation>, t: RowTarget, bytes: ByteArray) {
        ops += newRow(t, Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, bytes)
            .withValue(Data.IS_PRIMARY, 1).withValue(Data.IS_SUPER_PRIMARY, 1).build()
    }

    private fun nameChanged(a: ContactDraft, b: ContactDraft) =
        a.given != b.given || a.family != b.family || a.middle != b.middle || a.prefix != b.prefix || a.suffix != b.suffix

    private fun groupChanged(mime: String, a: ContactDraft, b: ContactDraft): Boolean = when (mime) {
        Nickname.CONTENT_ITEM_TYPE -> a.nickname != b.nickname
        Phone.CONTENT_ITEM_TYPE -> a.phones != b.phones
        Email.CONTENT_ITEM_TYPE -> a.emails != b.emails
        Organization.CONTENT_ITEM_TYPE -> a.organization != b.organization || a.jobTitle != b.jobTitle || a.department != b.department
        StructuredPostal.CONTENT_ITEM_TYPE -> a.addresses != b.addresses
        Event.CONTENT_ITEM_TYPE -> a.birthday != b.birthday || a.events != b.events
        Website.CONTENT_ITEM_TYPE -> a.websites != b.websites
        Relation.CONTENT_ITEM_TYPE -> a.relations != b.relations
        Note.CONTENT_ITEM_TYPE -> a.note != b.note
        else -> false
    }

    private fun insertGroup(ops: MutableList<ContentProviderOperation>, t: RowTarget, mime: String, d: ContactDraft) {
        fun typed(l: Labeled, valueCol: String, typeCol: String, labelCol: String) = newRow(t, mime)
            .withValue(valueCol, l.value).withValue(typeCol, l.type)
            .withValue(labelCol, if (l.type == ContactLabels.CUSTOM) l.label else null)
            .apply { if (l.primary) withValue(Data.IS_PRIMARY, 1).withValue(Data.IS_SUPER_PRIMARY, 1) }
            .build()
        when (mime) {
            Nickname.CONTENT_ITEM_TYPE -> if (d.nickname.isNotEmpty())
                ops += newRow(t, mime).withValue(Nickname.NAME, d.nickname).withValue(Nickname.TYPE, Nickname.TYPE_DEFAULT).build()
            Phone.CONTENT_ITEM_TYPE -> d.phones.forEach { ops += typed(it, Phone.NUMBER, Phone.TYPE, Phone.LABEL) }
            Email.CONTENT_ITEM_TYPE -> d.emails.forEach { ops += typed(it, Email.ADDRESS, Email.TYPE, Email.LABEL) }
            Organization.CONTENT_ITEM_TYPE -> if (d.organization.isNotEmpty() || d.jobTitle.isNotEmpty() || d.department.isNotEmpty())
                ops += newRow(t, mime).withValue(Organization.COMPANY, d.organization.ifEmpty { null })
                    .withValue(Organization.TITLE, d.jobTitle.ifEmpty { null })
                    .withValue(Organization.DEPARTMENT, d.department.ifEmpty { null })
                    .withValue(Organization.TYPE, Organization.TYPE_WORK).build()
            StructuredPostal.CONTENT_ITEM_TYPE -> d.addresses.forEach {
                ops += typed(it, StructuredPostal.FORMATTED_ADDRESS, StructuredPostal.TYPE, StructuredPostal.LABEL)
            }
            Event.CONTENT_ITEM_TYPE -> {
                d.birthday?.let { ops += typed(Labeled(it, Event.TYPE_BIRTHDAY), Event.START_DATE, Event.TYPE, Event.LABEL) }
                d.events.forEach { ops += typed(it.copy(primary = false), Event.START_DATE, Event.TYPE, Event.LABEL) }
            }
            Website.CONTENT_ITEM_TYPE -> d.websites.forEach { ops += typed(it.copy(primary = false), Website.URL, Website.TYPE, Website.LABEL) }
            Relation.CONTENT_ITEM_TYPE -> d.relations.forEach { ops += typed(it.copy(primary = false), Relation.NAME, Relation.TYPE, Relation.LABEL) }
            Note.CONTENT_ITEM_TYPE -> if (d.note.isNotEmpty()) ops += newRow(t, mime).withValue(Note.NOTE, d.note).build()
        }
    }

    // ---------------- Фото ----------------

    private fun preparePhotoBlocking(uri: Uri): ByteArray {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width; val h = info.size.height
            // Короткая сторона ≈ 720, квадрат вырежем после декодирования.
            val scale = MAX_PHOTO.toFloat() / min(w, h).coerceAtLeast(1)
            if (scale < 1f) dec.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        }
        return squareJpeg(bmp)
    }

    private fun scalePhotoBytes(bytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        // Уже квадрат не больше 720 px (например, из preparePhoto) — не пережимаем JPEG повторно.
        if (bounds.outWidth in 1..MAX_PHOTO && bounds.outWidth == bounds.outHeight && bounds.outMimeType == "image/jpeg") return bytes
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PHOTO) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("Не удалось прочитать фото")
        return squareJpeg(bmp)
    }

    private fun squareJpeg(src: Bitmap): ByteArray {
        val side = min(src.width, src.height)
        val cropped = if (src.width != src.height) Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side) else src
        val target = min(side, MAX_PHOTO)
        val scaled = if (target != side) Bitmap.createScaledBitmap(cropped, target, target, true) else cropped
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        setOf(src, cropped, scaled).forEach { it.recycle() }
        return out.toByteArray()
    }

    companion object {
        /** Наибольшая сторона сохраняемого фото, px. */
        const val MAX_PHOTO = 720

        /** Виды данных, которые редактор переписывает целиком (только если они изменились). */
        private val GROUPS = listOf(
            Nickname.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE,
            StructuredPostal.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Relation.CONTENT_ITEM_TYPE,
            Note.CONTENT_ITEM_TYPE,
        )
    }
}

package app.phoneapps.calls.smart

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.PhoneLookup
import app.phoneapps.calls.data.HiddenContactStore
import app.phoneapps.calls.data.HiddenContacts
import app.phoneapps.calls.data.LocalStore

/** Всё, что известно о номере. Название и метка никогда не заменяют сам номер: он показывается всегда. */
data class CallerInfo(
    val raw: String,
    val contactName: String?,
    val contactId: Long?,
    val lookupKey: String?,
    val photoUri: String?,
    val bank: BankNumber?,
    val lookalikeOf: String?,
    val userHidden: Boolean,
    /** Подпись от оператора (маркировка звонков организаций, 41-ФЗ), если сеть её передала. */
    val networkLabel: String? = null,
    /** Кому выдан диапазон номеров по реестру Минцифры (номер мог перейти к другому оператору). */
    val plan: NumInfo? = null,
    /** Офлайн-базы из каталога: репутация, справочные названия, признаки. У каждого ответа свой источник. */
    val db: DbHit? = null,
    /** Имя, которое человек сам указал в Telegram (через «Определитель»). Не доказывает, кто звонит. */
    val tg: app.phoneapps.calls.data.TgName? = null,
    /** Скрытый контакт: хранится только в звонилке (contactId отрицательный), другие приложения его не видят. */
    val hidden: Boolean = false,
) {
    val tgName: String? get() = tg?.takeIf { it.status == "FOUND" }?.name
    /** Вывод по базам (зеркала одной базы считаются один раз). Название из справочника «безопасным» номер не делает. */
    val verdict: Verdict? get() = db?.takeIf { it.results.any { r -> r.status == SourceStatus.FOUND } }?.verdict()
    /** Название из справочников — первое по надёжности источника; остальные видны в сведениях. */
    val dbName: SourcedName? get() = db?.names?.minByOrNull { NAME_ORDER.indexOf(it.source).let { i -> if (i < 0) 99 else i } }
    private val dbNames get() = db?.names.orEmpty().map { it.name.trim() }.distinctBy { it.lowercase() }
    private val known get() = contactName != null || bank != null || lookalikeOf != null

    val technical get() = Numbers.technical(raw)
    val withheld get() = Numbers.isWithheld(raw)
    val title: String get() = contactName ?: bank?.bank ?: networkLabel ?: (tgName ?: dbName?.name)?.takeIf { lookalikeOf == null } ?: technical
    /** Строка под названием: метка + полный номер. */
    val subtitle: String
        get() = listOfNotNull(
            when {
                lookalikeOf != null -> "Похож на номер банка «$lookalikeOf»"
                bank != null && contactName == null -> "Банк · " + bank.role
                contactName != null && bank != null -> bank.bank
                else -> null
            },
            if (known) null else when (verdict?.level) {
                Level.SPAM -> "Спам: " + (db?.rep?.let { r -> "${r.neg} жалоб" + (r.category?.let { c -> ", $c" } ?: "") } ?: "по базе")
                Level.SUSPICIOUS -> "Есть жалобы" + (db?.rep?.category?.let { c -> ": $c" } ?: "")
                else -> null
            },
            if (known || tgName == null) null else "имя из Telegram",
            if (known) null else dbName?.takeIf { tgName == null }?.let { n -> "справочник " + SHORT[n.source].orEmpty() + if (dbNames.size > 1) " · ещё ${dbNames.size - 1}" else "" },
            if (known) null else db?.takeIf { it.disposable }?.let { "одноразовый номер" },
            networkLabel?.takeIf { it != title }?.let { "Оператор: $it" },
            plan?.takeIf { contactName == null && bank == null && lookalikeOf == null }?.let { it.operator + " · " + it.region },
            technical.takeIf { it != title },
        ).joinToString(" · ")

    fun facts(): List<Pair<String, String>> = buildList {
        add("Номер, как пришёл" to if (withheld) "скрыт" else "«$raw»")
        add("Полный номер" to technical)
        Numbers.e164(raw)?.let { add("Международный формат" to it) }
        add("Тип" to when { withheld -> "номер скрыт"; Numbers.isShort(raw) -> "короткий номер"; else -> "телефонный номер" })
        contactName?.let { add("Контакт" to it) }
        if (hidden) add("Скрытый контакт" to "хранится только в звонилке, другим приложениям не виден")
        networkLabel?.let { add("Подпись оператора" to it) }
        plan?.let {
            add("Диапазон выдан" to it.operator + if (it.mobile) " (мобильный)" else " (городской)")
            add("Регион по реестру" to it.region)
            add("Реестр нумерации" to listOfNotNull("Минцифры", NumPlan.dataDate?.let { d -> "на $d" }).joinToString(" ") + ". Номер мог быть перенесён к другому оператору.")
        }
        bank?.let { add("Банк" to it.bank); add("Что за номер" to it.role); if (it.src.isNotBlank()) add("Источник справочника" to it.src) }
        lookalikeOf?.let { add("Похож на" to "$it (не совпадает с официальным номером)") }
        if (bank == null && lookalikeOf == null && contactName == null && !withheld) add("Справочник банков" to "не найден")
        if (userHidden) add("Ваше правило" to "звонит без звука, в «Тихих»")
        tgName?.let { add("Telegram" to it + (tg?.username?.let { u -> " · @$u" } ?: "") + " — так человек подписался сам") }
        db?.let { h ->
            verdict?.takeIf { it.level != Level.NEUTRAL }?.let { v ->
                add("Вывод по базам" to (when (v.level) { Level.SPAM -> "спам"; Level.SUSPICIOUS -> "есть жалобы"; Level.SAFE -> "ваше разрешение"; else -> "" }) + " — " + v.reason)
            }
            for (r in h.results) if (r.status == SourceStatus.FOUND) {
                val src = SHORT[r.sourceId] ?: r.title
                when (r.kind) {
                    SourceKind.NAME -> for (n in r.names) add("Название · $src" to listOfNotNull(n.name, n.note,
                        n.status?.let { s -> if (s == OrgStatus.REVOKED) (if (n.source == "N06") "лицензия отозвана" else "исключена из реестра") else "действующая" }, n.recordDate?.let { d -> "запись от $d" }).joinToString(" · "))
                    SourceKind.REPUTATION -> r.rep?.let { p -> add("Оценки · $src" to listOfNotNull("плохих ${p.neg}, хороших ${p.pos}" + (if (p.neutral > 0) ", нейтральных ${p.neutral}" else ""),
                        p.category, r.snapshotDate?.let { d -> "база на $d" }, r.upstream?.let { u -> "копия $u" }).joinToString(" · ")) }
                    SourceKind.FLAG -> add("Признак · $src" to listOfNotNull("одноразовый номер для приёма SMS", r.recordDate?.let { d -> "с $d" }).joinToString(" · "))
                    SourceKind.MASK -> for (m in r.masks) add("Маска · $src" to m.list + ": " + m.pattern)
                }
            }
        }
    }

    companion object {
        /**
         * Порядок надёжности справочников: справочные номера с официальных сайтов, Банк России (банки, затем реестры
         * финансового рынка), ФССП, ФНС, открытые данные Москвы, Wikidata, AllThePlaces, OSM, подписи YACB.
         */
        val NAME_ORDER = listOf("N12", "N06", "N08", "N09", "N10", "N11", "N05", "N04", "N01", "N07")
        val SHORT = mapOf("F01" to "YACB", "F02" to "spam-db", "F04" to "CallFilter", "F05" to "iP1SMS", "N01" to "OpenStreetMap",
            "N04" to "AllThePlaces", "N05" to "Wikidata", "N06" to "Банк России", "N07" to "YACB", "N08" to "реестры ЦБ",
            "N09" to "ФССП", "N10" to "ФНС", "N11" to "data.mos.ru", "N12" to "офиц. сайт")
    }
}

/** Найденный по номеру контакт. hidden — из скрытых (id отрицательный). */
data class ContactRef(val name: String, val id: Long, val lookup: String?, val photo: String?, val hidden: Boolean = false)

/** Чистая логика выбора контакта: проверяется юнит-тестами без Android. */
object ContactResolver {
    /**
     * Сначала системная книга; если там номера нет — скрытые контакты (тот же ключ Numbers.key).
     * photoUri — ссылка на фото скрытого контакта (в приложении — HiddenContacts.photoUri).
     */
    fun resolve(raw: String?, system: (String) -> ContactRef?, hidden: HiddenContactStore?,
                photoUri: (app.phoneapps.calls.data.HiddenContact) -> String? = { null }): ContactRef? {
        if (Numbers.isWithheld(raw)) return null
        system(raw!!)?.let { return it }
        val h = hidden?.find(raw) ?: return null
        return ContactRef(h.name, h.id, null, photoUri(h), hidden = true)
    }
}

class Identify(private val ctx: Context, private val book: BankBook, private val store: LocalStore) {
    /** Найденные контакты. Промахи помним недолго: новый контакт должен опознаваться сразу, а список звонков — не дёргать книгу на каждый кадр. */
    private val cache = HashMap<String, ContactRef>()
    private val misses = HashMap<String, Long>()

    fun canReadContacts() = app.phoneapps.calls.BuildConfig.DEMO || ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Контакт по номеру: системный, иначе скрытый. Скрытые не кешируются здесь: их индекс и так в памяти. */
    private fun contact(raw: String): ContactRef? =
        ContactResolver.resolve(raw, ::systemContact, HiddenContacts.storeOrNull) { HiddenContacts.photoUri(it) }

    private fun systemContact(raw: String): ContactRef? {
        // Демо-сборка: вымышленные контакты (и скрытый среди них) вместо книги телефона.
        if (app.phoneapps.calls.BuildConfig.DEMO) return if (Numbers.isWithheld(raw)) null else app.phoneapps.calls.demo.DemoMode.contact(raw)
        if (Numbers.isWithheld(raw) || !canReadContacts()) return null
        val k = cacheKey(raw)
        synchronized(cache) {
            cache[k]?.let { return it }
            misses[k]?.let { if (System.currentTimeMillis() - it < MISS_TTL_MS) return null }
        }
        val c = runCatching {
            ctx.contentResolver.query(
                Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(raw)),
                arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup._ID, PhoneLookup.LOOKUP_KEY, PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null,
            )?.use { if (it.moveToFirst()) ContactRef(it.getString(0), it.getLong(1), it.getString(2), it.getString(3)) else null }
        }.getOrNull()
        synchronized(cache) { if (c != null) { cache[k] = c; misses.remove(k) } else misses[k] = System.currentTimeMillis() }
        return c
    }

    fun clearCache() = synchronized(cache) { cache.clear(); misses.clear() }

    /** Спрашивать ли имя у «Определителя» (настройка «Имена из Telegram»). */
    @Volatile var tgEnabled: Boolean = true

    /** askTg=false — имя из Telegram только из кеша, без нового запроса (для длинных списков: бережём лимит 20 в час). */
    fun info(raw: String?, networkLabel: String? = null, hidden: Set<String>? = null, askTg: Boolean = true): CallerInfo {
        val r = raw.orEmpty()
        val c = contact(r)
        val bank = book.find(r)
        return CallerInfo(
            raw = r, contactName = c?.name, contactId = c?.id, lookupKey = c?.lookup, photoUri = c?.photo,
            bank = bank, lookalikeOf = if (c == null) book.lookalike(r) else null,
            userHidden = !Numbers.isWithheld(r) && Numbers.key(r) in (hidden ?: store.hiddenKeys()),
            networkLabel = networkLabel?.trim()?.takeIf { it.isNotEmpty() && Numbers.key(it) != Numbers.key(r) },
            plan = if (Numbers.isWithheld(r)) null else runCatching { NumPlan.lookup(r) }.getOrNull(),
            db = if (c != null || Numbers.isWithheld(r)) null
                else (if (app.phoneapps.calls.BuildConfig.DEMO) app.phoneapps.calls.demo.DemoMode.db(r) else null) ?: runCatching { PhoneDb.lookup(r) }.getOrNull(),
            tg = if (c != null || Numbers.isWithheld(r) || !tgEnabled) null else Numbers.e164(r)?.let { e ->
                runCatching { app.phoneapps.calls.data.TelegramNames.lookup(ctx, e.removePrefix("+"), askTg) }.getOrNull() },
            hidden = c?.hidden == true,
        )
    }

    companion object {
        private const val MISS_TTL_MS = 30_000L
        /** Ключ кеша контактов: короткий номер с «+» и без — разные номера («+900» и «900»). */
        fun cacheKey(raw: String): String = Numbers.key(raw).let { k -> if (k.length <= 6 && raw.trim().startsWith("+")) "+$k" else k }
    }
}

package app.phoneapps.calls.smart

import android.content.Context
import android.content.res.AssetManager
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.CRC32

/*
 * Офлайн-база сведений о номерах (assets/phonedb/<ID>.bin + assets/phonedb_manifest.json).
 *
 * Виды сведений никогда не превращаются друг в друга:
 *  - REPUTATION: оценки и категория из базы отзывов (F01 YACB; F02 — зеркало того же YACB);
 *  - NAME: справочные названия (N01 OSM, N04 AllThePlaces, N05 Wikidata, N06 Банк России, N07 подписи YACB,
 *    N08 реестры финансового рынка Банка России, N09 ФССП, N10 ФНС, N11 открытые данные Москвы, N12 справочные номера
 *    с официальных сайтов);
 *    название НИКОГДА не означает «безопасно»;
 *  - FLAG: признаки (F05 одноразовый номер), сами по себе не спам;
 *  - MASK: префиксные правила (F04 CallFilter) с разрешающими исключениями своего списка.
 *
 * Каждый слой — отдельный файл, его можно заменить или удалить независимо: битый или отсутствующий
 * слой получает статус UNAVAILABLE, остальные работают.
 */

enum class SourceKind { REPUTATION, NAME, FLAG, MASK }
enum class SourceStatus { FOUND, NOT_FOUND, UNAVAILABLE }
enum class OrgStatus { ACTIVE, REVOKED }

data class Rep(
    val pos: Int, val neg: Int, val neutral: Int,
    val category: String?, val source: String,
    val categoryCode: Int = 0, val upstream: String? = null,
)

data class SourcedName(
    val name: String, val source: String, val note: String?,
    val evidence: String? = null, val recordDate: String? = null, val status: OrgStatus? = null,
)

data class MaskHit(val list: String, val pattern: String, val strict: Boolean, val source: String)

data class SourceResult(
    val sourceId: String,
    val title: String,
    val kind: SourceKind,
    val status: SourceStatus,
    val names: List<SourcedName> = emptyList(),
    val rep: Rep? = null,
    val category: String? = null,
    /** Дата исходной записи, если источник её даёт (не дата скачивания). */
    val recordDate: String? = null,
    /** Дата снимка источника из манифеста. */
    val snapshotDate: String? = null,
    val evidence: String? = null,
    /** Первоисточник: записи с одинаковым upstream не считаются независимыми подтверждениями. */
    val upstream: String? = null,
    val masks: List<MaskHit> = emptyList(),
    val flag: Boolean = false,
    /** Технические подробности (почему слой недоступен и т.п.). */
    val detail: String? = null,
)

/** Всё найденное по номеру, по источникам. [number] — «+7XXXXXXXXXX». */
data class DbHit(val number: String, val results: List<SourceResult>) {
    /** Оценки из всех найденных слоёв репутации (по порядку манифеста: основной источник первым). */
    val reps: List<Rep> get() = results.mapNotNull { if (it.status == SourceStatus.FOUND) it.rep else null }
    val rep: Rep? get() = reps.firstOrNull()
    val names: List<SourcedName> get() = results.filter { it.kind == SourceKind.NAME }.flatMap { it.names }
    val disposable: Boolean get() = results.any { it.kind == SourceKind.FLAG && it.status == SourceStatus.FOUND && it.flag }
    val maskHits: List<MaskHit> get() = results.flatMap { it.masks }
    val masks: List<String> get() = maskHits.map { it.list + ": " + it.pattern }
}

enum class Level { SAFE, NEUTRAL, SUSPICIOUS, SPAM }
data class Verdict(val level: Level, val reason: String)

enum class PersonalDecision { ALLOW, DENY }

/** Личные разрешения и запреты пользователя; всегда важнее любой базы. Ключ — 10 цифр без +7/8. */
fun interface PersonalRules {
    fun decide(national10: String): PersonalDecision?

    companion object {
        val NONE = PersonalRules { null }
    }
}

/**
 * Осторожный вывод. SPAM — только при neg ≥ 5 и neg ≥ 3×pos; SUSPICIOUS — при neg > pos и neg ≥ 2
 * или при строгой маске без исключения. Одноразовый номер и справочное название вердикт не меняют.
 * Зеркала одного первоисточника (одинаковый upstream) учитываются один раз.
 * SAFE ставится только личным правилом пользователя.
 */
fun DbHit.verdict(rules: PersonalRules = PersonalRules.NONE): Verdict {
    when (rules.decide(number.removePrefix("+7"))) {
        PersonalDecision.ALLOW -> return Verdict(Level.SAFE, "Ваше правило: номер разрешён")
        PersonalDecision.DENY -> return Verdict(Level.SPAM, "Ваше правило: номер запрещён")
        null -> {}
    }
    // Одна оценка на независимый первоисточник: первая по порядку манифеста.
    val independent = LinkedHashMap<String, Rep>()
    for (r in reps) independent.putIfAbsent(r.upstream ?: r.source, r)
    var level = Level.NEUTRAL
    val why = ArrayList<String>()
    for ((up, r) in independent) {
        val l = when {
            r.neg >= 5 && r.neg >= 3 * r.pos -> Level.SPAM
            r.neg > r.pos && r.neg >= 2 -> Level.SUSPICIOUS
            else -> Level.NEUTRAL
        }
        if (l > level) level = l
        val cat = r.category?.let { ", категория «$it»" } ?: ""
        why += "$up: −${r.neg} / +${r.pos}$cat"
    }
    val strict = maskHits.filter { it.strict }
    if (strict.isNotEmpty()) {
        if (level < Level.SUSPICIOUS) level = Level.SUSPICIOUS
        why += "маска «" + strict.first().list + "»: " + strict.first().pattern
    }
    if (disposable) why += "одноразовый номер (сам по себе не спам)"
    if (names.isNotEmpty()) why += "есть в справочнике (не доказывает, кто звонит)"
    return Verdict(level, if (why.isEmpty()) "Нет сведений в офлайн-базе" else why.joinToString("; "))
}

/** Сведения о слое для экрана источников и диагностики. */
data class LayerInfo(
    val id: String, val title: String, val kind: SourceKind, val status: SourceStatus,
    val records: Int, val snapshotDate: String?, val upstream: String?, val detail: String?,
)

object PhoneDb {
    const val MANIFEST = "phonedb_manifest.json"
    const val SCHEMA = 1

    /** Категории YACB (LibPhoneNumberInfo, NumberCategory.java). */
    val CATEGORY: Map<Int, String> = mapOf(
        0 to "нет категории", 1 to "телемаркетинг", 2 to "коллекторы", 3 to "молчащий звонок",
        4 to "назойливые звонки", 5 to "нежелательный звонок", 6 to "колл-центр", 7 to "факс",
        8 to "некоммерческая организация", 9 to "политика", 10 to "мошенники", 11 to "розыгрыш",
        12 to "SMS", 13 to "опросы", 14 to "другое", 15 to "финансовые услуги", 16 to "компания",
        17 to "сервис", 18 to "роботы (автообзвон)",
        100 to "безопасный: частное лицо", 101 to "безопасный: компания", 102 to "безопасный: некоммерческая организация",
    )

    private val DEFAULT_IDS = listOf("F01", "F02", "F04", "F05", "N01", "N04", "N05", "N06", "N07", "N08", "N09", "N10", "N11", "N12")

    @Volatile private var opener: ((String) -> ByteBuffer?)? = null
    @Volatile private var db: Loaded? = null
    private val lock = Any()

    /** Запомнить источник файлов; сама загрузка — лениво, при первом обращении. */
    fun init(ctx: Context) {
        val am = ctx.applicationContext.assets
        setOpener { name -> openAsset(am, name) }
    }

    /** Для тестов и вручную импортированных пакетов: каталог с phonedb_manifest.json и phonedb/. */
    fun initFromDir(dir: File) = setOpener { name -> openFile(File(dir, name)) }

    private fun setOpener(o: (String) -> ByteBuffer?) = synchronized(lock) { opener = o; db = null }

    /** 10 цифр российского номера (+7 3xx/4xx/8xx/9xx) или null. */
    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val t = raw.trim()
        val d = StringBuilder(12)
        for (c in t) if (c in '0'..'9') { d.append(c); if (d.length > 11) return null }
        val n = when {
            t.startsWith("+") -> if (d.length == 11 && d[0] == '7') d.substring(1) else null
            d.length == 11 && (d[0] == '7' || d[0] == '8') -> d.substring(1)
            d.length == 10 -> d.toString()
            else -> null
        } ?: return null
        return if (n[0] == '3' || n[0] == '4' || n[0] == '8' || n[0] == '9') n else null
    }

    /** null — номер не российский 10-значный (короткий, иностранный, скрытый). */
    fun lookup(raw: String): DbHit? {
        val n = normalize(raw) ?: return null
        val key = n.toLong()
        return DbHit("+7$n", loaded().layers.map { it.lookup(key, n) })
    }

    fun layers(): List<LayerInfo> = loaded().layers.map { it.info() }

    /** Полная проверка SHA-256 слоёв по манифесту (медленно: читает файлы целиком). */
    fun verify(): Map<String, Boolean> = loaded().layers.associate { it.meta.id to it.verifySha() }

    private fun loaded(): Loaded {
        db?.let { return it }
        synchronized(lock) {
            db?.let { return it }
            val o = opener ?: error("PhoneDb.init() не вызван")
            return Loaded.load(o).also { db = it }
        }
    }

    // ---------- файлы ----------

    private fun openAsset(am: AssetManager, name: String): ByteBuffer? =
        try {
            am.openFd(name).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
                }
            }
        } catch (_: Exception) {
            // Сжатый asset нельзя отобразить в память: читаем целиком.
            try { am.open(name).use { ByteBuffer.wrap(it.readBytes()) } } catch (_: Exception) { null }
        }

    private fun openFile(f: File): ByteBuffer? =
        try {
            if (!f.isFile) null else RandomAccessFile(f, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        } catch (_: Exception) { null }

    // ---------- манифест ----------

    internal class Meta(
        val id: String, val title: String, val kind: SourceKind, val layerFile: String?, val sha256: String?,
        val snapshot: String?, val upstream: String?, val evidenceUrl: String?, val status: String, val reason: String?,
    )

    private fun parseManifest(o: (String) -> ByteBuffer?): List<Meta> {
        val buf = o(MANIFEST) ?: return defaults()
        return try {
            val bytes = ByteArray(buf.remaining()); buf.duplicate().get(bytes)
            val arr = JSONObject(String(bytes, Charsets.UTF_8)).getJSONArray("sources")
            List(arr.length()) { i ->
                val s = arr.getJSONObject(i)
                fun str(k: String) = if (!s.has(k) || s.isNull(k)) null else s.optString(k).ifBlank { null }
                Meta(
                    id = s.getString("id"), title = str("title") ?: s.getString("id"),
                    kind = runCatching { SourceKind.valueOf(s.getString("kind")) }.getOrDefault(SourceKind.NAME),
                    layerFile = str("layer_file"), sha256 = str("layer_sha256"), snapshot = str("snapshot_date"),
                    upstream = str("upstream"), evidenceUrl = str("evidence_url_template"),
                    status = str("status") ?: "ok", reason = str("status_reason"),
                )
            }
        } catch (_: Exception) {
            defaults()
        }
    }

    /** Без манифеста (потерян или повреждён) — известные слои по умолчанию, без дат и заголовков. */
    private fun defaults() = DEFAULT_IDS.map { id ->
        val kind = when (id) { "F01", "F02" -> SourceKind.REPUTATION; "F04" -> SourceKind.MASK; "F05" -> SourceKind.FLAG; else -> SourceKind.NAME }
        val file = if (id == "F04") "phonedb/F04.tsv" else "phonedb/$id.bin"
        Meta(id, id, kind, file, null, null, if (id == "F01" || id == "F02" || id == "N07") "YACB" else null, null, "ok", null)
    }

    private class Loaded(val layers: List<LayerBase>) {
        companion object {
            fun load(o: (String) -> ByteBuffer?): Loaded = Loaded(parseManifest(o).map { m ->
                when {
                    m.status != "ok" || m.layerFile == null -> Missing(m, m.reason ?: "слой не входит в пакет")
                    m.kind == SourceKind.MASK -> MaskLayer.open(m, o)
                    else -> BinLayer.open(m, o)
                }
            })
        }
    }

    // ---------- слои ----------

    internal abstract class LayerBase(val meta: Meta) {
        abstract fun lookup(key: Long, national: String): SourceResult
        abstract fun info(): LayerInfo
        open fun verifySha(): Boolean = false
        protected fun result(status: SourceStatus, detail: String? = null) =
            SourceResult(meta.id, meta.title, meta.kind, status, snapshotDate = meta.snapshot, upstream = meta.upstream, detail = detail)
    }

    private class Missing(meta: Meta, val why: String) : LayerBase(meta) {
        override fun lookup(key: Long, national: String) = result(SourceStatus.UNAVAILABLE, why)
        override fun info() = LayerInfo(meta.id, meta.title, meta.kind, SourceStatus.UNAVAILABLE, 0, meta.snapshot, meta.upstream, why)
    }

    /**
     * Бинарный слой схемы 1 (little-endian): заголовок 64 байта с CRC32, индекс блоков (первый номер + смещение),
     * блоки по 64 номера с дельта-varint, палитра оценок (REP), таблица строк со смещениями (NAME/FLAG).
     * Читается прямо из отображённого в память файла; объектов на записи не создаётся.
     */
    private class BinLayer(meta: Meta, private val b: ByteBuffer) : LayerBase(meta) {
        private val kind = b.get(6).toInt()
        private val keyCount = b.getInt(8)
        private val nBlocks = b.getInt(20)
        private val indexOff = b.getInt(24)
        private val blocksOff = b.getInt(28)
        private val palOff = b.getInt(32)
        private val palCount = b.getInt(36)
        private val strOff = b.getInt(40)
        private val strCount = b.getInt(44)
        private val blocksEnd = if (palOff != 0) palOff else strOff
        private val blobOff = strOff + 4 * (strCount + 1)
        @Volatile private var broken: String? = null

        companion object {
            fun open(m: Meta, o: (String) -> ByteBuffer?): LayerBase {
                val raw = try { o(m.layerFile!!) } catch (_: Exception) { null } ?: return Missing(m, "файл слоя не найден: ${m.layerFile}")
                return try {
                    val b = raw.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    check(b.capacity() >= 64) { "файл короче заголовка" }
                    val head = ByteArray(52); b.duplicate().apply { position(0) }.get(head)
                    check(String(head, 0, 4, Charsets.US_ASCII) == "PDB1") { "неверная сигнатура" }
                    val crc = CRC32().apply { update(head) }.value.toInt()
                    check(crc == b.getInt(52)) { "контрольная сумма заголовка не сходится" }
                    check(b.getShort(4).toInt() == SCHEMA) { "схема ${b.getShort(4)} не поддерживается" }
                    check(b.getInt(48) == b.capacity()) { "размер файла ${b.capacity()} ≠ ${b.getInt(48)}" }
                    val sid = ByteArray(8).also { b.duplicate().apply { position(56) }.get(it) }.toString(Charsets.US_ASCII).trimEnd('\u0000')
                    check(sid == m.id) { "в файле слой $sid вместо ${m.id}" }
                    val expectKind = when (m.kind) { SourceKind.REPUTATION -> 0; SourceKind.NAME -> 1; SourceKind.FLAG -> 2; SourceKind.MASK -> -1 }
                    check(b.get(6).toInt() == expectKind) { "тип слоя не совпадает с манифестом" }
                    check(b.getInt(24) == 64 && b.getInt(28) == 64 + 12 * b.getInt(20)) { "неверная таблица блоков" }
                    val pal = b.getInt(32); val str = b.getInt(40)
                    check((pal == 0 || pal + 5 * b.getInt(36) == str) && str + 4 * (b.getInt(44) + 1) <= b.capacity()) { "неверные смещения" }
                    BinLayer(m, b)
                } catch (e: Exception) {
                    Missing(m, "слой повреждён: ${e.message}")
                }
            }
        }

        override fun info() = LayerInfo(meta.id, meta.title, meta.kind, if (broken == null) SourceStatus.FOUND else SourceStatus.UNAVAILABLE, keyCount, meta.snapshot, meta.upstream, broken)

        override fun verifySha(): Boolean {
            val want = meta.sha256 ?: return false
            val md = MessageDigest.getInstance("SHA-256")
            md.update(b.duplicate().apply { position(0) })
            return md.digest().joinToString("") { "%02x".format(it) } == want
        }

        override fun lookup(key: Long, national: String): SourceResult {
            broken?.let { return result(SourceStatus.UNAVAILABLE, it) }
            return try {
                val p = find(key)
                if (p < 0) result(SourceStatus.NOT_FOUND) else decode(p)
            } catch (e: Exception) {
                val why = "ошибка чтения слоя: ${e.javaClass.simpleName}"
                broken = why
                result(SourceStatus.UNAVAILABLE, why)
            }
        }

        /** Позиция данных записи или -1. */
        private fun find(key: Long): Int {
            if (nBlocks == 0) return -1
            var lo = 0; var hi = nBlocks - 1; var blk = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (b.getLong(indexOff + 12 * mid) <= key) { blk = mid; lo = mid + 1 } else hi = mid - 1
            }
            if (blk < 0) return -1
            val c = Cur(blocksOff + b.getInt(indexOff + 12 * blk + 8))
            val end = if (blk + 1 < nBlocks) blocksOff + b.getInt(indexOff + 12 * (blk + 1) + 8) else blocksEnd
            var k = b.getLong(indexOff + 12 * blk)
            while (c.p < end) {
                k += c.varint()
                if (k == key) return c.p
                if (k > key) return -1
                skip(c)
            }
            return -1
        }

        private fun skip(c: Cur) {
            when (kind) {
                0 -> c.varint()
                1 -> { val n = c.varint().toInt(); repeat(n) { c.varint(); c.varint(); c.varint(); c.varint(); c.p++ } }
                else -> { c.varint(); c.varint() }
            }
        }

        private fun decode(p: Int): SourceResult {
            val c = Cur(p)
            return when (kind) {
                0 -> {
                    val i = c.varint().toInt()
                    require(i in 0 until palCount) { "палитра" }
                    val q = palOff + 5 * i
                    val code = b.get(q + 4).toInt() and 0xFF
                    val label = if (code == 0) null else CATEGORY[code] ?: "код $code"
                    val rep = Rep(b.get(q).toInt() and 0xFF, b.get(q + 1).toInt() and 0xFF, b.get(q + 2).toInt() and 0xFF, label, meta.id, code, meta.upstream)
                    result(SourceStatus.FOUND).copy(rep = rep, category = label)
                }
                1 -> {
                    val n = c.varint().toInt()
                    val names = ArrayList<SourcedName>(n)
                    repeat(n) {
                        val name = str(c.varint().toInt()) ?: ""
                        val note = str(c.varint().toInt() - 1)
                        val ev = str(c.varint().toInt() - 1)
                        val date = str(c.varint().toInt() - 1)
                        val st = when (b.get(c.p++).toInt()) { 1 -> OrgStatus.ACTIVE; 2 -> OrgStatus.REVOKED; else -> null }
                        names += SourcedName(name, meta.id, note, evidence(ev), date, st)
                    }
                    result(SourceStatus.FOUND).copy(names = names, recordDate = names.firstOrNull()?.recordDate, evidence = names.firstOrNull()?.evidence)
                }
                else -> {
                    val date = str(c.varint().toInt() - 1)
                    val note = str(c.varint().toInt() - 1)
                    result(SourceStatus.FOUND).copy(flag = true, recordDate = date, detail = note)
                }
            }
        }

        private fun evidence(ev: String?): String? = when {
            ev == null -> null
            ev.startsWith("http") || meta.evidenceUrl == null -> ev
            else -> meta.evidenceUrl.replace("{}", ev)
        }

        private fun str(i: Int): String? {
            if (i < 0) return null
            require(i < strCount) { "строка $i вне таблицы" }
            val s = b.getInt(strOff + 4 * i); val e = b.getInt(strOff + 4 * (i + 1))
            val bytes = ByteArray(e - s)
            for (j in bytes.indices) bytes[j] = b.get(blobOff + s + j)
            return String(bytes, Charsets.UTF_8)
        }

        private inner class Cur(var p: Int) {
            fun varint(): Long {
                var r = 0L; var shift = 0
                while (true) {
                    val x = b.get(p++).toInt()
                    r = r or ((x and 0x7F).toLong() shl shift)
                    if (x and 0x80 == 0) return r
                    shift += 7
                    require(shift < 64) { "varint" }
                }
            }
        }
    }

    /**
     * Маски F04: строки «список<TAB>D|A<TAB>шаблон<TAB>строгая(0/1)», шаблон — начало 10-значного номера
     * (без +7), «?» — любая цифра. D — маска списка, A — разрешающее исключение: оно отменяет маски ТОГО ЖЕ списка.
     */
    internal class MaskLayer(meta: Meta, rules: List<Rule>, private val file: ByteArray? = null) : LayerBase(meta) {
        class Rule(val list: String, val allow: Boolean, val pattern: String, val strict: Boolean)

        private val byHead = HashMap<String, MutableList<Rule>>()
        private val loose = ArrayList<Rule>()
        private val count = rules.size

        init {
            for (r in rules) {
                val head = r.pattern.take(3)
                if (head.length == 3 && '?' !in head) byHead.getOrPut(head) { ArrayList() } += r else loose += r
            }
        }

        companion object {
            fun open(m: Meta, o: (String) -> ByteBuffer?): LayerBase {
                val buf = o(m.layerFile!!) ?: return Missing(m, "файл масок не найден: ${m.layerFile}")
                return try {
                    val bytes = ByteArray(buf.remaining()); buf.duplicate().get(bytes)
                    MaskLayer(m, parse(String(bytes, Charsets.UTF_8)), bytes)
                } catch (e: Exception) { Missing(m, "файл масок повреждён: ${e.message}") }
            }

            /** Разбор вручную, без split: файл на десятки тысяч строк читается при первом поиске номера (то есть на звонке). */
            fun parse(text: String): List<Rule> {
                val out = ArrayList<Rule>(text.length / 16)
                val lists = HashMap<String, String>() // одна строка на имя списка
                var i = 0
                val n = text.length
                while (i < n) {
                    var end = text.indexOf('\n', i); if (end < 0) end = n
                    var e = end; if (e > i && text[e - 1] == '\r') e--
                    if (e > i && text[i] != '#' && text.substring(i, e).isNotBlank()) {
                        val t1 = text.indexOf('\t', i).takeIf { it in i until e } ?: throw IllegalArgumentException("строка «${text.substring(i, e)}»")
                        val t2 = text.indexOf('\t', t1 + 1).takeIf { it in t1 + 1 until e } ?: throw IllegalArgumentException("строка «${text.substring(i, e)}»")
                        val t3 = text.indexOf('\t', t2 + 1).let { if (it in t2 + 1 until e) it else e }
                        require(t2 - t1 == 2 && (text[t1 + 1] == 'D' || text[t1 + 1] == 'A')) { "строка «${text.substring(i, e)}»" }
                        val pat = text.substring(t2 + 1, t3).trim()
                        require(pat.isNotEmpty() && pat.length <= 10 && pat.all { it in '0'..'9' || it == '?' }) { "шаблон «$pat»" }
                        val list = text.substring(i, t1).let { lists.getOrPut(it) { it } }
                        val strict = t3 < e && text.substring(t3 + 1, e).trim() == "1"
                        out += Rule(list, text[t1 + 1] == 'A', pat, strict)
                    }
                    i = end + 1
                }
                return out
            }

            fun matches(pattern: String, national: String): Boolean {
                if (pattern.length > national.length) return false
                for (i in pattern.indices) if (pattern[i] != '?' && pattern[i] != national[i]) return false
                return true
            }
        }

        override fun verifySha(): Boolean {
            val want = meta.sha256 ?: return false
            val f = file ?: return false
            return MessageDigest.getInstance("SHA-256").digest(f).joinToString("") { "%02x".format(it) } == want
        }

        fun hits(national: String): List<MaskHit> {
            val head = byHead[national.take(3)]
            val m = ArrayList<Rule>()
            head?.forEach { if (matches(it.pattern, national)) m += it }
            loose.forEach { if (matches(it.pattern, national)) m += it }
            if (m.isEmpty()) return emptyList()
            val excepted = m.filter { it.allow }.map { it.list }.toSet()
            return m.filter { !it.allow && it.list !in excepted }.map { MaskHit(it.list, it.pattern, it.strict, meta.id) }
        }

        override fun lookup(key: Long, national: String): SourceResult {
            val h = hits(national)
            return if (h.isEmpty()) result(SourceStatus.NOT_FOUND) else result(SourceStatus.FOUND).copy(masks = h)
        }

        override fun info() = LayerInfo(meta.id, meta.title, meta.kind, SourceStatus.FOUND, count, meta.snapshot, meta.upstream, null)
    }
}

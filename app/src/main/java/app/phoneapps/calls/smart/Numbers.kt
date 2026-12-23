package app.phoneapps.calls.smart

import org.json.JSONObject

/** Чистые функции номеров: без Android, проверяются юнит-тестами. */
object Numbers {
    /**
     * Ключ сравнения: только цифры. Российские 8XXXXXXXXXX, 7XXXXXXXXXX и +7XXXXXXXXXX — одно и то же
     * (последние 10 цифр). Остальные международные номера (+86…, +81…) остаются полными,
     * иначе +868005555550 совпал бы с горячей линией 8 800 555-55-50, а +819012345678 — с +7 901 234-56-78.
     */
    fun key(raw: String?): String {
        val t = raw.orEmpty().trim()
        val d = t.filter { it.isDigit() }
        if (d.length != 11) return d
        val ru = if (t.startsWith("+")) d[0] == '7' else d[0] == '7' || d[0] == '8'
        return if (ru) d.takeLast(10) else d
    }

    /** Ключ (key) → номер для показа и поиска: 10 цифр — российский, длиннее — международный, короче — как есть. */
    fun fromKey(k: String): String = when { k.length == 10 -> "+7$k"; k.length > 10 -> "+$k"; else -> k }

    fun isWithheld(raw: String?) = raw.isNullOrBlank() || key(raw).isEmpty()

    /**
     * Номер из чужой ссылки tel: или намерения «Набрать»: остаются только цифры и + * # , ;
     * (паузы p и w — как , и ;). Пробелы, буквы, невидимые символы направления текста и управляющие символы убираются.
     */
    fun cleanDial(raw: String?): String = buildString {
        for (ch in raw.orEmpty()) when {
            ch in '0'..'9' || ch in "+*#,;" -> append(ch)
            ch.isDigit() -> append('0' + ch.digitToInt()) // цифры других письменностей — обычными
            ch == 'p' || ch == 'P' -> append(',')
            ch == 'w' || ch == 'W' -> append(';')
        }
    }

    /**
     * Служебный код оператора (USSD/MMI: «*21*…#» — переадресация, «#31#» и т. п.), а не номер телефона:
     * начинается с * или # либо содержит #. Такой код из чужой ссылки набираем только после отдельного подтверждения.
     */
    fun isServiceCode(n: String?): Boolean { val t = n.orEmpty().trim(); return t.startsWith('*') || t.startsWith('#') || '#' in t }

    private val CALLABLE = Regex("^\\+?[0-9]{1,15}$")

    /** Номер для звонка без набора («Перезвонить» из уведомления): без пробелов, скобок, точек и дефисов ровно ^\+?[0-9]{1,15}$, иначе null. */
    fun callable(raw: String?): String? = raw?.replace(Regex("[\\s().\\-]"), "")?.takeIf { CALLABLE.matches(it) }

    /** Номер и добавочная часть, которую модем наберёт сам после соединения (с первой , или ;). */
    fun splitPostDial(n: String): Pair<String, String> {
        val cut = n.indexOfFirst { it == ',' || it == ';' }
        return if (cut < 0) n to "" else n.substring(0, cut) to n.substring(cut)
    }
    fun isShort(raw: String?) = key(raw).length in 1..6 && !raw.orEmpty().trim().startsWith("+")

    /** Полный технический вид: «+7 999 123-45-67», «900», «+900». */
    fun technical(raw: String?): String {
        if (isWithheld(raw)) return "номер скрыт"
        val t = raw!!.trim()
        val d = t.filter { it.isDigit() }
        val ru = when {
            d.length == 11 && (d[0] == '7' || (d[0] == '8' && !t.startsWith("+"))) -> d.drop(1)
            d.length == 10 && t.startsWith("9") -> d
            else -> null
        }
        return if (ru != null) "+7 ${ru.substring(0, 3)} ${ru.substring(3, 6)}-${ru.substring(6, 8)}-${ru.substring(8)}" else t
    }

    /** Международный вид без пробелов, если номер российский. */
    fun e164(raw: String?): String? {
        val plus = raw.orEmpty().trim().startsWith("+")
        val d = raw.orEmpty().filter { it.isDigit() }
        return when {
            d.length == 11 && (d[0] == '7' || (d[0] == '8' && !plus)) -> "+7" + d.drop(1)
            raw.orEmpty().trim().startsWith("+") && d.length >= 8 -> "+$d"
            else -> null
        }
    }
}

data class BankNumber(val bank: String, val role: String, val src: String, val logo: String? = null)

/** Справочник официальных номеров банков (assets/bank_official.json, тот же, что в SMS-приложении). */
class BankBook(officialJson: String) {
    private val byKey = HashMap<String, BankNumber>()
    private val shorts = ArrayList<Pair<String, String>>() // короткий номер → банк
    /** Названия банков целиком, без пробелов и дефисов («тбанк», «акбарс»), и их значимые слова («сбер», «втб», «альфа»). */
    private val bankFull = HashSet<String>()
    private val bankWords = HashSet<String>()

    init {
        val arr = JSONObject(officialJson).getJSONArray("banks")
        for (i in 0 until arr.length()) {
            val b = arr.getJSONObject(i)
            val bank = b.getString("bank")
            val src = b.optString("src")
            val logo = b.optString("logo").ifBlank { null }
            fun list(f: String) = b.optJSONArray(f)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
            for (s in list("short")) { byKey.putIfAbsent(Numbers.key(s), BankNumber(bank, "короткий номер банка", src, logo)); shorts += s to bank }
            for (p in list("phones")) byKey.putIfAbsent(Numbers.key(p), BankNumber(bank, "горячая линия банка", src, logo))
            for (p in list("callsFrom")) byKey[Numbers.key(p)] = BankNumber(bank, "банк звонит с этого номера", src, logo)
            addName(bank)
        }
    }

    private fun addName(bank: String) {
        fold(bank).filter(Char::isLetterOrDigit).takeIf { it.length >= 3 }?.let { bankFull += it }
        // «СберБанк» → «Сбер Банк»; от слова отрезается «банк» («Газпромбанк» → «газпром»); общие слова не считаются.
        for (w in words(bank.replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " "))) {
            val core = w.removeSuffix("банк").takeIf { it.length >= 3 } ?: w
            if (core.length >= 3 && core !in GENERIC) bankWords += core
        }
    }

    /**
     * Есть ли в имени, которое задал сам звонящий или чужая база, название банка из справочника (или слово «банк»).
     * Регистр, «ё», пробелы, дефисы и латинские буквы-двойники («BTБ», «Cбер») не мешают. Короткие названия («втб», «псб»)
     * считаются только отдельным словом, длинные — и в начале слова («Сбера», «Альфа-Онлайн»).
     */
    fun mentionedIn(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val flat = fold(text).filter(Char::isLetterOrDigit)
        if ("банк" in flat || bankFull.any { it in flat }) return true
        return words(text).any { w -> bankWords.any { b -> w == b || (b.length >= 4 && w.startsWith(b)) } }
    }

    private companion object {
        /** Слова из названий банков, которые сами по себе банк не означают. */
        val GENERIC = setOf("банк", "кб", "кредит", "кредитный", "московский", "русский", "стандарт", "санкт", "петербург", "дом", "рф", "ак", "барс")
        /** Латинские буквы, похожие на русские: подпись «BTБ» должна совпасть с «ВТБ». */
        private val HOMO = "ABCEHKMOPTXYaceopxyk".zip("АВСЕНКМОРТХУасеорхук").toMap()
        fun fold(s: String) = buildString { for (ch in s) append(HOMO[ch] ?: ch) }.lowercase().replace('ё', 'е')
        fun words(s: String) = fold(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    }

    fun find(raw: String?): BankNumber? {
        if (raw.isNullOrBlank()) return null
        // «+900» — не короткий номер 900, а международный вид: такого номера у банка нет.
        if (raw.trim().startsWith("+") && Numbers.key(raw).length <= 6) return null
        return byKey[Numbers.key(raw)]
    }

    /**
     * Номер, похожий на официальный короткий, но другой: 9000, 0900, +900, 7900, 8900, 81000.
     * Обычные мобильные +7 900 … сюда не попадают: это настоящий диапазон операторов.
     */
    fun lookalike(raw: String?): String? {
        if (raw.isNullOrBlank() || find(raw) != null) return null
        val t = raw.trim()
        val d = t.filter { it.isDigit() }
        if (d.isEmpty() || d.length > 7) return null
        for ((s, bank) in shorts) {
            if (d == s && t.startsWith("+")) return bank                       // +900
            if (d.length in s.length + 1..s.length + 2 && (d.startsWith(s) || d.endsWith(s))) return bank // 9000, 0900, 7900, 81000
        }
        return null
    }
}

data class Decision(val silence: Boolean, val reason: String?)

/**
 * Автоматическое решение по входящему звонку. Оно никогда не сбрасывает и не блокирует звонок
 * (сбрасывает только чёрный список, который ведёт сам человек, — RingRules.blocked):
 * в худшем случае он звонит без звука и уходит в «Тихие», где его видно (ТЗ, CALL03).
 */
object Screening {
    fun decide(
        raw: String?, isContact: Boolean, userHidden: Boolean, bank: BankNumber?, lookalikeOf: String?,
        silenceLookalikes: Boolean, silenceUnknown: Boolean, silenceWithheld: Boolean,
    ): Decision = when {
        userHidden -> Decision(true, "Вы скрыли этот номер")
        isContact -> Decision(false, null)
        lookalikeOf != null && silenceLookalikes -> Decision(true, "Похож на номер банка «$lookalikeOf», но не совпадает")
        Numbers.isWithheld(raw) && silenceWithheld -> Decision(true, "Номер скрыт")
        bank != null -> Decision(false, null)
        silenceUnknown -> Decision(true, "Незнакомый номер")
        else -> Decision(false, null)
    }
}

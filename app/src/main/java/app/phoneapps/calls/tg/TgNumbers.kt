package app.phoneapps.calls.tg

/** Номера для поиска в Telegram. Чистые функции без Android, проверяются юнит-тестами. */
object TgNumbers {
    /**
     * Номер в международном виде → только цифры (E.164 без «+»), иначе null.
     * С «+» — 8…15 цифр. Без «+» строка считается уже международной (как её отдаёт звонилка: «79990001234»)
     * и должна иметь 11…15 цифр: местные, короткие и сервисные номера в Telegram не уходят.
     * Российские 8XXXXXXXXXX здесь НЕ переделываются в 7…: без «+» нельзя отличить их от, например, японских 81…;
     * для набранного руками есть [fromUserInput].
     */
    fun normalize(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        if (t.any { !(it.isDigit() || it in ALLOWED) }) return null
        if (t.indexOf('+', 1) >= 0) return null
        val plus = t.startsWith("+")
        val d = t.filter { it in '0'..'9' }
        if (d.length != t.count { it.isDigit() }) return null // не-ASCII цифры (арабские и т. п.)
        if (d.isEmpty() || d[0] == '0') return null
        return when {
            plus && d.length in 8..15 -> d
            !plus && d.length in 11..15 -> d
            else -> null
        }
    }

    /** То, что человек набрал сам (телефон для входа, ручная проверка): 8XXXXXXXXXX и 9XXXXXXXXX считаются российскими. */
    fun fromUserInput(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (!t.startsWith("+")) {
            val d = t.filter { it in '0'..'9' }
            if (t.all { it.isDigit() || it in ALLOWED }) {
                if (d.length == 11 && d[0] == '8') return normalize("+7" + d.drop(1))
                if (d.length == 10 && d[0] == '9') return normalize("+7$d")
            }
        }
        return normalize(t)
    }

    /** Для экрана: «+7 999 000-12-34» для российских, иначе «+<цифры>». */
    fun pretty(d: String): String =
        if (d.length == 11 && d[0] == '7') "+7 ${d.substring(1, 4)} ${d.substring(4, 7)}-${d.substring(7, 9)}-${d.substring(9)}"
        else "+$d"

    private const val ALLOWED = " +-().\u00A0"
}

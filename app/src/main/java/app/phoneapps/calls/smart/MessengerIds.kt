package app.phoneapps.calls.smart

/**
 * Номер телефона из идентификаторов мессенджеров. Чистые функции без Android — проверяются юнит-тестами.
 * Используется только для того, чтобы понять, чья аватарка пришла в уведомлении.
 */
object MessengerIds {
    /** Личный чат WhatsApp: «79990001234@s.whatsapp.net» (старый вид — «@c.us»); после номера бывает «:устройство» или «.агент». */
    private val PERSON_DOMAINS = setOf("s.whatsapp.net", "c.us")
    private val JID_USER = Regex("""^(\d{7,15})(?:[.:]\d+)*$""")

    /**
     * Номер из JID WhatsApp в виде «+79990001234». Группы (@g.us), рассылки и статусы (@broadcast), каналы (@newsletter)
     * и скрытые id (@lid) номера не содержат — для них null.
     */
    fun phoneFromJid(id: String?): String? {
        val t = id?.trim().orEmpty()
        val at = t.lastIndexOf('@')
        if (at <= 0) return null
        if (t.substring(at + 1).lowercase() !in PERSON_DOMAINS) return null
        val user = JID_USER.matchEntire(t.substring(0, at)) ?: return null
        return "+" + user.groupValues[1]
    }

    /** JID группы, рассылки или канала: такое уведомление не про одного человека, его пропускаем целиком. */
    fun isGroupJid(id: String?): Boolean {
        val d = id?.substringAfterLast('@', "")?.lowercase().orEmpty()
        return d == "g.us" || d == "broadcast" || d == "newsletter"
    }

    /**
     * Скрытый id собеседника WhatsApp («235463126347885@lid»): номера в нём нет, и он никак не превращается в номер.
     * По нему видно только, что чат личный и номер придётся искать иначе (по имени контакта).
     */
    fun isLidJid(id: String?): Boolean {
        val t = id?.trim().orEmpty()
        val at = t.lastIndexOf('@')
        return at > 0 && t.substring(at + 1).equals("lid", ignoreCase = true) && t.substring(0, at).all { it.isDigit() || it == ':' || it == '.' }
    }

    /** Номер из ссылки «tel:+7 999 000-12-34» (в том числе с %2B вместо «+»). Не tel: или слишком мало цифр — null. */
    fun phoneFromTel(uri: String?): String? {
        val t = uri?.trim().orEmpty()
        if (!t.startsWith("tel:", ignoreCase = true)) return null
        val body = t.substring(4).replace("%2B", "+", ignoreCase = true).substringBefore(';').substringBefore('?')
        val digits = body.filter { it.isDigit() }
        if (digits.length !in 7..15 || body.any { it.isLetter() }) return null
        return (if (body.trimStart().startsWith("+")) "+" else "") + digits
    }

    /** Номер собеседника по данным Person из уведомления: tel:-ссылка, а у WhatsApp — ещё и JID в key/uri. */
    fun phoneFromPerson(key: String?, uri: String?, whatsapp: Boolean): String? =
        phoneFromTel(uri) ?: if (whatsapp) phoneFromJid(key) ?: phoneFromJid(uri) else null

    /** Ключ файла аватарки: Numbers.key (российские 8… и +7… совпадают), только цифры, не короче 7. */
    fun avatarKey(phone: String?): String? = Numbers.key(phone).takeIf { it.length >= 7 && it.all(Char::isDigit) }

    fun sameNumber(a: String?, b: String?): Boolean = avatarKey(a)?.let { it == avatarKey(b) } ?: false
}

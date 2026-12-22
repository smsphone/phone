package app.phoneapps.calls.sim

/** Подпись SIM: «SIM 1 · МТС», «eSIM 2 · Tele2». Номер слота есть всегда: у двух карт одного оператора имена одинаковые. */
object SimLabel {
    fun of(slot: Int, esim: Boolean, name: String): String {
        val kind = if (esim) "eSIM" else "SIM"
        val n = if (slot >= 0) "$kind ${slot + 1}" else kind
        val s = name.trim()
        // Система сама называет безымянную карту «SIM 1» или «CARD 1»: второй раз не пишем.
        return if (s.isEmpty() || s.equals(n, true) || Regex("(e?SIM|CARD)\\s*\\d*", RegexOption.IGNORE_CASE).matches(s)) n else "$n · $s"
    }
}

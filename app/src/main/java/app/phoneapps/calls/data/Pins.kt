package app.phoneapps.calls.data

/**
 * Закреплённые контакты: ключи номеров (Numbers.key) в порядке закрепления. Не id контакта: он меняется
 * при синхронизации, переносе в скрытые и на новом телефоне. У контакта с несколькими номерами хватает любого.
 */
object Pins {
    fun isPinned(pinned: List<String>, keys: Collection<String>) = keys.any { it.isNotEmpty() && it in pinned }

    /** Закрепить (в конец) или открепить: тогда уходят все номера контакта. */
    fun toggle(pinned: List<String>, main: String, keys: Collection<String>): List<String> = when {
        isPinned(pinned, keys + main) -> pinned.filter { it != main && it !in keys }
        main.isEmpty() -> pinned
        else -> pinned + main
    }

    /** Закреплённые из [rows] в порядке закрепления. */
    fun <T> pick(rows: List<T>, pinned: List<String>, keys: (T) -> Collection<String>): List<T> {
        if (pinned.isEmpty()) return emptyList()
        val place = pinned.withIndex().associate { (i, k) -> k to i }
        return rows.mapNotNull { r -> keys(r).mapNotNull { place[it] }.minOrNull()?.let { it to r } }.sortedBy { it.first }.map { it.second }
    }
}

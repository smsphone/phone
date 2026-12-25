package app.phoneapps.calls.data

import app.phoneapps.calls.ui.Look
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate

/** Файл настроек не подходит: текст для пользователя. */
class BackupException(message: String) : Exception(message)

/** Поля настроек из файла: применяются только они, остальные остаются как есть. */
class SettingsPatch(val fields: List<String>, private val f: (AppSettings) -> AppSettings) {
    fun applyTo(s: AppSettings): AppSettings = f(s)
}

/**
 * Разобранный файл настроек. null — раздела в файле нет: при импорте он не трогается.
 * looks — без фото (файлы фото остаются только на телефоне).
 */
class CallsBackup(
    val exportedAt: String? = null,
    val settings: SettingsPatch? = null,
    val silentNumbers: List<HiddenNumber>? = null,
    val contactOrder: List<Long>? = null,
    val looks: Map<String, Look>? = null,
)

/**
 * Формат файла «Экспорт настроек» звонилки, без Android:
 * {app, schema_version, exported_at, settings:{…}, local:{silent_numbers, contact_order, looks}}.
 * Не входят: Telegram (сессия, api_id/api_hash), фото, журнал звонков и тихих звонков, скрытые контакты.
 */
object CallsBackupFormat {
    const val APP = "app.phoneapps.calls"
    const val SCHEMA = 1

    fun fileName(date: LocalDate): String = "Телефон-настройки-$date.json"

    private class Field(val name: String, val write: (AppSettings, JSONObject) -> Unit, val read: (Any, AppSettings) -> AppSettings?)

    private fun bool(name: String, get: (AppSettings) -> Boolean, set: (AppSettings, Boolean) -> AppSettings) =
        Field(name, { s, o -> o.put(name, get(s)) }, { v, s -> (v as? Boolean)?.let { set(s, it) } })

    private fun int(name: String, range: IntRange, get: (AppSettings) -> Int, set: (AppSettings, Int) -> AppSettings) =
        Field(name, { s, o -> o.put(name, get(s)) }, { v, s -> asInt(v)?.takeIf { it in range }?.let { set(s, it) } })

    private val FIELDS: List<Field> = listOf(
        Field("themeMode", { s, o -> o.put("themeMode", s.themeMode.name) },
            { v, s -> ThemeMode.entries.firstOrNull { it.name == v }?.let { s.copy(themeMode = it) } }),
        bool("dynamicColor", { it.dynamicColor }) { s, v -> s.copy(dynamicColor = v) },
        Field("seedColor", { s, o -> o.put("seedColor", colorHex(s.seedColor)) }, { v, s -> asColor(v)?.let { s.copy(seedColor = it) } }),
        bool("amoled", { it.amoled }) { s, v -> s.copy(amoled = v) },
        Field("fontScale", { s, o -> o.put("fontScale", s.fontScale.toString().toDouble()) },
            { v, s -> (v as? Number)?.toFloat()?.takeIf { it in 0.5f..2f }?.let { s.copy(fontScale = it) } }),
        bool("silenceLookalikes", { it.silenceLookalikes }) { s, v -> s.copy(silenceLookalikes = v) },
        bool("silenceUnknown", { it.silenceUnknown }) { s, v -> s.copy(silenceUnknown = v) },
        bool("silenceWithheld", { it.silenceWithheld }) { s, v -> s.copy(silenceWithheld = v) },
        bool("silenceDbSpam", { it.silenceDbSpam }) { s, v -> s.copy(silenceDbSpam = v) },
        bool("bankLabels", { it.bankLabels }) { s, v -> s.copy(bankLabels = v) },
        bool("dialpadTones", { it.dialpadTones }) { s, v -> s.copy(dialpadTones = v) },
        bool("fullScreenIncoming", { it.fullScreenIncoming }) { s, v -> s.copy(fullScreenIncoming = v) },
        int("rampMode", RAMP_OFF..RAMP_APP, { it.rampMode }) { s, v -> s.copy(rampMode = v) },
        int("rampSeconds", 3..60, { it.rampSeconds }) { s, v -> s.copy(rampSeconds = v) },
        int("contactTap", TAP_DETAILS..TAP_TELEGRAM, { it.contactTap }) { s, v -> s.copy(contactTap = v) },
        int("contactSort", 0..2, { it.contactSort }) { s, v -> s.copy(contactSort = v) },
        int("contactEditor", 0..1, { it.contactEditor }) { s, v -> s.copy(contactEditor = v) },
        bool("showMessengers", { it.showMessengers }) { s, v -> s.copy(showMessengers = v) },
        bool("messengerPhotos", { it.messengerPhotos }) { s, v -> s.copy(messengerPhotos = v) },
        bool("photosToContacts", { it.photosToContacts }) { s, v -> s.copy(photosToContacts = v) },
        Field("tabOrder", { s, o -> o.put("tabOrder", JSONArray(s.tabs)) }, { v, s ->
            (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String }.filter { it in TAB_IDS }.distinct() }
                ?.takeIf { it.isNotEmpty() }?.let { s.copy(tabOrder = it) }
        }),
        Field("startTab", { s, o -> o.put("startTab", s.startTab) }, { v, s -> (v as? String)?.takeIf { it in TAB_IDS }?.let { s.copy(startTab = it) } }),
        Field("ringAlways", { s, o -> o.put("ringAlways", JSONArray(s.ringAlways.sorted())) }, { v, s ->
            (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.filter { c -> c.isDigit() }?.takeIf { k -> k.isNotEmpty() } }.toSet() }
                ?.let { s.copy(ringAlways = it) }
        }),
        Field("blocked", { s, o -> o.put("blocked", JSONArray(s.blocked.sorted())) }, { v, s ->
            (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.filter { c -> c.isDigit() }?.takeIf { k -> k.isNotEmpty() } }.toSet() }
                ?.let { s.copy(blocked = it) }
        }),
        int("alwaysScope", ALWAYS_MARKED..ALWAYS_ALL_CONTACTS, { it.alwaysScope }) { s, v -> s.copy(alwaysScope = v) },
        int("alwaysVolume", 10..100, { it.alwaysVolume }) { s, v -> s.copy(alwaysVolume = v) },
        int("quietMode", QUIET_OFF..QUIET_ALWAYS, { it.quietMode }) { s, v -> s.copy(quietMode = v) },
        int("quietFrom", 0..1439, { it.quietFrom }) { s, v -> s.copy(quietFrom = v) },
        int("quietTo", 0..1439, { it.quietTo }) { s, v -> s.copy(quietTo = v) },
        int("quietDays", 0..0x7F, { it.quietDays }) { s, v -> s.copy(quietDays = v) },
        bool("quietContacts", { it.quietContacts }) { s, v -> s.copy(quietContacts = v) },
        bool("quietRepeat", { it.quietRepeat }) { s, v -> s.copy(quietRepeat = v) },
        int("recordMode", REC_OFF..REC_ALL, { it.recordMode }) { s, v -> s.copy(recordMode = v) },
        Field("pinned", { s, o -> o.put("pinned", JSONArray(s.pinned)) }, { v, s ->
            (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.filter { c -> c.isDigit() }?.takeIf { k -> k.isNotEmpty() } }.distinct() }
                ?.let { s.copy(pinned = it) }
        }),
        int("callPause", 0..CallPauses.MAX, { it.callPause }) { s, v -> s.copy(callPause = v) },
        Field("callPauseBy", { s, o -> o.put("callPauseBy", JSONObject(s.callPauseBy.toSortedMap() as Map<*, *>)) }, { v, s ->
            (v as? JSONObject)?.let { o ->
                val by = LinkedHashMap<String, Int>()
                for (k in o.keys()) { val n = asInt(o.opt(k)); if (n != null && n in 0..CallPauses.MAX && k.isNotEmpty() && k.all { it.isDigit() }) by[k] = n }
                s.copy(callPauseBy = by)
            }
        }),
    )

    /** Имена полей настроек в файле (для теста: ни одно поле AppSettings не забыто). */
    val settingsFields: List<String> get() = FIELDS.map { it.name }

    fun encode(
        settings: AppSettings,
        silentNumbers: List<HiddenNumber>,
        contactOrder: List<Long>,
        looks: Map<String, Look>,
        exportedAt: String,
    ): String {
        val s = JSONObject().also { o -> FIELDS.forEach { it.write(settings, o) } }
        val silent = JSONArray()
        silentNumbers.forEach { silent.put(JSONObject().put("key", it.key).put("label", it.label).put("added", it.added)) }
        val lk = JSONObject()
        for ((k, l) in looks.toSortedMap()) {
            val o = JSONObject()
            l.color?.let { o.put("color", colorHex(it)) }
            l.icon?.let { o.put("icon", it) }
            l.emoji?.let { o.put("emoji", it) }
            if (o.length() > 0) lk.put(k, o) // только фото — в файл не попадает
        }
        val local = JSONObject().put("silent_numbers", silent).put("contact_order", JSONArray(contactOrder)).put("looks", lk)
        return JSONObject().put("app", APP).put("schema_version", SCHEMA).put("exported_at", exportedAt)
            .put("settings", s).put("local", local).toString(2)
    }

    /** Разбор файла. Неизвестные поля пропускаются, неверные значения — тоже (это поле останется как есть). */
    fun decode(text: String): CallsBackup {
        val root = try { JSONObject(text) } catch (e: JSONException) { throw BackupException("Файл повреждён или это не файл настроек") }
        val app = root.opt("app") as? String ?: throw BackupException("Это не файл настроек")
        if (app != APP) throw BackupException("Этот файл — настройки другого приложения ($app)")
        val ver = asInt(root.opt("schema_version")) ?: throw BackupException("В файле нет версии формата")
        if (ver > SCHEMA) throw BackupException("Файл сделан более новой версией приложения: обновите приложение")
        if (ver < 1) throw BackupException("Неизвестная версия формата: $ver")
        val so = root.opt("settings") as? JSONObject
        val local = root.opt("local") as? JSONObject
        if (so == null && local == null) throw BackupException("В файле нет настроек")

        val settings = so?.let { o ->
            val present = FIELDS.filter { f -> o.opt(f.name)?.let { f.read(it, AppSettings()) } != null }
            SettingsPatch(present.map { it.name }) { base -> present.fold(base) { s, f -> f.read(o.get(f.name), s) ?: s } }
        }
        val silent = (local?.opt("silent_numbers") as? JSONArray)?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val o = a.opt(i) as? JSONObject ?: return@mapNotNull null
                val key = (o.opt("key") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                HiddenNumber(key, o.opt("label") as? String ?: key, (o.opt("added") as? Number)?.toLong() ?: 0L)
            }.distinctBy { it.key }
        }
        val order = (local?.opt("contact_order") as? JSONArray)?.let { a ->
            (0 until a.length()).mapNotNull { asLong(a.opt(it)) }.distinct()
        }
        val looks = (local?.opt("looks") as? JSONObject)?.let { readLooks(it) }
        return CallsBackup(root.opt("exported_at") as? String, settings, silent, order, looks)
    }

    /** Краткий перечень для диалога «Заменить текущие настройки?». */
    fun summary(b: CallsBackup): List<String> = buildList {
        b.exportedAt?.let { add("Файл от " + it.take(16).replace('T', ' ')) }
        b.settings?.let { add("Параметры настроек: " + it.fields.size) }
        b.silentNumbers?.let { add("Номера «без звука»: " + it.size) }
        b.contactOrder?.let { add("Свой порядок контактов: " + it.size) }
        b.looks?.let { add("Иконки и цвета номеров: " + it.size) }
    }

    /**
     * Оформление после импорта: записи из файла заменяют текущие. Фото в файл не входят,
     * поэтому своё фото номера остаётся, если в файле для него нет значка или эмодзи.
     */
    fun mergeLooks(current: Map<String, Look>, imported: Map<String, Look>): Map<String, Look> {
        val out = LinkedHashMap<String, Look>()
        for ((k, l) in current) if (l.image != null && k !in imported) out[k] = l
        for ((k, l) in imported) {
            val img = current[k]?.image?.takeIf { l.icon == null && l.emoji == null }
            val next = l.copy(image = img)
            if (!next.isEmpty) out[k] = next
        }
        return out
    }

    private fun readLooks(o: JSONObject): Map<String, Look> {
        val out = LinkedHashMap<String, Look>()
        for (k in o.keys()) {
            val v = o.opt(k) as? JSONObject ?: continue
            if (k.isBlank()) continue
            val look = Look(
                color = v.opt("color")?.let { asColor(it) },
                icon = (v.opt("icon") as? String)?.takeIf { it.isNotBlank() },
                emoji = (v.opt("emoji") as? String)?.takeIf { it.isNotBlank() }?.take(8),
            )
            if (!look.isEmpty) out[k] = look
        }
        return out
    }

    private fun colorHex(c: Int) = String.format(java.util.Locale.ROOT, "#%08X", c)

    /** Цвет: «#AARRGGBB», «#RRGGBB» или число. */
    private fun asColor(v: Any): Int? = when (v) {
        is String -> {
            val hex = v.removePrefix("#")
            hex.takeIf { it.length == 6 || it.length == 8 }?.toLongOrNull(16)?.let { (if (hex.length == 6) it or 0xFF000000L else it).toInt() }
        }
        else -> asInt(v)
    }

    private fun asLong(v: Any?): Long? = when (v) {
        is Int -> v.toLong()
        is Long -> v
        is Number -> v.toDouble().takeIf { it == Math.floor(it) && !it.isInfinite() }?.toLong()
        else -> null
    }

    private fun asInt(v: Any?): Int? = asLong(v)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
}

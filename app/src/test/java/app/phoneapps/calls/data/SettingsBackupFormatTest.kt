package app.phoneapps.calls.data

import app.phoneapps.calls.ui.Look
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

/** Экспорт/импорт настроек звонилки. Номера выдуманные (+7000000xxxx). */
class SettingsBackupFormatTest {
    private val custom = AppSettings(
        themeMode = ThemeMode.DARK, dynamicColor = false, seedColor = SEED_COLORS[3], amoled = true, fontScale = 1.15f,
        silenceLookalikes = false, silenceUnknown = true, silenceWithheld = true, silenceDbSpam = false,
        bankLabels = false, dialpadTones = false, fullScreenIncoming = false, rampMode = RAMP_OFF, rampSeconds = 25,
        contactTap = TAP_TELEGRAM, contactSort = 2, contactEditor = 1, showMessengers = false, messengerPhotos = false,
        photosToContacts = false, tabOrder = listOf("SILENT", "CONTACTS", "RECENT"), startTab = "CONTACTS", recordMode = REC_UNKNOWN,
        pinned = listOf("0000000002", "0000000001"), blocked = setOf("0000000003", "375000000000"),
        callPause = 7, callPauseBy = mapOf("0000000001" to 0, "0000000002" to 12),
    )
    private val silent = listOf(HiddenNumber("0000000001", "+70000000001", 1_700_000_000_000L), HiddenNumber("0000000002", "8 000 000-00-02", 5L))
    private val order = listOf(42L, 7L, -3L, 100L)
    private val looks = mapOf(
        "0000000001" to Look(color = 0xFFE53935.toInt(), icon = "star"),
        "0000000002" to Look(emoji = "🐱"),
        "0000000003" to Look(color = 0xFF43A047.toInt(), image = "/data/x/looks/a.jpg"),
        "0000000004" to Look(image = "/data/x/looks/b.jpg"),
    )

    private fun export(s: AppSettings = custom) = CallsBackupFormat.encode(s, silent, order, looks, "2026-12-18T10:00:00+03:00")

    @Test fun roundTripGivesSameSettings() {
        val b = CallsBackupFormat.decode(export())
        assertEquals(custom, b.settings!!.applyTo(AppSettings()))
        assertEquals(CallsBackupFormat.settingsFields, b.settings!!.fields)
        assertEquals(silent, b.silentNumbers)
        assertEquals(order, b.contactOrder)
        // Фото в файл не входят: остаются цвет/значок/эмодзи, запись «только фото» пропадает.
        assertEquals(mapOf(
            "0000000001" to Look(color = 0xFFE53935.toInt(), icon = "star"),
            "0000000002" to Look(emoji = "🐱"),
            "0000000003" to Look(color = 0xFF43A047.toInt()),
        ), b.looks)
        assertEquals("2026-12-18T10:00:00+03:00", b.exportedAt)
        // Повторный экспорт того же даёт тот же файл.
        assertEquals(JSONObject(export()).toString(), JSONObject(CallsBackupFormat.encode(b.settings!!.applyTo(AppSettings()), b.silentNumbers!!, b.contactOrder!!, looks, "2026-12-18T10:00:00+03:00")).toString())
    }

    @Test fun defaultsRoundTrip() {
        val b = CallsBackupFormat.decode(export(AppSettings()))
        assertEquals(AppSettings(), b.settings!!.applyTo(custom))
    }

    @Test fun everySettingIsExported() {
        val names = AppSettings::class.java.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(names, CallsBackupFormat.settingsFields.toSet())
        assertEquals(names, JSONObject(export()).getJSONObject("settings").keySet())
    }

    @Test fun header() {
        val o = JSONObject(export())
        assertEquals("app.phoneapps.calls", o.getString("app"))
        assertEquals(1, o.getInt("schema_version"))
        assertTrue(o.has("exported_at"))
        assertEquals(setOf("silent_numbers", "contact_order", "looks"), o.getJSONObject("local").keySet())
        assertEquals("Телефон-настройки-2026-12-18.json", CallsBackupFormat.fileName(LocalDate.of(2026, 12, 18)))
    }

    @Test fun unknownFieldsIgnoredMissingKept() {
        val text = """{"app":"app.phoneapps.calls","schema_version":1,"future":{"x":1},
            "settings":{"amoled":true,"rampSeconds":20,"newThing":"?","contactTap":99,"themeMode":"PURPLE","seedColor":"#4A6FE3"},
            "local":{"other":[1,2],"contact_order":[5,"x",6,5]}}"""
        val b = CallsBackupFormat.decode(text)
        val s = b.settings!!.applyTo(custom)
        // Применены только известные и верные поля, остальное — как было.
        assertEquals(custom.copy(amoled = true, rampSeconds = 20, seedColor = 0xFF4A6FE3.toInt()), s)
        assertEquals(listOf("seedColor", "amoled", "rampSeconds"), b.settings!!.fields)
        assertEquals(listOf(5L, 6L), b.contactOrder)
        assertNull("раздела нет — не трогаем", b.silentNumbers)
        assertNull(b.looks)
        assertEquals(listOf("Параметры настроек: 3", "Свой порядок контактов: 2"), CallsBackupFormat.summary(b))
    }

    @Test fun foreignAppRejected() {
        val other = JSONObject(export()).put("app", "app.phoneapps.sms").toString()
        assertRejected(other, "другого приложения")
    }

    @Test fun newerSchemaRejected() {
        assertRejected(JSONObject(export()).put("schema_version", 2).toString(), "новой версией")
        assertRejected(JSONObject(export()).apply { remove("schema_version") }.toString(), "нет версии")
    }

    @Test fun brokenFileRejected() {
        assertRejected("", "повреждён")
        assertRejected("{\"app\":\"app.phoneapps.calls\",\"schema_version\":1,\"settings\":{", "повреждён")
        assertRejected("BEGIN:VCARD", "повреждён")
        assertRejected("[1,2,3]", "повреждён")
        assertRejected("{\"app\":\"app.phoneapps.calls\",\"schema_version\":1}", "нет настроек")
    }

    @Test fun mergeKeepsLocalPhotos() {
        val current = mapOf(
            "1" to Look(color = 1, image = "/p/1.jpg"),
            "2" to Look(image = "/p/2.jpg"),
            "3" to Look(icon = "star"),
            "4" to Look(image = "/p/4.jpg"),
        )
        val imported = mapOf("1" to Look(color = 5), "4" to Look(emoji = "🐶"), "9" to Look(icon = "home"))
        val m = CallsBackupFormat.mergeLooks(current, imported)
        assertEquals(Look(color = 5, image = "/p/1.jpg"), m["1"])
        assertEquals("фото без записи в файле остаётся", Look(image = "/p/2.jpg"), m["2"])
        assertFalse("значок без фото, которого нет в файле, убирается", "3" in m)
        assertEquals(Look(emoji = "🐶"), m["4"])
        assertEquals(Look(icon = "home"), m["9"])
    }

    private fun assertRejected(text: String, part: String) {
        try {
            CallsBackupFormat.decode(text)
            fail("файл должен быть отклонён: $text")
        } catch (e: BackupException) {
            assertTrue(e.message!!, e.message!!.contains(part))
        }
    }
}

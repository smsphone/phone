package app.phoneapps.calls.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Читает настоящие слои из src/main/assets (как в APK). Номера взяты из снимков, указанных в манифесте. */
class PhoneDbTest {
    companion object {
        const val WD_SAMPLE = "+7 846 332-75-21" // Q153502
        val assets = File("src/main/assets")
        var firstLoadMs = 0L

        @JvmStatic @BeforeClass fun load() {
            PhoneDb.initFromDir(assets)
            val t = System.nanoTime()
            PhoneDb.lookup("+7 999 000-00-00")
            firstLoadMs = (System.nanoTime() - t) / 1_000_000
        }
    }

    private fun hit(n: String) = PhoneDb.lookup(n)!!
    private fun res(h: DbHit, id: String) = h.results.first { it.sourceId == id }

    @Test fun normalization() {
        val want = "9990001234"
        for (s in listOf("+7 (999) 000-12-34", "89990001234", "79990001234", "9990001234", "+79990001234", " 8-999-000-12-34 ")) {
            assertEquals(s, want, PhoneDb.normalize(s))
        }
        assertEquals("8005553535", PhoneDb.normalize("8 800 555-35-35"))
        assertEquals("4951234567", PhoneDb.normalize("(495) 123-45-67"))
        assertNull(PhoneDb.normalize("+77011234567"))   // Казахстан
        assertNull(PhoneDb.normalize("+8 999 000-12-34")) // не +7
        assertNull(PhoneDb.normalize("+380441234567"))
        assertNull(PhoneDb.normalize("900"))
        assertNull(PhoneDb.normalize("799900012340"))
        assertNull(PhoneDb.normalize("5123456789"))       // нет такого диапазона РФ
        assertNull(PhoneDb.lookup("900"))
        // Одинаковый результат для всех форм.
        assertEquals(hit("+7 342 256-34-31"), hit("83422563431"))
        assertEquals(hit("73422563431"), hit("3422563431"))
    }

    @Test fun layersLoaded() {
        val st = PhoneDb.layers().associateBy { it.id }
        for (id in listOf("F01", "F02", "F04", "F05", "N01", "N04", "N05", "N06", "N07", "N08", "N09", "N10", "N11", "N12")) assertEquals(id, SourceStatus.FOUND, st[id]!!.status)
        assertTrue(st["F04"]!!.records > 20_000)
        assertTrue(st["F01"]!!.records > 1_000_000)
        assertEquals("YACB", st["F01"]!!.upstream)
        assertEquals(st["F01"]!!.upstream, st["F02"]!!.upstream)
        assertTrue(PhoneDb.verify().values.all { it })
    }

    @Test fun masksF04() {
        // Строгая маска (7+ цифр номера) поднимает вывод до «есть жалобы», но не до спама: сама по себе звонок не глушит.
        val s = hit("+7 903 007-31-23")!!
        assertTrue(s.maskHits.any { it.list == "kickspam" && it.pattern == "9030073" && it.strict })
        assertTrue(s.verdict().level >= Level.SUSPICIOUS)
        // Широкая маска видна в подробностях и вывод не меняет.
        val l = hit("+7 937 676-00-00")!!
        assertTrue(l.maskHits.any { it.list == "sadist" && it.pattern == "937676" && !it.strict })
        assertTrue(l.maskHits.none { it.strict })
        // Широкие маски покрывают целые диапазоны (+7 999…): номер без жалоб остаётся нейтральным.
        val w = hit("+7 999 000-00-01")
        assertTrue(w.masks.isNotEmpty())
        assertEquals(Level.NEUTRAL, w.verdict().level)
    }

    @Test fun reputationF01() {
        val h = hit("+7 342 256-34-31")
        val r = h.rep!!
        assertEquals(0, r.pos); assertEquals(40, r.neg); assertEquals(4, r.neutral)
        assertEquals("мошенники", r.category); assertEquals("F01", r.source); assertEquals(10, r.categoryCode)
        assertEquals(SourceStatus.FOUND, res(h, "F01").status)
        assertEquals(SourceStatus.NOT_FOUND, res(h, "F02").status) // F02 хранит только пропуски F01
        assertEquals(Level.SPAM, h.verdict().level)

        val good = hit("83412311061")
        assertEquals(20, good.rep!!.pos); assertEquals("компания", good.rep!!.category)
        assertEquals(Level.NEUTRAL, good.verdict().level) // хорошие оценки не делают номер «безопасным»

        val s = hit("+73422357817")
        assertEquals(2, s.rep!!.pos); assertEquals(3, s.rep!!.neg); assertEquals("телемаркетинг", s.rep!!.category)
        assertEquals(Level.SUSPICIOUS, s.verdict().level)
    }

    @Test fun bankOfRussia() {
        val revoked = hit("(3842) 36-90-90").names.filter { it.source == "N06" }
        assertEquals("АО \"Кемсоцинбанк\"", revoked.single().name)
        assertEquals(OrgStatus.REVOKED, revoked.single().status)
        assertTrue(revoked.single().note!!.contains("лицензия отозвана 2019-05-31"))
        assertTrue(revoked.single().evidence!!.startsWith("https://www.cbr.ru/"))
        val active = hit("8 (423) 222-15-37").names.filter { it.source == "N06" }
        assertEquals(OrgStatus.ACTIVE, active.single().status)
        assertEquals("ООО \"Примтеркомбанк\"", active.single().name)
    }

    @Test fun osmAtpFeatured() {
        val osm = hit("+7 4012 35-45-61")
        val n = osm.names.first { it.source == "N01" }
        assertEquals("Альфа-Банк", n.name)
        assertEquals("https://www.openstreetmap.org/node/444776735", n.evidence)
        assertNotNull(n.recordDate)
        assertEquals(Level.NEUTRAL, osm.verdict().level) // справочное название не делает номер безопасным

        val atp = hit("84952583508").names.single { it.source == "N04" }
        assertEquals("Agent Provocateur", atp.name)
        assertTrue(atp.note!!.contains("agent_provocateur"))

        val f = hit("+7 343 253-03-14").names.filter { it.source == "N07" }
        assertTrue(f.any { it.name == "Коллекторское агентство" })
        assertEquals("YACB", res(hit("+7 343 253-03-14"), "N07").upstream)
    }

    @Test fun wikidata() {
        val l = PhoneDb.layers().first { it.id == "N05" }
        assertTrue(l.records > 100)
        val h = hit(WD_SAMPLE)
        val w = h.names.first { it.source == "N05" }
        assertEquals("Самарский академический театр драмы им. М. Горького", w.name)
        assertEquals("https://www.wikidata.org/wiki/Q153502", w.evidence)
        assertEquals(Level.NEUTRAL, h.verdict().level)
    }

    /** Номера из официальных реестров и открытых данных (снимки 18.12.2026, см. манифест N08–N12). */
    @Test fun officialRegistriesAndOpenData() {
        fun names(n: String, id: String) = hit(n).names.filter { it.source == id }

        // N08: государственный реестр МФО Банка России
        val mfo = names("8 (8422) 29-02-40", "N08").single()
        assertEquals("МФК Быстроденьги (ООО)", mfo.name)
        assertEquals(OrgStatus.ACTIVE, mfo.status)
        assertEquals("https://www.cbr.ru/finorg/foinfo/?ogrn=1087325005899", mfo.evidence)
        assertTrue(mfo.note!!.startsWith("микрофинансовая организация"))
        assertEquals("ООО МФК \"МигКредит\"", names("8 800 700-09-08", "N08").single().name)

        // N09: ФССП России, перечень отделов судебных приставов
        assertTrue(names("+7(34349)2-71-31", "N09").any { it.name == "Туринское РОСП" })
        // общий справочный номер региона: три самых частых названия и счётчик остальных
        val shared = names("+7(343)362-28-08", "N09")
        assertEquals(3, shared.size)
        assertTrue(shared.first().note!!.contains("общий номер"))

        // N10: ФНС России, адреса и реквизиты инспекций
        assertEquals("Управление ФНС России по Республике Адыгея", names("8(8772) 57-96-30", "N10").single().name)

        // N11: data.mos.ru
        val polyclinic = names("+7 495 315-11-29", "N11").single()
        assertEquals("ГБУЗ ДГП № 129 ДЗМ", polyclinic.name)
        assertEquals("https://data.mos.ru/datasets/505", polyclinic.evidence)
        assertEquals("ГБОУ школа № 2072", names("(495) 368-55-74", "N11").single().name)

        // N12: справочные номера с официальных сайтов; этот источник показывается первым
        val cbr = hit("8 800 300-30-00")
        assertEquals("Банк России: контактный центр", cbr.names.single { it.source == "N12" }.name)
        assertEquals("https://www.cbr.ru/contacts/", cbr.names.single { it.source == "N12" }.evidence)
        assertEquals("МВД России: справочный телефон-автоинформатор", names("8 (495) 031-04-02", "N12").single().name)
        // название из справочника не делает номер безопасным: в выводе только пометка о справочнике
        val v = hit("8 (8422) 29-02-40").verdict()
        assertTrue(v.reason.contains("есть в справочнике"))
        assertTrue(v.level != Level.SAFE)
    }

    @Test fun disposableIsOnlyAFlag() {
        val h = hit("+7 900 157-81-30")
        assertTrue(h.disposable)
        assertEquals("2025-05-07", res(h, "F05").recordDate)
        assertNull(h.rep)
        assertEquals(Level.NEUTRAL, h.verdict().level)
    }

    @Test fun absentNumber() {
        val h = hit("+7 951 000-00-01")
        assertNull(h.rep); assertTrue(h.names.isEmpty()); assertFalse(h.disposable); assertTrue(h.masks.isEmpty())
        assertTrue(h.results.all { it.status != SourceStatus.FOUND })
        assertEquals(Level.NEUTRAL, h.verdict().level)
        assertEquals("+79510000001", h.number)
    }

    @Test fun personalRulesWin() {
        val spam = hit("+7 342 256-34-31")
        assertEquals(Level.SAFE, spam.verdict { if (it == "3422563431") PersonalDecision.ALLOW else null }.level)
        val none = hit("+7 999 000-00-01")
        assertEquals(Level.SPAM, none.verdict { PersonalDecision.DENY }.level)
    }

    @Test fun mirrorsAreNotIndependentVotes() {
        fun rep(src: String, pos: Int, neg: Int) = SourceResult(src, src, SourceKind.REPUTATION, SourceStatus.FOUND,
            rep = Rep(pos, neg, 0, null, src, 0, "YACB"), upstream = "YACB")
        // F01 (основной) нейтрален; F02 — зеркало того же YACB, его «спам» не добавляется.
        val h = DbHit("+79990000001", listOf(rep("F01", 3, 1), rep("F02", 0, 9)))
        assertEquals(Level.NEUTRAL, h.verdict().level)
        // Независимый источник учитывается отдельно.
        val other = SourceResult("X", "X", SourceKind.REPUTATION, SourceStatus.FOUND, rep = Rep(0, 9, 0, null, "X", 0, "OTHER"), upstream = "OTHER")
        assertEquals(Level.SPAM, DbHit("+79990000001", listOf(rep("F01", 3, 1), other)).verdict().level)
    }

    @Test fun masksAllowExceptionsOfSameList() {
        val meta = PhoneDb.Meta("F04", "маски", SourceKind.MASK, "x", null, null, "CallFilter", null, "ok", null)
        val rules = PhoneDb.MaskLayer.parse(
            "# список\tтип\tшаблон\tстрогая\n" +
                "kickspam\tD\t495123\t1\n" +
                "kickspam\tA\t4951234567\n" +
                "nsk54\tD\t495\t0\n" +
                "other\tD\t49512345??\t1\n",
        )
        val m = PhoneDb.MaskLayer(meta, rules)
        // исключение kickspam отменяет только маску kickspam
        assertEquals(listOf("nsk54", "other"), m.hits("4951234567").map { it.list })
        assertEquals(listOf("kickspam", "nsk54"), m.hits("4951239999").map { it.list })
        assertTrue(m.hits("8121234567").isEmpty())
        val strict = DbHit("+74951239999", listOf(m.lookup(4951239999L, "4951239999")))
        assertEquals(Level.SUSPICIOUS, strict.verdict().level)
        val loose = DbHit("+74950000000", listOf(m.lookup(4950000000L, "4950000000")))
        assertEquals(Level.NEUTRAL, loose.verdict().level) // широкая маска сама по себе не делает номер подозрительным
    }

    @Test fun brokenLayerIsSkipped() {
        val tmp = java.nio.file.Files.createTempDirectory("phonedb").toFile()
        try {
            assets.resolve("phonedb_manifest.json").copyTo(tmp.resolve("phonedb_manifest.json"))
            assets.resolve("phonedb").listFiles()!!.forEach { it.copyTo(tmp.resolve("phonedb/" + it.name)) }
            val f = tmp.resolve("phonedb/N06.bin"); val b = f.readBytes(); b[10] = (b[10] + 1).toByte(); f.writeBytes(b)
            tmp.resolve("phonedb/N04.bin").delete()
            PhoneDb.initFromDir(tmp)
            val h = hit("+7 342 256-34-31")
            assertEquals(SourceStatus.UNAVAILABLE, res(h, "N06").status)
            assertEquals(SourceStatus.UNAVAILABLE, res(h, "N04").status)
            assertEquals(40, h.rep!!.neg)
            // Без манифеста — слои по умолчанию.
            tmp.resolve("phonedb_manifest.json").delete()
            PhoneDb.initFromDir(tmp)
            assertEquals(40, hit("+7 342 256-34-31").rep!!.neg)
        } finally {
            tmp.deleteRecursively()
            PhoneDb.initFromDir(assets)
        }
    }

    @Test fun performance() {
        println("PhoneDb first load: $firstLoadMs ms")
        assertTrue("first load $firstLoadMs ms", firstLoadMs < 300)
        val rnd = java.util.Random(1)
        val nums = Array(200_000) { (9_000_000_000L + (rnd.nextDouble() * 999_999_999L).toLong()).toString() }
        repeat(20_000) { PhoneDb.lookup(nums[it]) } // прогрев JIT
        val t = System.nanoTime()
        var found = 0
        for (n in nums) if (PhoneDb.lookup(n)!!.rep != null) found++
        val us = (System.nanoTime() - t) / 1000.0 / nums.size
        println("PhoneDb lookup: %.2f us per number, %d with reputation".format(us, found))
        assertTrue("lookup $us us", us < 50)
    }
}

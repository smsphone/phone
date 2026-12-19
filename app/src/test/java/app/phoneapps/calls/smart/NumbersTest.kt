package app.phoneapps.calls.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NumbersTest {
    private val book = BankBook(File("src/main/assets/bank_official.json").readText())

    @Test fun dialInputCleaned() {
        assertEquals("+70000000101", Numbers.cleanDial("+7 (000) 000-01-01"))
        assertEquals("*100#", Numbers.cleanDial("*100#"))
        // Невидимые символы направления текста, управляющие и буквы не проходят.
        assertEquals("+70000000101", Numbers.cleanDial("\u202E+7000\u200F0000\u2066101\u0000\n"))
        assertEquals("112", Numbers.cleanDial("1a1b2"))
        assertEquals("123,45;6", Numbers.cleanDial("123p45w6"))
        assertEquals("0123", Numbers.cleanDial("\u0660\u0661\u0662\u0663"))
        assertEquals("", Numbers.cleanDial(null))
    }

    @Test fun postDialSplit() {
        assertEquals("+70000000101" to "", Numbers.splitPostDial("+70000000101"))
        assertEquals("+70000000101" to ",,123#", Numbers.splitPostDial("+70000000101,,123#"))
        assertEquals("900" to ";1", Numbers.splitPostDial("900;1"))
        assertEquals("" to ",1", Numbers.splitPostDial(",1"))
    }

    @Test fun keyNormalizes() {
        assertEquals(Numbers.key("+7 (999) 123-45-67"), Numbers.key("89991234567"))
        assertEquals("900", Numbers.key("900"))
    }

    @Test fun foreignNumbersKeepAllDigits() {
        // Только российский вид (11 цифр с 7/8 или +7) сводится к 10 цифрам; остальные международные — целиком.
        assertEquals("9991234567", Numbers.key("+7 999 123-45-67"))
        assertEquals("9991234567", Numbers.key("8 999 123-45-67"))
        assertEquals("9991234567", Numbers.key("9991234567"))
        assertEquals("868005555550", Numbers.key("+868005555550"))
        assertEquals("81000000000", Numbers.key("+81000000000"))
        assertFalse(Numbers.key("+819012345678") == Numbers.key("+79012345678"))
        assertFalse(Numbers.key("+86 800 000-00-00") == Numbers.key("8 800 000-00-00"))
        assertFalse(Numbers.key("+70000000101 1") == Numbers.key("+70000000101"))
    }

    @Test fun foreignNumberIsNotBankHotline() {
        assertTrue(book.find("8 800 555-55-50") != null) // горячая линия есть в справочнике
        assertNull(book.find("+868005555550"))            // а тот же хвост с кодом другой страны — нет
        assertNull(book.find("+81 900"))
    }

    @Test fun e164KeepsForeignPlusEight() {
        assertEquals("+79991234567", Numbers.e164("89991234567"))
        assertEquals("+79991234567", Numbers.e164("+7 999 123-45-67"))
        assertEquals("+86123456789", Numbers.e164("+86123456789"))
        assertEquals("+86123456789", Numbers.technical("+86123456789"))
    }

    @Test fun technicalShowsFullNumber() {
        assertEquals("+7 999 123-45-67", Numbers.technical("89991234567"))
        assertEquals("900", Numbers.technical("900"))
        assertEquals("номер скрыт", Numbers.technical(""))
    }

    @Test fun officialShortIsBank() {
        assertEquals("СберБанк", book.find("900")?.bank)
        assertEquals("Банк ВТБ", book.find("+7 495 785-53-05")?.bank)
    }

    @Test fun lookalikes() {
        assertEquals("СберБанк", book.lookalike("9000"))
        assertEquals("СберБанк", book.lookalike("+900"))
        assertEquals("СберБанк", book.lookalike("7900"))
        assertEquals("Банк ВТБ", book.lookalike("81000"))
        assertNull(book.lookalike("900"))
        assertNull(book.lookalike("+79000000000")) // обычный мобильный номер (диапазон 900)
    }

    @Test fun neverRejectOnlySilence() {
        val d = Screening.decide("9000", false, false, null, "СберБанк", true, false, false)
        assertTrue(d.silence)
        val c = Screening.decide("9000", true, false, null, "СберБанк", true, false, false)
        assertFalse(c.silence) // контакт важнее эвристики
        val u = Screening.decide("+79991234567", false, false, null, null, true, false, false)
        assertFalse(u.silence)
    }

    @Test fun contactCacheKeepsPlusForShortNumbers() {
        assertEquals("+900", Identify.cacheKey("+900"))
        assertEquals("900", Identify.cacheKey("900"))
        assertEquals(Identify.cacheKey("+7 000 000-01-01"), Identify.cacheKey("8 000 000 01 01"))
    }

    @Test fun bankNamesInCallerSetNames() {
        for (n in listOf("Сбербанк", "СБЕР", "Служба безопасности Сбера", "ВТБ", "BTБ", "Альфа-Банк", "АльфаОнлайн", "т-банк", "Газпром", "служба банка"))
            assertTrue(n, book.mentionedIn(n))
        for (n in listOf("Иван Петров", "Ростелеком", "Отпуск", "Мама", "", null)) assertFalse(n.toString(), book.mentionedIn(n))
    }

    @Test fun riskyCallerNameIsNotTitle() {
        val raw = "+70000000123"
        val bad = CallerInfo(raw, null, null, null, null, null, null, false, networkLabel = "ВТБ Безопасность", riskyNames = setOf("ВТБ Безопасность"))
        assertEquals(Numbers.technical(raw), bad.title)
        assertNull(bad.nameNote)
        val ok = CallerInfo(raw, null, null, null, null, null, null, false, networkLabel = "Иван")
        assertEquals("Иван", ok.title)
        assertEquals("network", ok.titleSource)
        assertEquals(CallerInfo.NAME_NOTE, ok.nameNote)
        assertTrue(ok.subtitle.startsWith(CallerInfo.NAME_NOTE))
        assertFalse(ok.subtitle(withNote = false).contains(CallerInfo.NAME_NOTE))
        val own = CallerInfo("", null, null, null, null, null, null, false, networkLabel = "Конференция", labelOwn = true)
        assertEquals("Конференция", own.title)
        assertNull(own.nameNote)
    }

    @Test fun serviceCodesAndCallbackNumbers() {
        assertTrue(Numbers.isServiceCode("*21*+70000000101#"))
        assertTrue(Numbers.isServiceCode("##002#"))
        assertTrue(Numbers.isServiceCode("8800#1"))
        assertFalse(Numbers.isServiceCode("+70000000101"))
        assertEquals("+70000000101", Numbers.callable("+7 (000) 000-01-01"))
        assertEquals("900", Numbers.callable("900"))
        assertNull(Numbers.callable("*100#"))
        assertNull(Numbers.callable("+7000,1"))
        assertNull(Numbers.callable("+1234567890123456"))
        assertNull(Numbers.callable("\u0661\u0662\u0663"))
    }
}

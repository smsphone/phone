package app.phoneapps.calls.tg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TgNumbersTest {
    @Test fun e164WithPlus() {
        assertEquals("79990001234", TgNumbers.normalize("+79990001234"))
        assertEquals("79990001234", TgNumbers.normalize("+7 (999) 000-12-34"))
        assertEquals("4915112345678", TgNumbers.normalize("+49 151 12345678"))
        assertEquals("3541234567", TgNumbers.normalize("+354 123 4567")) // короткий, но международный — можно
    }

    @Test fun e164DigitsWithoutPlus() {
        assertEquals("79990001234", TgNumbers.normalize("79990001234"))
        // Без «+» 8… не переделывается: это может быть японский 81…
        assertEquals("81312345678", TgNumbers.normalize("81312345678"))
    }

    @Test fun rejectsLocalShortAndJunk() {
        assertNull(TgNumbers.normalize(null))
        assertNull(TgNumbers.normalize(""))
        assertNull(TgNumbers.normalize("900"))
        assertNull(TgNumbers.normalize("+900"))
        assertNull(TgNumbers.normalize("9990001234"))       // 10 цифр без «+» — неясно, какая страна
        assertNull(TgNumbers.normalize("+7999000123456789")) // длиннее 15
        assertNull(TgNumbers.normalize("+0123456789"))
        assertNull(TgNumbers.normalize("7999abc1234"))
        assertNull(TgNumbers.normalize("7+9990001234"))
        assertNull(TgNumbers.normalize("*79990001234#"))
        assertNull(TgNumbers.normalize("+٧٩١٦١٢٣٤٥٦٧"))      // не-ASCII цифры
    }

    @Test fun userInputRussian() {
        assertEquals("79990001234", TgNumbers.fromUserInput("8 999 000-12-34"))
        assertEquals("79990001234", TgNumbers.fromUserInput("9990001234"))
        assertEquals("79990001234", TgNumbers.fromUserInput("+7 999 000 12 34"))
        assertEquals("79990001234", TgNumbers.fromUserInput("79990001234"))
        assertNull(TgNumbers.fromUserInput("12345"))
    }

    @Test fun pretty() {
        assertEquals("+7 999 000-12-34", TgNumbers.pretty("79990001234"))
        assertEquals("+4915112345678", TgNumbers.pretty("4915112345678"))
    }
}

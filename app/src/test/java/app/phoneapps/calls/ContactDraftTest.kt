package app.phoneapps.calls

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Relation
import app.phoneapps.calls.data.ContactDate
import app.phoneapps.calls.data.ContactDraft
import app.phoneapps.calls.data.ContactLabels
import app.phoneapps.calls.data.LabelKind
import app.phoneapps.calls.data.Labeled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDraftTest {
    @Test fun parsesFullAndYearlessDates() {
        assertEquals(ContactDate(1990, 3, 5), ContactDate.parse("1990-03-05"))
        assertEquals(ContactDate(null, 3, 5), ContactDate.parse("--03-05"))
        assertEquals(ContactDate(null, 3, 5), ContactDate.parse("--0305"))
        assertEquals(ContactDate(1990, 3, 5), ContactDate.parse("19900305"))
        assertEquals(ContactDate(1990, 3, 5), ContactDate.parse("05.03.1990"))
        assertEquals(ContactDate(null, 3, 5), ContactDate.parse("05.03"))
        assertEquals(ContactDate(1990, 3, 5), ContactDate.parse("1990-03-05T00:00:00.000Z"))
        // Год-заглушка у некоторых аккаунтов означает «без года».
        assertEquals(ContactDate(null, 3, 5), ContactDate.parse("1604-03-05"))
    }

    @Test fun rejectsInvalidDates() {
        assertNull(ContactDate.parse(null))
        assertNull(ContactDate.parse(""))
        assertNull(ContactDate.parse("вчера"))
        assertNull(ContactDate.parse("2023-02-29"))
        assertNull(ContactDate.parse("2024-13-01"))
        assertNull(ContactDate.parse("--04-31"))
        assertEquals(ContactDate(2024, 2, 29), ContactDate.parse("2024-02-29"))
        assertEquals(ContactDate(null, 2, 29), ContactDate.parse("--02-29"))
    }

    @Test fun storageAndDisplayFormats() {
        assertEquals("1990-03-05", ContactDate(1990, 3, 5).toStorage())
        assertEquals("--12-31", ContactDate(null, 12, 31).toStorage())
        assertEquals("5 марта 1990", ContactDate.display("1990-03-05"))
        assertEquals("31 декабря", ContactDate.display("--12-31"))
        assertEquals("непонятно", ContactDate.display("непонятно"))
        assertEquals("--03-05", ContactDate.normalize(" --3-5 "))
        assertEquals("непонятно", ContactDate.normalize("непонятно"))
        assertNull(ContactDate.normalize("  "))
    }

    @Test fun russianTypeLabels() {
        assertEquals("Мобильный", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_MOBILE))
        assertEquals("Домашний", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_HOME))
        assertEquals("Рабочий", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_WORK))
        assertEquals("Основной", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_MAIN))
        assertEquals("Другой", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_OTHER))
        assertEquals("Автомобильный", ContactLabels.label(LabelKind.PHONE, Phone.TYPE_CAR))
        assertEquals("Дача", ContactLabels.label(LabelKind.PHONE, ContactLabels.CUSTOM, " Дача "))
        assertEquals("Своя метка", ContactLabels.label(LabelKind.PHONE, ContactLabels.CUSTOM, null))
        assertEquals("Рабочая", ContactLabels.label(LabelKind.EMAIL, Email.TYPE_WORK))
        assertEquals("День рождения", ContactLabels.label(LabelKind.EVENT, Event.TYPE_BIRTHDAY))
        assertEquals("Другое", ContactLabels.label(LabelKind.EVENT, 99))
        assertEquals("Сестра", ContactLabels.label(LabelKind.RELATION, Relation.TYPE_SISTER))
        assertEquals(Phone.TYPE_MOBILE, ContactLabels.defaultType(LabelKind.PHONE))
        assertEquals(ContactLabels.BIRTHDAY, Event.TYPE_BIRTHDAY)
        // В меню нет повторов типов.
        for (k in LabelKind.entries) {
            val types = ContactLabels.options(k).map { it.first }
            assertEquals(types.size, types.toSet().size)
            assertFalse(ContactLabels.CUSTOM in types)
        }
    }

    @Test fun savableAndNormalized() {
        assertFalse(ContactDraft().isSavable)
        assertFalse(ContactDraft(phones = listOf(Labeled("  ", Phone.TYPE_MOBILE)), note = "только заметка").isSavable)
        assertTrue(ContactDraft(phones = listOf(Labeled("+7 999 000-00-00", Phone.TYPE_MOBILE))).isSavable)
        assertTrue(ContactDraft(organization = "Пример").isSavable)
        assertTrue(ContactDraft(given = "Тест").isSavable)

        val d = ContactDraft(
            given = "  Тест ", phones = listOf(Labeled(" 123 ", Phone.TYPE_HOME, "лишняя метка"), Labeled("", Phone.TYPE_MOBILE)),
            emails = listOf(Labeled("a@example.com", ContactLabels.CUSTOM, "  ")), birthday = " ",
        ).normalized()
        assertEquals("Тест", d.given)
        assertEquals(listOf(Labeled("123", Phone.TYPE_HOME)), d.phones)
        assertEquals(listOf(Labeled("a@example.com", ContactLabels.CUSTOM, null)), d.emails)
        assertNull(d.birthday)
        assertEquals("Тест", d.displayName)
        assertEquals("Пример", ContactDraft(organization = "Пример").displayName)
    }

    @Test fun photoBytesComparedByContent() {
        val a = ContactDraft(given = "Тест", photo = byteArrayOf(1, 2, 3))
        val b = ContactDraft(given = "Тест", photo = byteArrayOf(1, 2, 3))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, b.copy(photo = byteArrayOf(1, 2)))
        assertNotEquals(a, b.copy(photo = null))
    }
}

package app.phoneapps.calls.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Хранилище скрытых контактов: только выдуманные номера +7000000xxxx. */
class HiddenContactsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun draft(given: String, vararg phones: String) = ContactDraft(
        given = given, family = "Тестовый",
        phones = phones.map { Labeled(it, 2) }, // 2 — мобильный
        emails = listOf(Labeled("test@example.invalid", 1)),
        organization = "Пример", note = "заметка", starred = true,
    )

    @Test fun savesReadsAndDeletes() {
        val dir = tmp.newFolder("hidden")
        val store = HiddenContactStore(dir)
        val id = store.save(draft("Контакт", "+70000000001"))
        assertTrue("id скрытого контакта отрицательный", id < 0)

        val c = store.get(id)!!
        assertEquals("Контакт Тестовый", c.name)
        assertEquals(listOf("0000000001"), c.keys)
        assertEquals("Пример", c.draft.organization)
        assertEquals("заметка", c.draft.note)
        assertTrue(c.draft.starred)
        assertEquals("test@example.invalid", c.draft.emails.single().value)
        assertEquals(1, store.all.value.size)

        // Новый экземпляр читает тот же файл: данные пережили перезапуск.
        val again = HiddenContactStore(dir)
        assertEquals(c.draft, again.get(id)!!.draft)

        assertTrue(again.delete(id))
        assertNull(again.get(id))
        assertTrue(again.list().isEmpty())
        assertNull(HiddenContactStore(dir).get(id))
        assertFalse(again.delete(id))
    }

    @Test fun findsByNumberInAnyFormat() {
        val store = HiddenContactStore(tmp.newFolder("hidden"))
        val id = store.save(draft("Контакт 2", "+7 000 000-00-02", "+70000000003"))
        assertEquals(id, store.find("+70000000002")?.id)
        assertEquals(id, store.find("80000000002")?.id)
        assertEquals(id, store.find("8 (000) 000-00-03")?.id)
        assertNull(store.find("+70000000009"))
        assertNull(store.find(""))
        assertNull(store.find(null))
    }

    @Test fun updatesInPlaceAndKeepsPhoto() {
        val dir = tmp.newFolder("hidden")
        val store = HiddenContactStore(dir)
        val photo = byteArrayOf(1, 2, 3, 4)
        val id = store.save(draft("Контакт 3", "+70000000004").copy(photo = photo))
        assertTrue(store.get(id)!!.hasPhoto)
        assertArrayEquals(photo, store.draft(id)!!.photo)

        // Правка без смены фото: id тот же, фото на месте, номер новый.
        val edited = store.draft(id)!!.copy(given = "Контакт 3б", phones = listOf(Labeled("+70000000005", 2)), photoChanged = false)
        assertEquals(id, store.save(edited))
        assertEquals(1, store.list().size)
        assertNull(store.find("+70000000004"))
        assertEquals(id, store.find("+70000000005")?.id)
        assertArrayEquals(photo, store.draft(id)!!.photo)

        // Фото удалено в редакторе.
        store.save(store.draft(id)!!.copy(photo = null, photoChanged = true))
        assertFalse(store.get(id)!!.hasPhoto)
        assertFalse(store.photoFile(id).exists())
    }

    @Test fun idsAreNotReused() {
        val dir = tmp.newFolder("hidden")
        val store = HiddenContactStore(dir)
        val a = store.save(draft("Контакт 4", "+70000000006"))
        store.delete(a)
        val b = HiddenContactStore(dir).save(draft("Контакт 5", "+70000000007"))
        assertTrue(b < a)
    }

    @Test fun rejectsEmptyContact() {
        val store = HiddenContactStore(tmp.newFolder("hidden"))
        val r = runCatching { store.save(ContactDraft()) }
        assertTrue(r.isFailure)
        assertTrue(store.list().isEmpty())
    }

    @Test fun vcardForHiddenContact() {
        val card = VcfBackup.card(draft("Контакт 6", "+70000000008").copy(note = "строка; с запятой, и\nпереносом"), byteArrayOf(9, 9, 9))
        assertTrue(card.startsWith("BEGIN:VCARD\r\nVERSION:3.0\r\n"))
        assertTrue(card.contains("N:Тестовый;Контакт 6;;;\r\n"))
        assertTrue(card.contains("FN:Контакт 6 Тестовый\r\n"))
        assertTrue(card.contains("TEL;TYPE=CELL:+70000000008\r\n"))
        assertTrue(card.contains("NOTE:строка\\; с запятой\\, и\\nпереносом\r\n"))
        assertTrue(card.contains("PHOTO;ENCODING=b;TYPE=JPEG:CQkJ\r\n"))
        assertTrue(card.endsWith("END:VCARD\r\n"))
        assertNotNull(card)
    }
}

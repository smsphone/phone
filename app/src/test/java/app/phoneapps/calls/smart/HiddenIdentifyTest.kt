package app.phoneapps.calls.smart

import app.phoneapps.calls.data.ContactDraft
import app.phoneapps.calls.data.HiddenContactStore
import app.phoneapps.calls.data.Labeled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Опознавание: скрытый контакт находится, если в системной книге номера нет. Номера выдуманные. */
class HiddenIdentifyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(): Pair<HiddenContactStore, Long> {
        val s = HiddenContactStore(tmp.newFolder("hidden"))
        val id = s.save(ContactDraft(given = "Скрытый", phones = listOf(Labeled("+70000000011", 2))))
        return s to id
    }

    @Test fun hiddenFoundWhenNoSystemContact() {
        val (s, id) = store()
        val ref = ContactResolver.resolve("8 000 000 00 11", system = { null }, hidden = s, photoUri = { "file:///x.jpg" })!!
        assertTrue(ref.hidden)
        assertEquals(id, ref.id)
        assertTrue(ref.id < 0)
        assertEquals("Скрытый", ref.name)
        assertEquals("file:///x.jpg", ref.photo)
    }

    @Test fun systemContactWins() {
        val (s, _) = store()
        val sys = ContactRef("Из книги", 42L, "lk", null)
        val ref = ContactResolver.resolve("+70000000011", system = { sys }, hidden = s)
        assertEquals(sys, ref)
        assertFalse(ref!!.hidden)
    }

    @Test fun unknownAndWithheldGiveNothing() {
        val (s, _) = store()
        assertNull(ContactResolver.resolve("+70000000012", system = { null }, hidden = s))
        assertNull(ContactResolver.resolve("", system = { null }, hidden = s))
        assertNull(ContactResolver.resolve(null, system = { null }, hidden = s))
        assertNull(ContactResolver.resolve("+70000000011", system = { null }, hidden = null))
    }

    @Test fun hiddenContactIsNotSilencedAsUnknown() {
        val (s, _) = store()
        val ref = ContactResolver.resolve("+70000000011", system = { null }, hidden = s)
        val info = CallerInfo("+70000000011", ref?.name, ref?.id, null, null, null, null, false, hidden = ref?.hidden == true)
        assertEquals("Скрытый", info.title)
        assertTrue(info.hidden)
        // «Звонят только контакты»: скрытый контакт — тоже контакт.
        val d = Screening.decide(info.raw, info.contactName != null, info.userHidden, info.bank, info.lookalikeOf,
            silenceLookalikes = true, silenceUnknown = true, silenceWithheld = true)
        assertFalse(d.silence)
    }
}

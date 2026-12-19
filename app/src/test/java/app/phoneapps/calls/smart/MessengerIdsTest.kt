package app.phoneapps.calls.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessengerIdsTest {
    @Test fun personJid() {
        assertEquals("+79990001234", MessengerIds.phoneFromJid("79990001234@s.whatsapp.net"))
        assertEquals("+79990001234", MessengerIds.phoneFromJid(" 79990001234@S.WhatsApp.Net "))
        assertEquals("+380501234567", MessengerIds.phoneFromJid("380501234567@c.us"))
    }

    @Test fun jidWithDeviceSuffix() {
        assertEquals("+79990001234", MessengerIds.phoneFromJid("79990001234:12@s.whatsapp.net"))
        assertEquals("+79990001234", MessengerIds.phoneFromJid("79990001234.0:3@s.whatsapp.net"))
    }

    @Test fun nonPersonJidsHaveNoNumber() {
        assertNull(MessengerIds.phoneFromJid("79990001234-1600000000@g.us"))
        assertNull(MessengerIds.phoneFromJid("120363000000000000@g.us"))
        assertNull(MessengerIds.phoneFromJid("status@broadcast"))
        assertNull(MessengerIds.phoneFromJid("1600000000@broadcast"))
        assertNull(MessengerIds.phoneFromJid("120363000000000000@newsletter"))
        assertNull(MessengerIds.phoneFromJid("123456789012345@lid"))
        assertNull(MessengerIds.phoneFromJid("79990001234"))
        assertNull(MessengerIds.phoneFromJid("abc@s.whatsapp.net"))
        assertNull(MessengerIds.phoneFromJid("123@s.whatsapp.net"))
        assertNull(MessengerIds.phoneFromJid(""))
        assertNull(MessengerIds.phoneFromJid(null))
    }

    @Test fun groupJids() {
        assertTrue(MessengerIds.isGroupJid("120363000000000000@g.us"))
        assertTrue(MessengerIds.isGroupJid("status@broadcast"))
        assertTrue(MessengerIds.isGroupJid("1@newsletter"))
        assertFalse(MessengerIds.isGroupJid("79990001234@s.whatsapp.net"))
        assertFalse(MessengerIds.isGroupJid("1@lid"))
        assertFalse(MessengerIds.isGroupJid(null))
    }

    @Test fun telUris() {
        assertEquals("+79990001234", MessengerIds.phoneFromTel("tel:+7 999 000-12-34"))
        assertEquals("+79990001234", MessengerIds.phoneFromTel("tel:%2B79990001234"))
        assertEquals("89990001234", MessengerIds.phoneFromTel("TEL:8(999)0001234"))
        assertEquals("+79990001234", MessengerIds.phoneFromTel("tel:+79990001234;ext=1"))
        assertNull(MessengerIds.phoneFromTel("mailto:a@b.c"))
        assertNull(MessengerIds.phoneFromTel("tel:900"))
        assertNull(MessengerIds.phoneFromTel("tel:abc1234567"))
        assertNull(MessengerIds.phoneFromTel("79990001234@s.whatsapp.net"))
        assertNull(MessengerIds.phoneFromTel(null))
    }

    @Test fun personFallbacks() {
        assertEquals("+79990001234", MessengerIds.phoneFromPerson("79990001234@s.whatsapp.net", null, whatsapp = true))
        assertEquals("+79990001234", MessengerIds.phoneFromPerson("x", "tel:+79990001234", whatsapp = false))
        // У Telegram JID не бывает: key без tel: ничего не даёт.
        assertNull(MessengerIds.phoneFromPerson("79990001234@s.whatsapp.net", null, whatsapp = false))
    }

    @Test fun avatarKeyNormalizes() {
        val k = "9990001234"
        assertEquals(k, MessengerIds.avatarKey("+7 999 000-12-34"))
        assertEquals(k, MessengerIds.avatarKey("8 (999) 000-12-34"))
        assertEquals(k, MessengerIds.avatarKey("79990001234"))
        assertEquals(k, MessengerIds.avatarKey(MessengerIds.phoneFromJid("79990001234@s.whatsapp.net")))
        assertEquals("380501234567", MessengerIds.avatarKey("+380 50 123 45 67"))
        assertNull(MessengerIds.avatarKey("900"))
        assertNull(MessengerIds.avatarKey(""))
        assertNull(MessengerIds.avatarKey(null))
        assertTrue(MessengerIds.sameNumber("+79990001234", "8 999 000 12 34"))
        assertFalse(MessengerIds.sameNumber("+79990001234", "+79990001235"))
        assertFalse(MessengerIds.sameNumber(null, null))
    }

    @Test fun lidIsHiddenIdWithoutNumber() {
        assertTrue(MessengerIds.isLidJid("235463126347885@lid"))
        assertNull(MessengerIds.phoneFromJid("235463126347885@lid"))
        assertFalse(MessengerIds.isLidJid("79990001234@s.whatsapp.net"))
        assertFalse(MessengerIds.isLidJid("120363000000000000@g.us"))
        assertFalse(MessengerIds.isLidJid("@lid"))
        assertFalse(MessengerIds.isLidJid(null))
    }
}

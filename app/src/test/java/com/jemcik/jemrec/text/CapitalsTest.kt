package com.jemcik.jemrec.text

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Deck and Multitrack write titles in capitals: each language's own. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CapitalsTest {
    @Test fun turkish() {
        RuntimeEnvironment.setQualifiers("+tr-rTR")
        assertEquals("BİLDİRİMLER", capitals("Bildirimler"))
        assertEquals("KAYIT IŞIĞI", capitals("Kayıt ışığı"))
        assertEquals("İptal edildi", capitalFirst("iptal edildi"))
    }

    /** A messenger's name is no Turkish word: no VİBER. */
    @Test fun messengersNames() {
        RuntimeEnvironment.setQualifiers("+tr-rTR")
        assertEquals("VIBER", capitalsOfName("Viber"))
        assertEquals("JITSI MEET", capitalsOfName("Jitsi Meet"))
    }

    /** A phone in Turkish whose JemRec is in English keeps English's. */
    @Test fun others() {
        for ((phone, small, large) in listOf(
            Triple("+en-rUS", "Settings", "SETTINGS"),
            Triple("+de-rDE", "Größe", "GRÖSSE"),
            Triple("+fr-rFR", "Appels à écouter", "APPELS À ÉCOUTER"),
            Triple("+hi-rIN", "सेटिंग", "सेटिंग"),
            Triple("+uk-rUA", "Дзвінки", "ДЗВІНКИ"),
        )) {
            RuntimeEnvironment.setQualifiers(phone)
            assertEquals(phone, large, capitals(small))
        }
    }
}

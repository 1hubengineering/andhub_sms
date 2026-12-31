package org.andhub.sms.platform

import com.google.i18n.phonenumbers.PhoneNumberUtil
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.junit.Assert.*
import org.junit.Test

class EthiopianPhoneNumbersTest {
    private val util = PhoneNumberUtil.getInstance()
    private val peers = PeerNormalizer(EthiopianPhoneNumbers)

    @Test
    fun canonicalizesEthiopianNationalAndInternationalFixtureForms() {
        val example = util.getExampleNumberForType("ET", PhoneNumberUtil.PhoneNumberType.MOBILE)
        val canonical = util.format(example, PhoneNumberUtil.PhoneNumberFormat.E164)
        val domestic = util.format(example, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
        val internationalPrefix = "00" + canonical.drop(1)
        assertTrue(peers.normalize(domestic) == PeerKey.Phone(canonical))
        assertTrue(peers.normalize(canonical) == PeerKey.Phone(canonical))
        assertTrue(peers.normalize(internationalPrefix) == PeerKey.Phone(canonical))
        val foreign = util.format(util.getExampleNumber("GB"), PhoneNumberUtil.PhoneNumberFormat.E164)
        assertTrue(peers.normalize(foreign) == PeerKey.Phone(foreign))
    }

    @Test
    fun keepsShortCodesAndExactSenderIdentitiesSeparateAndRejectsMalformedValues() {
        val syntheticCode = (1..5).joinToString("")
        assertTrue(peers.normalize(syntheticCode) == PeerKey.ShortCode(syntheticCode))
        assertEquals(PeerKey.ShortCode("00123"), peers.normalize("00123"))
        assertEquals(PeerKey.ShortCode("00123"), peers.normalize("00 1 23"))
        assertNotEquals(peers.normalize("00123"), peers.normalize("123"))
        assertTrue(peers.normalize("LAB") == PeerKey.SenderId("LAB"))
        assertNotEquals(peers.normalize("LAB"), peers.normalize("L\u0410B"))
        assertNotEquals(peers.normalize("Lab"), peers.normalize("LAB"))
        assertNull(peers.normalize("L\u200BAB"))
        assertNull(peers.normalize("+"))
        assertNull(peers.normalize("+0000000"))
        assertNull(peers.normalize(" "))
        assertNull(peers.normalize(null))
        assertNull(peers.normalize("A".repeat(65)))
    }
}

package org.andhub.sms.core.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class InboxBetaDisclosureTest {
    @Test
    fun recognizesOrdinaryNoticesAndReceipts() {
        assertEquals(SmsContentClass.ORDINARY, classify("Your order is ready for pickup."))
        assertEquals(SmsContentClass.TRANSACTION, classify("Payment received: ETB 147.35. Reference: BETA7Z41."))
        assertEquals(SmsContentClass.TRANSACTION, classify("You paid ETB 45. Transaction ID: REF-A451."))
    }

    @Test
    fun separatesVerificationAndWithholdsProtectedOrUnverifiedFormats() {
        assertEquals(SmsContentClass.VERIFICATION_CODE, classify("Your verification code is 824163. Do not share this code."))
        assertEquals(SmsContentClass.PROTECTED, classify("Your password reset code is 824163."))
        assertEquals(SmsContentClass.PROTECTED, classify("Payment received: ETB 147.35. Reference: BETA7Z41. Your PIN is 824163."))
        assertEquals(SmsContentClass.UNCLASSIFIED, classify("Payment received: ETB 147.35. Reference: BETA7Z41. Send the other SMS."))
        assertEquals(SmsContentClass.UNCLASSIFIED, classify("824163"))
        assertEquals(SmsContentClass.UNCLASSIFIED, classify("Your order is ready for pickup.\n824163"))
        assertEquals(SmsContentClass.UNCLASSIFIED, classify("Your order is ready for pickup.\u200b"))
        assertEquals(SmsContentClass.UNCLASSIFIED, classify(null))
    }

    private fun classify(body: String?) = InboxBetaDisclosure.classify(
        SmsRow(SmsPosition(100L, 1L), SmsDirection.INBOX, "BANK-A", 1, body, 0L),
    )
}

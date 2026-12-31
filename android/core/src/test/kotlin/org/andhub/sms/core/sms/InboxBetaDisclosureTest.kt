package org.andhub.sms.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun telebirrTransferSharesOnlyTheAmountAndDirection() {
        val result = InboxBetaDisclosure.disclose(telebirrRow(telebirrFixture))
        assertEquals(SmsContentClass.TRANSACTION, result.classification)
        assertEquals("Telebirr transfer sent: ETB 12.50.", result.body)

        val variants = listOf(
            telebirrRow(telebirrFixture, "OTHER"),
            telebirrRow(telebirrFixture, direction = SmsDirection.SENT),
            telebirrRow(telebirrFixture.replace("Example User", "Example PIN")),
            telebirrRow(telebirrFixture.replace("transferred", "requested")),
            telebirrRow(telebirrFixture.replace("12.50", "0.00")),
            telebirrRow(telebirrFixture.replace("ethiotelecom.et", "example.test")),
            telebirrRow("$telebirrFixture\nExtra text"),
        )
        for (variant in variants) assertNull(InboxBetaDisclosure.disclose(variant).body)
    }

    @Test
    fun cbeProjectsPrincipalForTheSupportedDebitAndCreditFormats() {
        val candidates = listOf(
            cbeDebitFixture to "CBE account debited: ETB 26.00.",
            cbeOutgoingFixture to "CBE account debited: ETB 1,125.50.",
            cbeIncomingFixture to "CBE account credited: ETB 42.75.",
        )
        for ((body, projection) in candidates) {
            val result = InboxBetaDisclosure.disclose(cbeRow(body))
            assertEquals(SmsContentClass.TRANSACTION, result.classification)
            assertEquals(projection, result.body)
        }
    }

    @Test
    fun cbeWithholdsWrongSendersAndAlteredReceipts() {
        val candidates = listOf(
            cbeRow(cbeDebitFixture, sender = "ALTERNATE"),
            cbeRow(cbeDebitFixture, direction = SmsDirection.SENT),
            cbeRow(cbeDebitFixture.replace("has occurred", "is pending")),
            cbeRow(cbeDebitFixture.replace("26.00", "0.00")),
            cbeRow(cbeDebitFixture.replace("26.00", "1,00.00")),
            cbeRow(cbeDebitFixture.replace("Example Customer", "Example Password")),
            cbeRow(cbeDebitFixture.replace("fixture.cbe.com.et", "example.invalid")),
            cbeRow(cbeIncomingFixture + " unexpected text"),
        )
        for (row in candidates) assertNull(InboxBetaDisclosure.disclose(row).body)
    }

    @Test
    fun cbeAcceptsDisasterRecoveryOnlyAtTheKnownFeePosition() {
        val receipt = cbeDebitFixture.replace("Test Levy", "Disaster Recovery")
        assertEquals(
            "CBE account debited: ETB 26.00.",
            InboxBetaDisclosure.disclose(cbeRow(receipt)).body,
        )
        for (protectedReceipt in listOf(
            receipt.replace("Disaster Recovery", "Account Recovery"),
            receipt.replace("Example Customer", "Example Recovery"),
            receipt.replace("Example Customer", "Example OTP"),
            receipt.replace("fictional-cbe-receipt", "recovery-code"),
        )) {
            val result = InboxBetaDisclosure.disclose(cbeRow(protectedReceipt))
            assertEquals(SmsContentClass.PROTECTED, result.classification)
            assertNull(result.body)
        }
    }

    private fun classify(body: String?) = InboxBetaDisclosure.classify(
        SmsRow(SmsPosition(100L, 1L), SmsDirection.INBOX, "BANK-A", 1, body, 0L),
    )
}

internal fun telebirrRow(
    body: String,
    sender: String = "Telebirr",
    direction: SmsDirection = SmsDirection.INBOX,
) = SmsRow(SmsPosition(100L, 1L), direction, sender, 1, body, 0L)

internal val telebirrFixture = """
    Dear Example User,
    You have transferred ETB 12.50 to Example Shop (00****00) on 01/01/2000 01:02:03. Your transaction number is TEST-ONLY. The service fee is ETB 1.00 and 15% VAT on the service fee is ETB 0.15. Your current test-wallet account balance is ETB 46.00. To download your payment receipt please click this link: https://example.ethiotelecom.et/fixture-only

    Thank you for using telebirr
    Ethio telecom
""".trimIndent()

internal fun cbeRow(
    body: String,
    sender: String = "CBE",
    direction: SmsDirection = SmsDirection.INBOX,
) = SmsRow(SmsPosition(100L, 1L), direction, sender, 1, body, 0L)

private const val CBE_TEST_FEES = "Service charge of ETB 1.00 and VAT(15%) of ETB 0.15 and Test Levy(2%) of 0.02" +
    " with total of ETB 27.17. "
private const val CBE_TEST_FOOTER = "Your current balance is ETB 901.01. Thanks for banking with CBE. " +
    "https://fixture.cbe.com.et/fictional-cbe-receipt For Help: https://example.org/fictional-help"

private const val cbeDebitFixture = "Dear Example Customer Debit transaction of ETB 26.00" +
    " has occurred on your account 00********01. $CBE_TEST_FEES$CBE_TEST_FOOTER"

private const val cbeOutgoingFixture = "Dear Example Customer You have successfully transferred ETB 1,125.50" +
    " from account 00********01 to account 00********02 (Example Shop). $CBE_TEST_FEES$CBE_TEST_FOOTER"

internal const val cbeIncomingFixture = "Dear Example Customer You have received ETB 42.75" +
    " from account 00********02 (Example Sender) to your account 00********01. $CBE_TEST_FOOTER"

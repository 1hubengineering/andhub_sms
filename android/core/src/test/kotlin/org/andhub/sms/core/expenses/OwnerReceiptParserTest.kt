package org.andhub.sms.core.expenses

import org.andhub.sms.core.sms.InboxBetaDisclosure
import org.andhub.sms.core.sms.cbeIncomingFixture
import org.andhub.sms.core.sms.cbeRow
import org.andhub.sms.core.sms.telebirrFixture
import org.andhub.sms.core.sms.telebirrRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnerReceiptParserTest {
    @Test
    fun cbeTransferRetainsMaskedAccountsAndNamesInOwnerDetails() {
        val receipt = requireNotNull(OwnerReceiptParser.parse("CBE", cbeIncomingFixture))

        assertEquals(ReceiptTransaction("ETB", 4_275, ReceiptDirection.CREDIT), receipt.transaction)
        assertEquals("Transfer received", receipt.kind)
        assertEquals("Example Sender", receipt.fromName)
        assertEquals("00********02", receipt.fromAccount)
        assertEquals("Example Customer", receipt.toName)
        assertEquals("00********01", receipt.toAccount)
        assertEquals(90_101L, receipt.balanceMinorUnits)
        assertEquals("CBE account credited: ETB 42.75.", InboxBetaDisclosure.disclose(cbeRow(cbeIncomingFixture)).body)
    }

    @Test
    fun telebirrTransferRetainsTheMaskedRecipientAndFees() {
        val receipt = requireNotNull(OwnerReceiptParser.parse("127", telebirrFixture))

        assertEquals(ReceiptTransaction("ETB", 1_250, ReceiptDirection.DEBIT), receipt.transaction)
        assertEquals("Transfer sent", receipt.kind)
        assertEquals("Example User", receipt.fromName)
        assertEquals("Example Shop", receipt.toName)
        assertEquals("00****00", receipt.toPhone)
        assertEquals(115L, receipt.feeMinorUnits)
        assertEquals("TEST-ONLY", receipt.reference)
        assertEquals("Telebirr transfer sent: ETB 12.50.", InboxBetaDisclosure.disclose(telebirrRow(telebirrFixture)).body)
    }

    @Test
    fun classifiesTelebirrBankAndWalletCreditsWithoutUsingTheBalanceAsTheAmount() {
        val bank = requireNotNull(OwnerReceiptParser.parse("Telebirr", bankCredit))
        val wallet = requireNotNull(OwnerReceiptParser.parse("127", walletCredit))

        assertEquals(ReceiptTransaction("ETB", 125_075, ReceiptDirection.CREDIT), bank.transaction)
        assertEquals("Example Bank", bank.fromName)
        assertEquals("Example Customer", bank.toName)
        assertEquals("00000001", bank.toAccount)
        assertEquals("BANK-FIXTURE", bank.reference)
        assertEquals(1_500_000L, bank.balanceMinorUnits)
        assertEquals(bank, OwnerReceiptParser.parse("127", bankCredit.replace("00000001.", "00000001 wallet.")))
        assertEquals(ReceiptTransaction("ETB", 2_000, ReceiptDirection.CREDIT), wallet.transaction)
        assertEquals("Example Sender", wallet.fromName)
        assertEquals("00*****01", wallet.fromPhone)
        assertNull(wallet.toName)
        assertEquals("WALLET-FIXTURE", wallet.reference)
        assertNull(InboxBetaDisclosure.disclose(telebirrRow(bankCredit)).body)
        assertNull(InboxBetaDisclosure.disclose(telebirrRow(walletCredit)).body)
    }

    @Test
    fun readsTheWalletHolderAfterTheAccountInATelebirrBankCredit() {
        val receiptText = bankCredit.replace("00000001.", "+00 **** 01 - Example Wallet Holder.")
        val receipt = requireNotNull(OwnerReceiptParser.parse("127", receiptText))

        assertEquals(ReceiptTransaction("ETB", 125_075, ReceiptDirection.CREDIT), receipt.transaction)
        assertEquals("Example Bank", receipt.fromName)
        assertEquals("+00 **** 01", receipt.toAccount)
        assertEquals("Example Wallet Holder", receipt.toName)
        assertEquals("BANK-FIXTURE", receipt.reference)
        assertEquals(1_500_000L, receipt.balanceMinorUnits)
        assertNull(InboxBetaDisclosure.disclose(telebirrRow(receiptText)).body)
    }

    @Test
    fun readsTelebirrWalletCreditsWithThePhoneAdjacentToTheSenderName() {
        val receiptText = walletCredit.replace("Sender (", "Sender(")
        val receipt = requireNotNull(OwnerReceiptParser.parse("127", receiptText))

        assertEquals(ReceiptTransaction("ETB", 2_000, ReceiptDirection.CREDIT), receipt.transaction)
        assertEquals("Example Sender", receipt.fromName)
        assertEquals("00*****01", receipt.fromPhone)
        assertEquals("WALLET-FIXTURE", receipt.reference)
        assertEquals(4_600L, receipt.balanceMinorUnits)
        assertNull(InboxBetaDisclosure.disclose(telebirrRow(receiptText)).body)
    }

    @Test
    fun keepsCbeCreditNoticesAndAtmWithdrawalsDistinct() {
        val credit = requireNotNull(OwnerReceiptParser.parse("CBE", cbeCreditNotice))
        val withdrawal = requireNotNull(OwnerReceiptParser.parse("CBE", cbeWithdrawal))

        assertEquals("Credit notice", credit.kind)
        assertEquals(ReceiptTransaction("ETB", 12_550, ReceiptDirection.CREDIT), credit.transaction)
        assertEquals("Example Other", credit.fromName)
        assertEquals("00********01", credit.toAccount)
        assertEquals("Cash withdrawal", withdrawal.kind)
        assertEquals(ReceiptTransaction("ETB", 100_000, ReceiptDirection.DEBIT), withdrawal.transaction)
        assertEquals("00********01", withdrawal.fromAccount)
        assertEquals(115L, withdrawal.feeMinorUnits)
    }

    @Test
    fun preservesPhoneShapedWalletIdentifiersAndAllowsReceiptLayoutSpacing() {
        val spacedWallet = bankCredit.replace("00000001.", "+00 **** 01 wallet.")
            .replace("by transaction", "by\u00a0transaction")
            .replace("Your current balance", "Your current\u202fbalance")
        val credit = requireNotNull(OwnerReceiptParser.parse("127", spacedWallet))
        val cbeLink = cbeCreditNotice.replace("more information https://fixture.cbe.com.et/", "e-receipt: https://fixture.cbe.com.et:8443/")

        assertEquals("+00 **** 01", credit.toAccount)
        assertEquals(125_075L, credit.transaction.minorUnits)
        assertEquals(12_550L, OwnerReceiptParser.parse("CBE", cbeLink)?.transaction?.minorUnits)
    }

    @Test
    fun readsTelebirrPackageAndServiceFeePayments() {
        val packageReceipt = requireNotNull(OwnerReceiptParser.parse("127", packagePurchase))
        val serviceReceipt = requireNotNull(OwnerReceiptParser.parse("127", servicePayment))

        assertEquals("Package purchase", packageReceipt.kind)
        assertEquals(ReceiptTransaction("ETB", 4_500, ReceiptDirection.DEBIT), packageReceipt.transaction)
        assertEquals("00*****01", packageReceipt.toPhone)
        assertEquals("PACKAGE-FIXTURE", packageReceipt.reference)
        assertEquals("Service fee", serviceReceipt.kind)
        assertEquals(ReceiptTransaction("ETB", 100, ReceiptDirection.DEBIT), serviceReceipt.transaction)
        assertEquals("00*****01", serviceReceipt.fromPhone)
        assertEquals(0L, serviceReceipt.feeMinorUnits)
    }

    @Test
    fun rejectsLookalikesAndAirtimeBeforeTheyEnterTotals() {
        assertNull(OwnerReceiptParser.parse("1127", bankCredit))
        assertNull(OwnerReceiptParser.parse("CBE", bankCredit))
        for (body in listOf(
            bankCredit.replace("1,250.75", "0"),
            bankCredit.replace("1,250.75", "1,25.75"),
            bankCredit.replace("Example Bank", "OTP Example"),
            bankCredit.replace("Example Bank", "Failed Bank"),
            bankCredit.replace("00000001.", "00000001 - Sign-in Verification."),
            bankCredit + "\nUnexpected text",
            walletCredit.replace("ETB 20 from", "ETB 20 airtime from"),
            walletCredit.replace("ETB 20 from Example Sender (", "ETB 20 airtime from Example Sender("),
            walletCredit.replace("Sender (", "Sender(").replace("Your transaction number is WALLET-FIXTURE.", ""),
        )) {
            assertNull(OwnerReceiptParser.parse("127", body))
        }
    }
}

private val bankCredit = """
    Dear Example Customer,
    You have received ETB 1,250.75 by transaction number BANK-FIXTURE on 01/01/2000 01:02:03 from Example Bank to your telebirr account 00000001.
    Your current balance is ETB 15,000.00.
    Thank you for using telebirr
    Ethio telecom
""".trimIndent()

private val walletCredit = """
    Dear Customer
    You have received ETB 20 from Example Sender (00*****01) on 01/01/2000 01:02:03. Your transaction number is WALLET-FIXTURE.
    Your current standard account balance is ETB 46.00.
    Thank you for using telebirr
    Ethio telecom
""".trimIndent()

private const val cbeCreditNotice = "Dear Example Customer your account 00********01 has been credited by Example Other" +
    " with ETB 125.50. Your current balance is ETB 910.00. Thank you for banking with CBE! For more information" +
    " https://fixture.cbe.com.et/fictional-cbe-receipt"

private const val cbeWithdrawal = "Dear Example Customer, an ATM withdrawal of ETB 1000 was made from your account" +
    " 00********01. If you authorized this transaction, no further action is required. If not, please contact the bank immediately." +
    " Service charge of ETB 1.00 and VAT(15%) of ETB 0.15 and Disaster Recovery(2%) of 0 with total of ETB 1.15." +
    " Your current balance is ETB 910.00. Thanks for banking with CBE." +
    " https://fixture.cbe.com.et/fictional-cbe-receipt For Help: https://example.org/fictional-help"

private val packagePurchase = """
    Dear Example Customer
    You have paid ETB 45 for a weekly package purchase made for 00*****01 on 01/01/2000 01:02:03. Your transaction number is PACKAGE-FIXTURE. Your current balance is ETB 100.00.
    To download your payment receipt please click this link: https://example.ethiotelecom.et/fixture-only

    Thank you for using telebirr
    Ethio telecom
""".trimIndent()

private val servicePayment = """
    Dear Example Customer
    You have paid ETB 1 for service fee from 00*****01 Ethio telecom telebirr account on 01/01/2000 01:02:03.
    The service fee is ETB 0 and 15% VAT on the service fee is ETB 0. Your transaction number is FEE-FIXTURE. Your current balance is ETB 100.00.
    To download your payment receipt please click this link: https://example.ethiotelecom.et/fixture-only
    Thank you for using telebirr
    Ethio telecom
""".trimIndent()

package org.andhub.samples.expenses

import org.andhub.sms.core.expenses.ExpenseReceiptParser
import org.andhub.sms.core.expenses.ReceiptDirection
import org.andhub.sms.core.expenses.ReceiptRule
import org.andhub.sms.core.expenses.ReceiptTransaction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseReceiptParserTest {
    @Test
    fun parsesMinimizedCbeCreditsAndDebits() {
        val credit = "CBE account credited: ETB 42.75."
        val debit = "CBE account debited: ETB 1,125.50."
        assertEquals(ReceiptTransaction("ETB", 4275, ReceiptDirection.CREDIT), ExpenseReceiptParser.parse("CBE", credit))
        assertEquals(ReceiptTransaction("ETB", 112550, ReceiptDirection.DEBIT), ExpenseReceiptParser.parse("CBE", debit))
        assertNull(ExpenseReceiptParser.parse("Telebirr", credit))
    }

    @Test
    fun parsesMinimizedTelebirrTransfersFromTheTelebirrSender() {
        val body = "Telebirr transfer sent: ETB 12.50."
        assertEquals(ReceiptTransaction("ETB", 1250, ReceiptDirection.DEBIT), ExpenseReceiptParser.parse("Telebirr", body))
        assertNull(ExpenseReceiptParser.parse("CBE", body))
    }

    @Test
    fun builtInFormatsReturnExactMinorUnitsAndDirection() {
        assertEquals(
            ReceiptTransaction("ETB", 14735, ReceiptDirection.CREDIT),
            ExpenseReceiptParser.parse("CBE", "Payment received: ETB 147.35. Reference: TEST-A1."),
        )
        assertEquals(
            ReceiptTransaction("ETB", 10000, ReceiptDirection.DEBIT),
            ExpenseReceiptParser.parse("telebirr", "You paid ETB 100. Transaction ID: TEST-A2"),
        )
        assertEquals(
            ReceiptTransaction("ETB", 120400, ReceiptDirection.DEBIT),
            ExpenseReceiptParser.parse("CBE", "Account debited: ETB 1,204. Reference: TEST-A3."),
        )
        assertNull(ExpenseReceiptParser.parse("LAB-WALLET", "You paid ETB 100. Transaction ID: TEST-A2"))
        assertNull(ExpenseReceiptParser.parse("CBE-ALTERNATE", "You paid ETB 100. Transaction ID: TEST-A2"))
        assertNull(ExpenseReceiptParser.parse("Teleb\u0131rr", "You paid ETB 100. Transaction ID: TEST-A2"))
    }

    @Test
    fun unsafeAmountsAndUnsettledMessagesDoNotParse() {
        val rejected = listOf(
            "You paid ETB 0.00. Reference: TEST-A1.",
            "You paid ETB -25.00. Reference: TEST-A1.",
            "You paid ETB 12,34.00. Reference: TEST-A1.",
            "You paid ETB 12.345. Reference: TEST-A1.",
            "You paid ETB 1000000000. Reference: TEST-A1.",
            "You paid ETB 12.00. Balance ETB 500. Reference: TEST-A1.",
            "You paid ETB 12.00. Fee ETB 5. Reference: TEST-A1.",
            "You paid ETB 12.00. Payment pending. Reference: TEST-A1.",
            "You paid ETB 12.00. Reference: TEST-A1. Your OTP is 0000.",
        )
        for (message in rejected) {
            assertNull(ExpenseReceiptParser.parse("CBE", message))
        }
    }

    @Test
    fun localRuleUsesLiteralBoundariesAndExactSender() {
        val rule = ReceiptRule("LAB-WALLET", "You paid (ETB) ", ".", "ETB", ReceiptDirection.DEBIT)
        val body = "You paid (ETB) 0.01. Reference: TEST-A1."
        val expected = ReceiptTransaction("ETB", 1, ReceiptDirection.DEBIT)

        assertTrue(ExpenseReceiptParser.validateRule(rule))
        assertEquals(expected, ExpenseReceiptParser.preview(rule, "LAB-WALLET", body))
        assertEquals(expected, ExpenseReceiptParser.parse("LAB-WALLET", body, listOf(rule)))
        assertNull(ExpenseReceiptParser.preview(rule, "lab-wallet", body))
        assertNull(ExpenseReceiptParser.preview(rule, "LAB-WALLET", "Older notice. $body"))
        assertNull(ExpenseReceiptParser.preview(rule, "LAB-WALLET", "$body Extra text."))
        assertNull(ExpenseReceiptParser.preview(rule, "LAB-WALLET", "You paid (ETB) 0.01!"))
        assertEquals("ReceiptRule", rule.toString())
    }

    @Test
    fun weakUnsafeOrConflictingRulesDoNotCreateAReceipt() {
        val rule = ReceiptRule("CBE", "You paid ETB ", ".", "ETB", ReceiptDirection.DEBIT)
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "ETB ")))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "You paid ")))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "You paid ETB 42 ")))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "You paid ETB ", suffix = " for fees.")))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "You paid ETB\n")))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(prefix = "You paid ETB " + " ".repeat(80))))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(currency = "USD")))

        val body = "You paid ETB 10. Reference: TEST-A1."
        val opposite = rule.copy(direction = ReceiptDirection.CREDIT)
        assertFalse(ExpenseReceiptParser.validateRule(opposite))
        assertNull(ExpenseReceiptParser.preview(opposite, "CBE", body))
        assertNull(ExpenseReceiptParser.parse("LAB-WALLET", body, listOf(opposite.copy(sender = "LAB-WALLET"))))
        assertFalse(ExpenseReceiptParser.validateRule(rule.copy(suffix = " received.")))
        assertEquals(
            ReceiptTransaction("ETB", 1000, ReceiptDirection.DEBIT),
            ExpenseReceiptParser.parse("CBE", body, listOf(opposite, rule)),
        )
    }

    @Test
    fun reviewRequiresPlausibleReceiptText() {
        assertTrue(ExpenseReceiptParser.isReviewable("You paid ETB 12.00. Reference: TEST-A1."))
        assertFalse(ExpenseReceiptParser.isReviewable("Your order is ready for pickup."))
        assertFalse(ExpenseReceiptParser.isReviewable("Available balance: ETB 50.00."))
        assertFalse(ExpenseReceiptParser.isReviewable("Service fee: ETB 5.00."))
        assertFalse(ExpenseReceiptParser.isReviewable("You received ETB 10.00. Your verification code is 0000."))
    }
}

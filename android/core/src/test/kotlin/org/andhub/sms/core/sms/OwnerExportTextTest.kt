package org.andhub.sms.core.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerExportTextTest {
    @Test
    fun credentialMessagesAreIneligibleEvenWhenKeywordsMatch() {
        val search = OwnerExportText.create("fixture", "phrase", "")
        val messages = listOf(
            "Fixture. Your O.T.P is 123456.",
            "Fixture password reset details",
            "Fixture https://example.invalid/account/verify?token=test",
            "Fixture የማረጋገጫ ኮድ 123456",
            "Fixture ｐａｓｓｗｏｒｄ confirmation",
        )
        messages.forEach { assertFalse(search.matches(it)) }
        assertTrue(search.matches("Fixture transfer, Disaster Recovery fee."))
        assertFalse(OwnerExportText.create("", "phrase", "").matches("123456"))
    }

    @Test
    fun searchCombinesKeywordModeAndExclusions() {
        assertTrue(OwnerExportText.create("sample amount", "phrase", "").matches("Sample amount: 12.50"))
        assertFalse(OwnerExportText.create("sample amount", "phrase", "").matches("Amount for sample: 12.50"))
        assertTrue(OwnerExportText.create("sent umbrella", "any", "").matches("Sent sample"))
        assertFalse(OwnerExportText.create("sent umbrella", "all", "").matches("Sent sample"))
        assertTrue(OwnerExportText.create("sample ደረሰኝ", "all", "").matches("Sample ደረሰኝ"))
        assertFalse(OwnerExportText.create("sample", "all", "void").matches("Sample void"))
    }

    @Test
    fun longOrdinaryMessagesMatchThroughTheLastSupportedCodeUnit() {
        val tail = " receipt-end"
        val body = "x".repeat(OwnerExportText.MAX_BODY_LENGTH - tail.length) + tail
        assertTrue(OwnerExportText.create("receipt-end", "phrase", "").matches(body))
        assertTrue(OwnerExportText.create("receipt-end$", "regex", "").matches(body))
        assertFalse(OwnerExportText.create("", "phrase", "receipt-end").matches(body))
        assertFalse(OwnerExportText.create("", "phrase", "").matches("$body!"))
    }

    @Test
    fun longMessagesWithCredentialCuesAreIneligibleEvenWithoutAKeywordFilter() {
        val unfiltered = OwnerExportText.create("", "phrase", "")
        val search = OwnerExportText.create("fixture", "phrase", "")
        val protectedTails = listOf(
            " Your O.T.P is 123456.",
            " Account recovery details",
            " ｐａｓｓｗｏｒｄ confirmation",
            " የማረጋገጫ ኮድ 123456",
            " https://example.invalid/" + "path/".repeat(1_000) + "verify?token=test",
        )
        for (tail in protectedTails) {
            val leadingText = "fixture "
            val body = leadingText + "x".repeat(OwnerExportText.MAX_BODY_LENGTH - leadingText.length - tail.length) + tail
            assertFalse(unfiltered.matches(body))
            assertFalse(search.matches(body))
        }
    }

    @Test
    fun authenticationLinkScreeningDistinguishesLongPathsFromFollowingText() {
        val search = OwnerExportText.create("fixture", "phrase", "")
        val url = "https://example.invalid/" + "path/".repeat(1_000)
        assertTrue(search.matches("Fixture ${url}statement, or verify the price."))
        assertFalse(search.matches("Fixture ${url}verify for the account."))
    }

    @Test
    fun regexUsesLinearMatchingAndHonorsExclusions() {
        val amounts = OwnerExportText.create("ETB [0-9]+\\.[0-9]{2}", "regex", "void")
        assertTrue(amounts.matches("etb 12.50"))
        assertFalse(amounts.matches("ETB 12.50 void"))
        assertFalse(OwnerExportText.create("(a+)+b", "regex", "").matches("a".repeat(OwnerExportText.MAX_BODY_LENGTH)))
    }

    @Test(expected = InvalidOwnerExportRegex::class)
    fun regexRejectsUnsupportedLookbehind() {
        OwnerExportText.create("(?<=ETB)[0-9]+", "regex", "")
    }

    @Test(expected = InvalidOwnerExportRegex::class)
    fun regexRejectsUnclosedGroup() {
        OwnerExportText.create("(", "regex", "")
    }
}

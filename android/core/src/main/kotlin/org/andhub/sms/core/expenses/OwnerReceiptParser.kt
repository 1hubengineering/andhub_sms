package org.andhub.sms.core.expenses

import java.util.Locale

/** Parsed fields for the local owner UI. These fields do not cross the client disclosure boundary. */
data class OwnerReceipt(
    val transaction: ReceiptTransaction,
    val kind: String,
    val fromName: String? = null,
    val fromPhone: String? = null,
    val fromAccount: String? = null,
    val toName: String? = null,
    val toPhone: String? = null,
    val toAccount: String? = null,
    val feeMinorUnits: Long? = null,
    val balanceMinorUnits: Long? = null,
    val reference: String? = null,
) {
    override fun toString(): String = "OwnerReceipt"
}

/** Recognizes completed transaction layouts for known providers and leaves uncertain receipts for review. */
object OwnerReceiptParser {
    private const val CURRENCY = "ETB"
    private const val MAX_BODY = 1_024
    private const val AMOUNT = "(?:[0-9]{1,9}|[0-9]{1,3}(?:,[0-9]{3}){1,2})(?:\\.[0-9]{2})?"
    private const val NAME = "[\\p{L}][\\p{L}\\p{M}0-9 .,'/&-]{0,79}"
    private const val ACCOUNT = "(?:[0-9]{5,22}|[0-9]{1,8}[*X•]{3,14}[0-9]{1,8})"
    private const val PHONE = "\\+?[0-9*X•][0-9*X• -]{3,22}[0-9*X•]"
    private const val DATE = "[0-9]{1,4}[/-][0-9]{1,2}[/-][0-9]{1,4} [0-9]{1,2}:[0-9]{2}:[0-9]{2}"
    private const val REFERENCE = "[A-Z0-9][A-Z0-9-]{3,39}"
    private const val GREETING = "Dear (?<ownerName>$NAME?),? "
    private const val CBE_FEES =
        " Service charge of ETB (?<baseFee>$AMOUNT) and VAT\\([0-9]{1,2}%\\) of ETB (?<vatFee>$AMOUNT)" +
            " and (?<additionalFee>[A-Z]{2,20}(?: [A-Z]{2,20}){0,3})\\([0-9]{1,2}%\\)" +
            " of (?<otherFee>$AMOUNT) with total of ETB $AMOUNT\\."
    private const val CBE_FOOTER =
        " Your current balance is ETB (?<balance>-?$AMOUNT)\\. Thanks for banking with CBE\\. " +
            "https://(?:[A-Z0-9-]{1,63}\\.){1,3}cbe\\.com\\.et/[!-~]{1,256}" +
            " For [A-Z]{2,20}: https://(?:[A-Z0-9-]{1,63}\\.){1,4}[A-Z]{2,16}/[!-~]{1,256}"
    private const val CBE_CREDIT_FOOTER =
        " Your current balance is ETB (?<balance>-?$AMOUNT)\\. Thank you for banking with CBE!" +
            " For [A-Z]{1,20}(?:[ -][A-Z]{1,20}){0,5}[.:]?" +
            " https://(?:[A-Z0-9-]{1,63}\\.){1,4}[A-Z]{2,16}(?::[0-9]{1,5})?(?:/[!-~]{0,256})?"
    private const val TELE_REFERENCE = " Your transaction number is (?<reference>$REFERENCE)\\."
    private const val TELE_FEES =
        " The service fee is ETB (?<baseFee>$AMOUNT) and [0-9]{1,2}% VAT on the service fee is ETB (?<vatFee>$AMOUNT)\\."
    private const val TELE_BALANCE = " Your current [A-Z-]{2,30} account balance is ETB (?<balance>-?$AMOUNT)\\."
    private const val TELE_SIMPLE_BALANCE = " Your current balance is ETB (?<balance>-?$AMOUNT)\\."
    private const val TELE_BRANDING = " Thank you for using telebirr[.!]? Ethio telecom[.!]?"
    private const val TELE_FOOTER =
        " To download your payment [A-Z-]{3,24} please click this link: https://" +
            "(?:[A-Z0-9-]{1,63}\\.){1,4}ethiotelecom\\.et/[!-~]{1,256}$TELE_BRANDING"

    private val whitespace = Regex("[ \\t\\r\\n\\u00a0\\u2007\\u202f]+")
    private val sensitive = Regex(
        "\\b(?:password|passphrase|PIN|OTP|verification|one[- ]time|security code|recovery|reset|activation|secret|sign[ -]in|login)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val unsettled = Regex(
        "\\b(?:pending|scheduled|failed|unsuccessful|declined|cancelled|canceled|reversed|reversal)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val field = Regex("\\(\\?<([A-Za-z][A-Za-z0-9]*)>")

    private class Template(
        val cue: String,
        val kind: String,
        val direction: ReceiptDirection,
        expression: String,
    ) {
        val pattern = Regex(expression, RegexOption.IGNORE_CASE)
        val fields = field.findAll(expression).map { it.groupValues[1] }.toSet()
    }

    private val cbe = listOf(
        Template(
            "You have successfully transferred ETB", "Transfer sent", ReceiptDirection.DEBIT,
            "${GREETING}You have successfully transferred ETB (?<amount>$AMOUNT) from account (?<fromAccount>$ACCOUNT)" +
                " to account (?<toAccount>$ACCOUNT) \\((?<toName>$NAME)\\)\\.$CBE_FEES$CBE_FOOTER",
        ),
        Template(
            "You have received ETB", "Transfer received", ReceiptDirection.CREDIT,
            "${GREETING}You have received ETB (?<amount>$AMOUNT) from account (?<fromAccount>$ACCOUNT)" +
                " \\((?<fromName>$NAME)\\) to your account (?<toAccount>$ACCOUNT)\\.$CBE_FOOTER",
        ),
        Template(
            "Debit transaction of ETB", "Debit notice", ReceiptDirection.DEBIT,
            "${GREETING}Debit transaction of ETB (?<amount>$AMOUNT) has occurred on your account (?<fromAccount>$ACCOUNT)" +
                "\\.$CBE_FEES$CBE_FOOTER",
        ),
        Template(
            "has been credited", "Credit notice", ReceiptDirection.CREDIT,
            "${GREETING}your account (?<toAccount>$ACCOUNT) has been credited(?: by (?<fromName>$NAME))?" +
                " with ETB (?<amount>$AMOUNT)\\.$CBE_CREDIT_FOOTER",
        ),
        Template(
            "ATM withdrawal of ETB", "Cash withdrawal", ReceiptDirection.DEBIT,
            "${GREETING}an ATM withdrawal of ETB (?<amount>$AMOUNT) was made from your account" +
                " (?<fromAccount>$ACCOUNT)\\. If you authorized this transaction, no further action is required\\." +
                " If not, please contact the bank immediately\\.$CBE_FEES$CBE_FOOTER",
        ),
    )

    private val telebirr = listOf(
        Template(
            "You have transferred ETB", "Transfer sent", ReceiptDirection.DEBIT,
            "${GREETING}You have transferred ETB (?<amount>$AMOUNT) to (?<toName>$NAME) \\((?<toPhone>$PHONE)\\)" +
                " on $DATE\\.$TELE_REFERENCE$TELE_FEES$TELE_BALANCE$TELE_FOOTER",
        ),
        Template(
            "by transaction number", "Transfer received", ReceiptDirection.CREDIT,
            "${GREETING}You have received ETB (?<amount>$AMOUNT) by transaction number (?<reference>$REFERENCE)" +
                " on $DATE from (?<fromName>$NAME) to your telebirr account (?<toAccount>$PHONE)" +
                "(?: - (?<toName>$NAME)| [A-Z]{1,24})?\\." +
                "$TELE_SIMPLE_BALANCE$TELE_BRANDING",
        ),
        Template(
            "You have received ETB", "Transfer received", ReceiptDirection.CREDIT,
            "${GREETING}You have received ETB (?<amount>$AMOUNT) from (?<fromName>$NAME) ?\\((?<fromPhone>$PHONE)\\)" +
                " on $DATE\\.$TELE_REFERENCE$TELE_BALANCE$TELE_BRANDING",
        ),
        Template(
            "purchase made for", "Package purchase", ReceiptDirection.DEBIT,
            "${GREETING}You have paid ETB (?<amount>$AMOUNT) for [\\p{L}\\p{M}0-9 .,'/&%+()-]{1,96}" +
                " purchase made for (?<toPhone>$PHONE) on $DATE\\.$TELE_REFERENCE$TELE_SIMPLE_BALANCE$TELE_FOOTER",
        ),
        Template(
            "for service fee from", "Service fee", ReceiptDirection.DEBIT,
            "${GREETING}You have paid ETB (?<amount>$AMOUNT) for service fee from (?<fromPhone>$PHONE)" +
                " (?:[A-Z-]{2,30} ){0,3}account on $DATE\\.$TELE_FEES$TELE_REFERENCE$TELE_SIMPLE_BALANCE$TELE_FOOTER",
        ),
    )

    fun parse(sender: String, body: String): OwnerReceipt? {
        val templates = when (sender.uppercase(Locale.ROOT)) {
            "CBE", "COMMERCIAL BANK OF ETHIOPIA" -> cbe
            "TELEBIRR", "127" -> telebirr
            else -> return null
        }
        if (body.length !in 1..MAX_BODY || body.any { it.isISOControl() && it !in "\n\r\t" }) return null
        val receipt = whitespace.replace(body, " ").trim()
        if (unsettled.containsMatchIn(receipt)) return null
        return templates.asSequence()
            .filter { receipt.contains(it.cue, ignoreCase = true) }
            .mapNotNull { template -> template.pattern.matchEntire(receipt)?.let { match -> read(template, match) } }
            .distinct()
            .toList()
            .singleOrNull()
    }

    private fun read(template: Template, match: MatchResult): OwnerReceipt? {
        val groups = match.groups as MatchNamedGroupCollection
        val fields = template.fields.associateWith { groups[it] }
        val recoveryFee = fields["additionalFee"]?.takeIf { it.value.equals("Disaster Recovery", ignoreCase = true) }
        if (sensitive.findAll(match.value).any { cue -> recoveryFee?.range?.contains(cue.range.first) != true }) return null
        val amount = fields["amount"]?.value?.minorUnits()?.takeIf { it > 0 } ?: return null
        val ownerName = fields["ownerName"]?.value?.trim()?.takeUnless { it.equals("customer", ignoreCase = true) }
        val fees = listOf("baseFee", "vatFee", "otherFee").mapNotNull { fields[it]?.value?.minorUnits() }
        val debit = template.direction == ReceiptDirection.DEBIT
        return OwnerReceipt(
            transaction = ReceiptTransaction(CURRENCY, amount, template.direction),
            kind = template.kind,
            fromName = fields["fromName"]?.value?.trim() ?: ownerName.takeIf { debit },
            fromPhone = fields["fromPhone"]?.value,
            fromAccount = fields["fromAccount"]?.value,
            toName = fields["toName"]?.value?.trim() ?: ownerName.takeUnless { debit },
            toPhone = fields["toPhone"]?.value,
            toAccount = fields["toAccount"]?.value,
            feeMinorUnits = fees.takeIf { it.isNotEmpty() }?.sum(),
            balanceMinorUnits = fields["balance"]?.value?.minorUnits(),
            reference = fields["reference"]?.value,
        )
    }

    private fun String.minorUnits(): Long {
        val magnitude = removePrefix("-")
        val whole = magnitude.substringBefore('.').replace(",", "").toLong()
        val fraction = magnitude.substringAfter('.', "00").toLong()
        val units = whole * 100 + fraction
        return if (startsWith('-')) -units else units
    }
}

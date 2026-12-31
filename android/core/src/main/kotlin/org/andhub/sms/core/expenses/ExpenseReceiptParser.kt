package org.andhub.sms.core.expenses

import java.util.Locale

enum class ReceiptDirection { DEBIT, CREDIT }

data class ReceiptRule(
    val sender: String,
    val prefix: String,
    val suffix: String,
    val currency: String,
    val direction: ReceiptDirection,
) {
    override fun toString(): String = "ReceiptRule"
}

data class ReceiptTransaction(val currency: String, val minorUnits: Long, val direction: ReceiptDirection)

/** Interprets receipt text already authorized for processing. Sender matching grants no inbox access. */
object ExpenseReceiptParser {
    private const val CURRENCY = "ETB"
    private const val MAX_BODY = 256
    private const val MAX_SENDER = 64
    private const val MAX_LITERAL = 80

    private val amount = Regex("(?:[0-9]{1,9}|[0-9]{1,3}(?:,[0-9]{3}){1,2})(?:\\.[0-9]{2})?")
    private val cbeProjection = Regex("CBE account (credited|debited): ETB (" + amount.pattern + ")\\.")
    private val telebirrProjection = Regex("Telebirr transfer sent: ETB (" + amount.pattern + ")\\.")
    private val reference = Regex(" (?:Reference|Transaction ID): [A-Z][A-Z0-9-]{3,23}\\.?$", RegexOption.IGNORE_CASE)
    private val currency = Regex("\\b(?:ETB|birr)\\b", RegexOption.IGNORE_CASE)
    private val debitCue = Regex(
        "\\b(?:debit(?:ed)?|paid|sent|withdraw(?:al|n)?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val creditCue = Regex(
        "\\b(?:credit(?:ed)?|received|deposit(?:ed)?|refund(?:ed)?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val sensitive = Regex(
        "\\b(?:password|passphrase|PIN|OTP|verification|one[- ]time|security code|recovery|reset|activation|secret|sign[ -]in|login)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val unsettled = Regex(
        "\\b(?:due|pending|scheduled|request(?:ed|s)?|failed|unsuccessful|declined|cancelled|canceled|reversed|will be)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val otherAmounts = Regex(
        "\\b(?:balance|fees?|commission|charges?|tax(?:es)?|levy)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val builtIns = listOf(
        ReceiptRule("CBE", "Payment received: ETB ", ".", CURRENCY, ReceiptDirection.CREDIT),
        ReceiptRule("CBE", "You received ETB ", ".", CURRENCY, ReceiptDirection.CREDIT),
        ReceiptRule("CBE", "You paid ETB ", ".", CURRENCY, ReceiptDirection.DEBIT),
        ReceiptRule("CBE", "Account credited: ETB ", ".", CURRENCY, ReceiptDirection.CREDIT),
        ReceiptRule("CBE", "Account debited: ETB ", ".", CURRENCY, ReceiptDirection.DEBIT),
        ReceiptRule("TELEBIRR", "Payment received: ETB ", ".", CURRENCY, ReceiptDirection.CREDIT),
        ReceiptRule("TELEBIRR", "You received ETB ", ".", CURRENCY, ReceiptDirection.CREDIT),
        ReceiptRule("TELEBIRR", "You paid ETB ", ".", CURRENCY, ReceiptDirection.DEBIT),
        ReceiptRule("TELEBIRR", "Payment sent: ETB ", ".", CURRENCY, ReceiptDirection.DEBIT),
        ReceiptRule("TELEBIRR", "You sent ETB ", ".", CURRENCY, ReceiptDirection.DEBIT),
    )

    fun parse(sender: String, body: String, rules: List<ReceiptRule> = emptyList()): ReceiptTransaction? {
        if (!isReviewable(body)) return null
        val matches = buildSet<ReceiptTransaction> {
            builtIn(sender, body)?.let(::add)
            for (rule in rules) {
                if (rule.sender == sender) preview(rule, sender, body)?.let(::add)
            }
        }
        return matches.singleOrNull()
    }

    fun validateRule(rule: ReceiptRule): Boolean {
        val anchors = rule.prefix + " " + rule.suffix
        return rule.currency == CURRENCY && rule.sender.length in 1..MAX_SENDER &&
            rule.sender.isNotBlank() && printable(rule.sender) &&
            validLiteral(rule.prefix) && validLiteral(rule.suffix) &&
            currency.containsMatchIn(anchors) && directionOf(anchors) == rule.direction &&
            !sensitive.containsMatchIn(anchors) && !unsettled.containsMatchIn(anchors) &&
            !otherAmounts.containsMatchIn(anchors)
    }

    fun preview(rule: ReceiptRule, sender: String, body: String): ReceiptTransaction? {
        if (sender != rule.sender || !validateRule(rule) || !isReviewable(body)) return null
        return match(rule, withoutReference(body), ignoreCase = false)
    }

    private fun match(rule: ReceiptRule, receipt: String, ignoreCase: Boolean): ReceiptTransaction? {
        val amountStart = rule.prefix.length
        val amountEnd = receipt.length - rule.suffix.length
        if (amountStart >= amountEnd || !receipt.startsWith(rule.prefix, ignoreCase) ||
            !receipt.endsWith(rule.suffix, ignoreCase)
        ) {
            return null
        }
        val minorUnits = readAmount(receipt.substring(amountStart, amountEnd)) ?: return null
        return ReceiptTransaction(rule.currency, minorUnits, rule.direction)
    }

    fun isReviewable(body: String): Boolean {
        if (body.length !in 1..MAX_BODY || !printable(body) ||
            sensitive.containsMatchIn(body) || unsettled.containsMatchIn(body)
        ) return false
        val receipt = withoutReference(body)
        return receipt.any { it in '0'..'9' } &&
            (debitCue.containsMatchIn(receipt) || creditCue.containsMatchIn(receipt) ||
                (currency.containsMatchIn(receipt) && !otherAmounts.containsMatchIn(receipt)))
    }

    private fun builtIn(sender: String, body: String): ReceiptTransaction? {
        if (sender.length !in 1..MAX_SENDER || !printable(sender)) return null
        if (sender == "CBE") {
            val match = cbeProjection.matchEntire(body)
            if (match != null) {
                val direction = if (match.groupValues[1] == "credited") ReceiptDirection.CREDIT else ReceiptDirection.DEBIT
                return readAmount(match.groupValues[2])?.let { ReceiptTransaction(CURRENCY, it, direction) }
            }
        }
        if (sender == "127" || sender.equals("Telebirr", ignoreCase = true)) {
            val match = telebirrProjection.matchEntire(body)
            if (match != null) {
                return readAmount(match.groupValues[1])?.let { ReceiptTransaction(CURRENCY, it, ReceiptDirection.DEBIT) }
            }
        }
        val receipt = withoutReference(body)
        if (body == receipt) return null
        val provider = sender.uppercase(Locale.ROOT).let { if (it == "COMMERCIAL BANK OF ETHIOPIA") "CBE" else it }
        return builtIns.filter { it.sender == provider }
            .mapNotNull { match(it, receipt, ignoreCase = true) }
            .distinct().singleOrNull()
    }

    private fun directionOf(text: String): ReceiptDirection? {
        val debit = debitCue.containsMatchIn(text)
        val credit = creditCue.containsMatchIn(text)
        return when {
            debit && !credit -> ReceiptDirection.DEBIT
            credit && !debit -> ReceiptDirection.CREDIT
            else -> null
        }
    }

    private fun withoutReference(body: String): String =
        reference.find(body)?.let { body.substring(0, it.range.first) } ?: body

    private fun readAmount(text: String): Long? {
        if (!amount.matches(text)) return null
        val whole = text.substringBefore('.').replace(",", "").toLong()
        val fraction = text.substringAfter('.', "00").toLong()
        return (whole * 100 + fraction).takeIf { it > 0 }
    }

    private fun validLiteral(value: String): Boolean =
        value.length <= MAX_LITERAL && printable(value) && value.none { it in '0'..'9' }

    private fun printable(value: String): Boolean = value.all { it in ' '..'~' }
}

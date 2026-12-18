package org.andhub.sms.core.sms

/** A small positive catalog. Templates do not establish that a sender or payment is genuine. */
object InboxBetaDisclosure : SmsDisclosure {
    private const val MAX_TEMPLATE_LENGTH = 256

    private val protected = Regex(
        "\\b(?:password|passphrase|PIN|recovery|reset|activation|secret|sign[ -]in|login)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val verification = Regex(
        "Your (?:verification code|one-time code|OTP) is [0-9]{4,8}\\.(?: Do not share (?:this|the) code\\.)?",
        RegexOption.IGNORE_CASE,
    )
    private val payment = Regex(
        "(?:Payment received: ETB |You (?:received|paid) ETB )[0-9]{1,9}(?:\\.[0-9]{2})?\\.[ ]" +
            "(?:Reference|Transaction ID): [A-Z][A-Z0-9-]{3,23}\\.?",
        RegexOption.IGNORE_CASE,
    )
    private val ordinary = setOf(
        "Your order is ready for pickup.",
        "Your order has been delivered.",
        "Your appointment is confirmed.",
        "Your appointment has been cancelled.",
    )

    override fun classify(row: SmsRow): SmsContentClass {
        val body = row.body?.takeIf { it.length in 1..MAX_TEMPLATE_LENGTH && it.all { ch -> ch in ' '..'~' } }
            ?: return SmsContentClass.UNCLASSIFIED
        return when {
            protected.containsMatchIn(body) -> SmsContentClass.PROTECTED
            verification.matches(body) -> SmsContentClass.VERIFICATION_CODE
            payment.matches(body) -> SmsContentClass.TRANSACTION
            body in ordinary -> SmsContentClass.ORDINARY
            else -> SmsContentClass.UNCLASSIFIED
        }
    }
}

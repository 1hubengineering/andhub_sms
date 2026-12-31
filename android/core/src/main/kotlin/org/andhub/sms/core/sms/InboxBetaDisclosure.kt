package org.andhub.sms.core.sms

/** A small positive catalog. Templates do not establish that a sender or payment is genuine. */
object InboxBetaDisclosure : SmsDisclosure {
    private const val MAX_TEMPLATE_LENGTH = 256
    private const val MAX_TELEBIRR_LENGTH = 768
    private const val MAX_CBE_LENGTH = 1024
    private const val ETB_AMOUNT = "(?:[0-9]{1,9}|[0-9]{1,3}(?:,[0-9]{3}){1,2})(?:\\.[0-9]{2})?"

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

    private val extraProtected = Regex("\\b(?:OTP|verification|one[- ]time|security code)\\b", RegexOption.IGNORE_CASE)
    private val telebirrTransfer = Regex(
        "Dear [A-Z][A-Z .'-]{0,69},? *\n" +
            "You have transferred ETB ($ETB_AMOUNT) to [A-Z][A-Z .'-]{0,79} \\([0-9*+ -]{5,24}\\) " +
            "on [0-9]{1,4}[/-][0-9]{1,2}[/-][0-9]{1,4} [0-9]{1,2}:[0-9]{2}:[0-9]{2}\\. " +
            "Your transaction number is [A-Z0-9-]{4,30}\\. " +
            "The service fee is +ETB $ETB_AMOUNT and +[0-9]{1,2}% VAT on the service fee is ETB $ETB_AMOUNT\\. " +
            "Your current [A-Z-]{2,30} account +balance is ETB $ETB_AMOUNT\\. " +
            "To download your payment [A-Z-]{3,24} please click this link: +https://" +
            "(?:[A-Z0-9-]{1,63}\\.){1,4}ethiotelecom\\.et/[!-~]{1,256} *\n *\n" +
            "Thank you for using telebirr[.!]? *\nEthio telecom[.!]? *\n?",
        RegexOption.IGNORE_CASE,
    )

    private const val CBE_PARTY = "[A-Z][A-Z0-9 .,'/&-]{0,79}"
    private const val CBE_ACCOUNT = "[0-9]{1,7}\\*{8}[0-9]{1,7}"
    private const val CBE_FEES =
        " +Service charge of ETB $ETB_AMOUNT and VAT\\([0-9]{1,2}%\\) of ETB $ETB_AMOUNT" +
            " and (?<additionalFee>[A-Z]{2,20}(?: [A-Z]{2,20}){0,3})\\([0-9]{1,2}%\\)" +
            " of $ETB_AMOUNT with total of ETB $ETB_AMOUNT\\."
    private const val CBE_FOOTER =
        " +Your current balance is ETB $ETB_AMOUNT\\. +Thanks for banking with CBE\\. +" +
            "https://(?:[A-Z0-9-]{1,63}\\.){1,3}cbe\\.com\\.et/[!-~]{1,256}" +
            " +For [A-Z]{2,20}: +https://(?:[A-Z0-9-]{1,63}\\.){1,4}[A-Z]{2,16}/[!-~]{1,256} *"
    private val cbeDebitTemplates = listOf(
        Regex(
            "Dear $CBE_PARTY +You have successfully transferred ETB ($ETB_AMOUNT) from account $CBE_ACCOUNT" +
                " to account $CBE_ACCOUNT \\($CBE_PARTY\\)\\.$CBE_FEES$CBE_FOOTER",
            RegexOption.IGNORE_CASE,
        ),
        Regex(
            "Dear $CBE_PARTY +Debit transaction of ETB ($ETB_AMOUNT) has occurred on your account $CBE_ACCOUNT\\." +
                "$CBE_FEES$CBE_FOOTER",
            RegexOption.IGNORE_CASE,
        ),
    )
    private val cbeCreditTemplate = Regex(
        "Dear $CBE_PARTY +You have received ETB ($ETB_AMOUNT) from account $CBE_ACCOUNT \\($CBE_PARTY\\)" +
            " to your account $CBE_ACCOUNT\\.$CBE_FOOTER",
        RegexOption.IGNORE_CASE,
    )
    private val withheld = SmsDisclosureResult(SmsContentClass.UNCLASSIFIED, null)

    override fun classify(row: SmsRow): SmsContentClass = disclose(row).classification

    override fun disclose(row: SmsRow): SmsDisclosureResult {
        val body = row.body ?: return withheld
        if (body.length in 1..MAX_TEMPLATE_LENGTH && body.all { it in ' '..'~' }) {
            when {
                protected.containsMatchIn(body) -> return SmsDisclosureResult(SmsContentClass.PROTECTED, null)
                verification.matches(body) -> return SmsDisclosureResult(SmsContentClass.VERIFICATION_CODE, body)
                payment.matches(body) -> return SmsDisclosureResult(SmsContentClass.TRANSACTION, body)
                body in ordinary -> return SmsDisclosureResult(SmsContentClass.ORDINARY, body)
            }
        }
        return if (row.rawPeer == "CBE") discloseCbe(row, body) else discloseTelebirr(row, body)
    }

    private fun discloseCbe(row: SmsRow, body: String): SmsDisclosureResult {
        if (row.direction != SmsDirection.INBOX || body.length !in 1..MAX_CBE_LENGTH || body.any { it !in ' '..'~' }) {
            return withheld
        }
        val credit = cbeCreditTemplate.matchEntire(body)
        val receipt = credit ?: cbeDebitTemplates.firstNotNullOfOrNull { it.matchEntire(body) }
        // This fixed surcharge label is financial wording and is never shared with clients.
        val disasterRecovery = if (credit == null) {
            receipt?.groups?.get("additionalFee")?.takeIf { it.value.equals("Disaster Recovery", ignoreCase = true) }
        } else null
        if (extraProtected.containsMatchIn(body) || protected.findAll(body).any { cue ->
                !cue.value.equals("recovery", ignoreCase = true) ||
                    disasterRecovery?.range?.contains(cue.range.first) != true
            }
        ) {
            return SmsDisclosureResult(SmsContentClass.PROTECTED, null)
        }
        val amount = receipt?.groupValues?.get(1)?.takeIf { value -> value.any { it in '1'..'9' } }
            ?: return withheld
        val direction = if (credit != null) "credited" else "debited"
        return SmsDisclosureResult(SmsContentClass.TRANSACTION, "CBE account $direction: ETB $amount.")
    }

    private fun discloseTelebirr(row: SmsRow, body: String): SmsDisclosureResult {
        val sender = row.rawPeer?.trim(' ')
        if (row.direction != SmsDirection.INBOX || (sender != "127" && !sender.equals("Telebirr", ignoreCase = true)) ||
            body.length !in 1..MAX_TELEBIRR_LENGTH || body.any { it !in ' '..'~' && it != '\r' && it != '\n' }
        ) return withheld
        if (protected.containsMatchIn(body) || extraProtected.containsMatchIn(body)) {
            return SmsDisclosureResult(SmsContentClass.PROTECTED, null)
        }
        val amount = telebirrTransfer.matchEntire(body.replace("\r\n", "\n"))?.groupValues?.get(1)
            ?.takeIf { value -> value.any { it in '1'..'9' } } ?: return withheld
        return SmsDisclosureResult(SmsContentClass.TRANSACTION, "Telebirr transfer sent: ETB $amount.")
    }
}

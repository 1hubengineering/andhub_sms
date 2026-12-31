package org.andhub.sms.core.sms

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import java.text.Normalizer
import java.util.Locale

/** Text eligibility and matching for owner-initiated SMS export. */
class OwnerExportText private constructor(
    private val matchesKeywords: (body: String, folded: String) -> Boolean,
    private val excluded: List<String>,
) {
    fun matches(body: String): Boolean {
        if (body.length > MAX_BODY_LENGTH) return false
        val search = fold(body)
        if (containsCredentialCue(search)) return false
        return excluded.none(search::contains) && matchesKeywords(body, search)
    }

    companion object {
        const val MAX_BODY_LENGTH = 65_536
        private const val MAX_KEYWORD_LENGTH = 256
        private const val MAX_REGEX_LENGTH = 128
        private const val MAX_TERMS = 16
        private val whitespace = Regex("\\s+")
        private val credentialWords = Regex(
            "\\b(?:o[. -]?t[. -]?p|password|passphrase|passcode|pin|" +
                "verification|one[ -]time|security code|authentication code|secret code|" +
                "account recovery|recovery code|recover your account|reset code|" +
                "activation code|login code|sign[ -]?in code|log[ -]?in|sign[ -]?in)\\b",
        )
        // Check the entire URL token in linear time, even when the credential cue follows a long path.
        private val authenticationLink = Pattern.compile(
            "(?:https?://|www\\.)[^\\s\\x0b]*[/.?&=_-](?:auth|verify|login|signin|sign-in|" +
                "reset|recover|recovery|activate|otp|magic-link|access_token|id_token)(?:[/.?&=_-]|\\s|\\x0b|$)",
        )
        private val shortCodeBody = Regex("[0-9]{4,8}")
        private val localizedCues = listOf("የማረጋገጫ ኮድ", "የይለፍ ቃል", "አንድ ጊዜ ኮድ")

        internal fun containsCredentialCue(folded: String): Boolean =
            credentialWords.containsMatchIn(folded) || authenticationLink.matcher(folded).find() ||
                shortCodeBody.matches(folded.trim()) || localizedCues.any(folded::contains)

        fun create(keyword: String, mode: String, excludedKeywords: String): OwnerExportText {
            require(keyword.length <= MAX_KEYWORD_LENGTH && excludedKeywords.length <= MAX_KEYWORD_LENGTH)
            val excluded = terms(excludedKeywords)
            val predicate = when (mode) {
                "phrase" -> phrase(fold(keyword.trim()))
                "any" -> any(terms(keyword))
                "all" -> all(terms(keyword))
                "regex" -> regex(keyword)
                else -> throw IllegalArgumentException("Unknown keyword mode")
            }
            return OwnerExportText(predicate, excluded)
        }

        private fun phrase(phrase: String): (String, String) -> Boolean =
            { _, folded -> folded.contains(phrase) }

        private fun any(terms: List<String>): (String, String) -> Boolean =
            { _, folded -> terms.isEmpty() || terms.any(folded::contains) }

        private fun all(terms: List<String>): (String, String) -> Boolean =
            { _, folded -> terms.all(folded::contains) }

        private fun regex(keyword: String): (String, String) -> Boolean {
            if (keyword.isBlank() || keyword.length > MAX_REGEX_LENGTH) throw InvalidOwnerExportRegex()
            val pattern = try {
                Pattern.compile(keyword, Pattern.CASE_INSENSITIVE)
            } catch (_: PatternSyntaxException) {
                throw InvalidOwnerExportRegex()
            }
            return { body, _ -> pattern.matcher(body).find() }
        }

        private fun terms(input: String): List<String> =
            fold(input.trim()).split(whitespace).filter(String::isNotEmpty).also {
                require(it.size <= MAX_TERMS)
            }

        private fun fold(input: String): String =
            Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    }
}

class InvalidOwnerExportRegex : IllegalArgumentException()

package org.andhub.sms.core.sms

import java.util.UUID

/** A synthetic snapshot input for the future platform radio adapter. */
data class SmsRoute(val reference: UUID, val generation: Long)

fun resolveSmsRoute(approved: SmsRoute, currentlyActive: List<SmsRoute>): SmsRoute? =
    currentlyActive.singleOrNull { it.reference == approved.reference }?.takeIf { it == approved }

enum class SmsRadioEvent { SENT, DELIVERED, DEFINITELY_NOT_SENT, UNCERTAIN }
enum class SmsRadioStatus { WAITING, SENT, DELIVERED, FAILED, OUTCOME_UNKNOWN }

/** In-memory callback semantics only. The future action ledger owns persistence and dispatch. */
class SmsRadioAttempt(private val attempt: UUID, partCount: Int) {
    init {
        require(partCount in 1..10)
    }

    private val parts = Array<SmsRadioEvent?>(partCount) { null }
    private var uncertain = false

    val status: SmsRadioStatus
        @Synchronized get() = statusForParts()

    @Synchronized
    fun record(attempt: UUID, part: Int, event: SmsRadioEvent): SmsRadioStatus {
        if (attempt != this.attempt || part !in parts.indices) return statusForParts()
        if (uncertain) return SmsRadioStatus.OUTCOME_UNKNOWN
        val previous = parts[part]
        when {
            event == SmsRadioEvent.UNCERTAIN -> uncertain = true
            previous == null || previous == event -> parts[part] = event
            previous == SmsRadioEvent.SENT && event == SmsRadioEvent.DELIVERED -> parts[part] = event
            previous == SmsRadioEvent.DELIVERED && event == SmsRadioEvent.SENT -> Unit
            else -> uncertain = true
        }
        val status = statusForParts()
        if (status == SmsRadioStatus.OUTCOME_UNKNOWN) uncertain = true
        return status
    }

    @Synchronized
    fun expire(): SmsRadioStatus {
        if (statusForParts() == SmsRadioStatus.WAITING) uncertain = true
        return statusForParts()
    }

    private fun statusForParts(): SmsRadioStatus = when {
        uncertain -> SmsRadioStatus.OUTCOME_UNKNOWN
        parts.all { it == SmsRadioEvent.DELIVERED } -> SmsRadioStatus.DELIVERED
        parts.all { it == SmsRadioEvent.SENT || it == SmsRadioEvent.DELIVERED } -> SmsRadioStatus.SENT
        parts.all { it == SmsRadioEvent.DEFINITELY_NOT_SENT } -> SmsRadioStatus.FAILED
        parts.any { it == null } -> SmsRadioStatus.WAITING
        else -> SmsRadioStatus.OUTCOME_UNKNOWN
    }
}

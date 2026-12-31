package org.andhub.samples.expenses

import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.andhub.sms.core.expenses.ExpenseReceiptParser
import org.andhub.sms.core.expenses.ReceiptRule
import org.andhub.sms.sdk.AndHubConnection
import org.andhub.sms.sdk.ConnectorError
import org.andhub.sms.sdk.ConnectorResult
import org.andhub.sms.sdk.Direction
import org.andhub.sms.sdk.QueryAccess
import org.andhub.sms.sdk.ScopedMessage
import org.andhub.sms.sdk.ScopedQuery

internal data class ExpenseDateRange(val fromInclusive: Long, val untilExclusive: Long)

internal class ExpensesReadFailure(val displayMessage: String) : Exception()

internal class ExpensesAuditReader(private val connection: AndHubConnection) {
    suspend fun access(): QueryAccess {
        val access = connection.queryAccess().valueOrReport()
        val scope = access.scope
            ?: throw ExpensesReadFailure("Approve an SMS read grant for Expenses in AndHub.")
        if (access.fromInclusive < 0 || access.fromInclusive >= access.untilExclusive ||
            !scope.fields.containsAll(REQUIRED_FIELDS) || "INBOX" !in scope.directions || "LIST" !in scope.operations
        ) {
            throw ExpensesReadFailure("Allow Expenses to read incoming SMS with sender, date, and message text in AndHub.")
        }
        return access
    }

    fun rangeFor(access: QueryAccess, selection: ExpenseDateRange?): ExpenseDateRange {
        if (selection != null) {
            val start = maxOf(access.fromInclusive, selection.fromInclusive)
            val end = minOf(access.untilExclusive, selection.untilExclusive)
            if (start >= end) {
                throw ExpensesReadFailure("The selected dates are outside the AndHub grant. Read approved messages to reset the dates.")
            }
            return ExpenseDateRange(start, end)
        }
        return ExpenseDateRange(access.fromInclusive, access.untilExclusive)
    }

    suspend fun audit(
        access: QueryAccess,
        range: ExpenseDateRange,
        rules: List<ReceiptRule>,
    ): ExpensesSnapshot {
        val transactions = mutableListOf<ExpenseRow>()
        val review = mutableListOf<ReviewReceipt>()
        val seenIds = mutableSetOf<String>()
        collect(range) { row ->
            val sender = row.sender ?: return@collect
            val body = row.body ?: return@collect
            val time = row.observedAt() ?: return@collect
            if (!allowedSender(access, sender) || !seenIds.add(row.id)) return@collect
            val amount = ExpenseReceiptParser.parse(sender, body, rules)
            if (amount != null) {
                transactions.add(ExpenseRow(row.id, sender, time, amount))
            } else if (ExpenseReceiptParser.isReviewable(body)) {
                review.add(ReviewReceipt(row.id, sender, time))
            }
        }
        verifyAccess(access)
        val scope = requireNotNull(access.scope)
        val senders = if (scope.allSenders) {
            (transactions.map { it.sender } + review.map { it.sender }).distinct().sorted()
        } else scope.senders.sorted()
        return ExpensesSnapshot(
            range.fromInclusive, range.untilExclusive, senders, transactions, review,
            access.fromInclusive, access.untilExclusive, approvedCount = seenIds.size,
        )
    }

    suspend fun receipt(access: QueryAccess, range: ExpenseDateRange, id: String): ScopedMessage {
        verifyAccess(access)
        val scope = requireNotNull(access.scope)
        if ("DETAIL" in scope.operations) {
            when (val result = connection.queryMessage(id, fields = PROJECTION_FIELDS)) {
                is ConnectorResult.Success -> return checkedReceipt(access, range, result.value)
                // The host can expire a detail lookup from an earlier list call.
                is ConnectorResult.Failure -> if (result.error != ConnectorError.NOT_FOUND) {
                    result.valueOrReport()
                }
            }
        }
        val row = scan(range, id, visit = {}) ?: throw ExpensesReadFailure("This receipt is no longer available.")
        return checkedReceipt(access, range, row)
    }

    suspend fun verifyAccess(expected: QueryAccess) {
        if (access() != expected) throw ExpensesReadFailure("AndHub access changed. Read the approved messages again.")
    }

    private suspend fun checkedReceipt(
        access: QueryAccess,
        range: ExpenseDateRange,
        row: ScopedMessage,
    ): ScopedMessage {
        val sender = row.sender
        val body = row.body
        val time = row.observedAt()?.toEpochMilli()
        if (sender == null || body == null || time == null ||
            time !in range.fromInclusive until range.untilExclusive ||
            !allowedSender(access, sender) || !ExpenseReceiptParser.isReviewable(body)
        ) {
            throw ExpensesReadFailure("This receipt is no longer available.")
        }
        verifyAccess(access)
        return row
    }

    private fun allowedSender(access: QueryAccess, sender: String): Boolean {
        val scope = requireNotNull(access.scope)
        return scope.allSenders || sender in scope.senders
    }

    private suspend fun collect(range: ExpenseDateRange, visit: (ScopedMessage) -> Unit) {
        scan(range, targetId = null, visit = visit)
    }

    private suspend fun scan(
        range: ExpenseDateRange,
        targetId: String?,
        visit: (ScopedMessage) -> Unit,
    ): ScopedMessage? {
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        for (page in 1..MAX_PAGES) {
            currentCoroutineContext().ensureActive()
            val result = connection.queryMessages(
                ScopedQuery(
                    fromInclusive = range.fromInclusive,
                    untilExclusive = range.untilExclusive,
                    fields = PROJECTION_FIELDS,
                    direction = Direction.INBOX,
                    cursor = cursor,
                ),
            ).valueOrReport()
            for (row in result.items) {
                if (targetId == row.id) return row
                visit(row)
            }
            val next = result.nextCursor ?: return null
            if (!seenCursors.add(next)) throw ExpensesReadFailure("AndHub could not finish the read. Try again.")
            cursor = next
        }
        throw ExpensesReadFailure("Choose a shorter receipt date range in AndHub to finish the audit.")
    }

    private fun ScopedMessage.observedAt(): Instant? {
        val value = timestamp ?: return null
        return try {
            Instant.parse(value)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private companion object {
        val REQUIRED_FIELDS = setOf("PEER", "OBSERVED_AT", "BODY")
        val PROJECTION_FIELDS = listOf("sender", "timestamp", "body")
        const val MAX_PAGES = 256
    }
}

internal fun <T> ConnectorResult<T>.valueOrReport(): T = when (this) {
    is ConnectorResult.Success -> value
    is ConnectorResult.Failure -> throw ExpensesReadFailure(when (error) {
        ConnectorError.ACCESS_DENIED -> "Expenses does not have AndHub access. Connect to AndHub to review the grant."
        ConnectorError.UNTRUSTED_INSTALL -> "The installed AndHub app does not match the approved beta signer."
        ConnectorError.UNSUPPORTED_VERSION -> "This AndHub version cannot share receipts with Expenses."
        ConnectorError.INVALID_CURSOR -> "AndHub access or the receipt query changed. Read the approved messages again."
        else -> "Expenses could not read from AndHub. Check that AndHub is available and try again."
    })
}

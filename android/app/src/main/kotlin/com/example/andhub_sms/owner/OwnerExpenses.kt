package com.example.andhub_sms.owner

import android.content.Context
import android.database.Cursor
import android.provider.Telephony.Sms
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import org.andhub.sms.core.expenses.ExpenseReceiptParser
import org.andhub.sms.core.expenses.OwnerReceipt
import org.andhub.sms.core.expenses.OwnerReceiptParser
import org.andhub.sms.core.expenses.ReceiptDirection
import org.andhub.sms.core.expenses.ReceiptRule
import org.andhub.sms.core.expenses.ReceiptTransaction
import org.andhub.sms.core.sms.InboxBetaDisclosure
import org.andhub.sms.core.sms.MAX_SMS_TIMESTAMP
import org.andhub.sms.core.sms.SmsContentClass
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsPosition
import org.andhub.sms.core.sms.SmsRow
import org.json.JSONArray
import org.json.JSONObject

/** The foreground owner UI can audit provider receipts without a client identity or a grant. */
internal object OwnerExpenses {
    private const val MAX_PERIOD = 366L * 24 * 60 * 60 * 1_000
    private const val MAX_SCAN = 10_000
    private const val MAX_RESULTS = 1_000
    private const val MAX_BODY = 1_024
    private const val CURRENCY = "ETB"
    private val columns = arrayOf(Sms._ID, Sms.DATE, Sms.ADDRESS, Sms.BODY)
    private val dateOrder = "${Sms.DATE} DESC, ${Sms._ID} DESC"

    private class Receipt(
        val rowId: Long,
        val receivedAt: Long,
        val sender: String,
        val original: String,
        val reviewBody: String?,
        val parsed: OwnerReceipt?,
    ) {
        fun transaction(rules: List<ReceiptRule>): ReceiptTransaction? {
            val structured = parsed?.transaction
            val body = reviewBody ?: return structured
            val legacy = ExpenseReceiptParser.parse(sender, body, rules)
            if (structured == null) return legacy
            if (legacy != null && legacy != structured) return null
            val conflictingRule = rules.asSequence()
                .filter { it.sender == sender }
                .mapNotNull { ExpenseReceiptParser.preview(it, sender, body) }
                .any { it != structured }
            return structured.takeUnless { conflictingRule }
        }
    }

    fun audit(
        context: Context,
        from: Long,
        until: Long,
        authorized: () -> Boolean,
    ): OwnerExpenseAudit? = withAccess(authorized) {
        if (from < 0 || until > MAX_SMS_TIMESTAMP + 1 || until <= from || until - from > MAX_PERIOD) {
            return@withAccess null
        }
        val rules = OwnerExpenseRules.read(context)
        val entries = ArrayList<OwnerExpenseEntry>()
        val truncated = context.contentResolver.query(
            Sms.Inbox.CONTENT_URI, columns, "${Sms.DATE} >= ? AND ${Sms.DATE} < ?",
            arrayOf(from.toString(), until.toString()), dateOrder,
        )?.use { cursor ->
            var scanned = 0
            var hasMore = false
            while (cursor.moveToNext()) {
                if (++scanned > MAX_SCAN) {
                    hasMore = true
                    break
                }
                if (scanned % 128 == 0 && !authorized()) return@withAccess null
                val receipt = cursor.reviewableReceipt() ?: continue
                if (entries.size == MAX_RESULTS) {
                    hasMore = true
                    break
                }
                val transaction = receipt.transaction(rules)
                val parsed = receipt.parsed?.takeIf { it.transaction == transaction }
                val direction = when (transaction?.direction) {
                    ReceiptDirection.DEBIT -> OwnerExpenseDirection.DEBIT
                    ReceiptDirection.CREDIT -> OwnerExpenseDirection.CREDIT
                    null -> null
                }
                entries.add(
                    OwnerExpenseEntry(
                        rowId = receipt.rowId,
                        sender = receipt.sender,
                        receivedAt = receipt.receivedAt,
                        minorUnits = transaction?.minorUnits,
                        direction = direction,
                        transactionKind = parsed?.kind,
                        counterparty = when (direction) {
                            OwnerExpenseDirection.DEBIT -> parsed?.toName
                            OwnerExpenseDirection.CREDIT -> parsed?.fromName
                            null -> null
                        },
                    ),
                )
            }
            hasMore
        } ?: return@withAccess null
        OwnerExpenseAudit(entries, truncated)
    }

    fun details(context: Context, rowId: Long, receivedAt: Long, authorized: () -> Boolean): OwnerExpenseDetails? =
        withAccess(authorized) {
            val receipt = findReceipt(context, rowId, receivedAt) ?: return@withAccess null
            val parsed = receipt.parsed?.takeIf { it.transaction == receipt.transaction(OwnerExpenseRules.read(context)) }
            OwnerExpenseDetails(
                originalSms = receipt.original,
                fromName = parsed?.fromName,
                fromPhone = parsed?.fromPhone,
                fromAccount = parsed?.fromAccount,
                toName = parsed?.toName,
                toPhone = parsed?.toPhone,
                toAccount = parsed?.toAccount,
                feeMinorUnits = parsed?.feeMinorUnits,
                balanceMinorUnits = parsed?.balanceMinorUnits,
                reference = parsed?.reference,
            )
        }

    fun review(context: Context, rowId: Long, receivedAt: Long, authorized: () -> Boolean): String? =
        withAccess(authorized) { reviewCandidate(context, rowId, receivedAt)?.reviewBody }

    fun preview(
        context: Context,
        rowId: Long,
        receivedAt: Long,
        rule: OwnerExpenseRule,
        authorized: () -> Boolean,
    ): Long? = withAccess(authorized) {
        val candidate = reviewCandidate(context, rowId, receivedAt) ?: return@withAccess null
        val body = candidate.reviewBody ?: return@withAccess null
        ExpenseReceiptParser.preview(rule.forSender(candidate.sender), candidate.sender, body)?.minorUnits
    }

    fun saveRule(
        context: Context,
        rowId: Long,
        receivedAt: Long,
        rule: OwnerExpenseRule,
        authorized: () -> Boolean,
    ): Boolean = withAccess(authorized) {
        val candidate = reviewCandidate(context, rowId, receivedAt) ?: return@withAccess false
        val body = candidate.reviewBody ?: return@withAccess false
        val definition = rule.forSender(candidate.sender)
        if (ExpenseReceiptParser.preview(definition, candidate.sender, body) == null) return@withAccess false
        OwnerExpenseRules.add(context, definition, authorized)
    } == true

    private fun reviewCandidate(context: Context, rowId: Long, receivedAt: Long): Receipt? {
        val candidate = findReceipt(context, rowId, receivedAt) ?: return null
        return candidate.takeIf { it.reviewBody != null && it.transaction(OwnerExpenseRules.read(context)) == null }
    }

    private fun findReceipt(context: Context, rowId: Long, receivedAt: Long): Receipt? {
        if (rowId <= 0 || receivedAt !in 0..MAX_SMS_TIMESTAMP) return null
        return context.contentResolver.query(
            Sms.Inbox.CONTENT_URI, columns, "${Sms._ID} = ? AND ${Sms.DATE} = ?",
            arrayOf(rowId.toString(), receivedAt.toString()), null,
        )?.use { if (it.moveToFirst()) it.reviewableReceipt() else null }
    }

    private fun Cursor.reviewableReceipt(): Receipt? {
        val rowId = getLong(0)
        val receivedAt = getLong(1)
        if (rowId <= 0 || receivedAt !in 0..MAX_SMS_TIMESTAMP) return null
        val sender = getString(2)?.takeIf { it.length in 1..64 && it.isNotBlank() && it.all { char -> char in ' '..'~' } }
            ?: return null
        val original = getString(3)?.takeIf { it.length in 1..MAX_BODY } ?: return null
        val disclosure = InboxBetaDisclosure.disclose(SmsRow(
            SmsPosition(receivedAt, rowId), SmsDirection.INBOX, sender, null, original, incarnation = 0L,
        ))
        val reviewBody = when (disclosure.classification) {
            SmsContentClass.TRANSACTION -> disclosure.body
            SmsContentClass.UNCLASSIFIED -> original
            else -> null
        }?.takeIf(ExpenseReceiptParser::isReviewable)
        val parsed = OwnerReceiptParser.parse(sender, original)
        if (parsed == null && reviewBody == null) return null
        return Receipt(rowId, receivedAt, sender, original, reviewBody, parsed)
    }

    private fun OwnerExpenseRule.forSender(sender: String) = ReceiptRule(
        sender, prefix, suffix, CURRENCY,
        if (direction == OwnerExpenseDirection.DEBIT) ReceiptDirection.DEBIT else ReceiptDirection.CREDIT,
    )

    private inline fun <T> withAccess(authorized: () -> Boolean, action: () -> T?): T? {
        if (!authorized()) return null
        return try {
            action()?.takeIf { authorized() }
        } catch (_: Exception) {
            // Do not disclose provider data or storage details in an Android channel exception.
            null
        }
    }
}

private object OwnerExpenseRules {
    private const val KEY_ALIAS = "owner-expense-rules-v1"
    private const val MAX_RULES = 32
    private const val MAX_BYTES = 16_384
    private val recordType = KEY_ALIAS.encodeToByteArray()

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, KEY_ALIAS))

    @Synchronized
    fun read(context: Context): List<ReceiptRule> = read(file(context))

    @Synchronized
    fun add(context: Context, rule: ReceiptRule, authorized: () -> Boolean): Boolean {
        if (!authorized() || !ExpenseReceiptParser.validateRule(rule)) return false
        val file = file(context)
        val current = read(file)
        if (rule in current) return authorized()
        if (current.size >= MAX_RULES) return false
        val updated = current + rule
        val values = JSONArray()
        for (item in updated) {
            values.put(JSONObject().put("sender", item.sender).put("prefix", item.prefix)
                .put("suffix", item.suffix).put("currency", item.currency).put("direction", item.direction.name))
        }
        val (cipher, key) = OwnerSmsProtection.cipher(KEY_ALIAS)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(recordType)
        val bytes = cipher.iv + cipher.doFinal(values.toString().encodeToByteArray())
        if (bytes.size > MAX_BYTES || !authorized()) return false
        val output = file.startWrite()
        try {
            output.write(bytes)
            if (!authorized()) {
                file.failWrite(output)
                return false
            }
            file.finishWrite(output)
        } catch (failure: IOException) {
            file.failWrite(output)
            throw failure
        }
        return read(file) == updated
    }

    private fun read(file: AtomicFile): List<ReceiptRule> {
        val encrypted = try {
            file.openRead().use { stream ->
                if (stream.channel.size() !in 29L..MAX_BYTES.toLong()) throw IOException("Invalid expense rules")
                stream.readBytes()
            }
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return emptyList()
        }
        val (cipher, key) = OwnerSmsProtection.cipher(KEY_ALIAS)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
        cipher.updateAAD(recordType)
        val entries = JSONArray(cipher.doFinal(encrypted, 12, encrypted.size - 12).decodeToString())
        check(entries.length() <= MAX_RULES)
        return List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            ReceiptRule(item.getString("sender"), item.getString("prefix"), item.getString("suffix"),
                item.getString("currency"), ReceiptDirection.valueOf(item.getString("direction")))
                .also { check(ExpenseReceiptParser.validateRule(it)) }
        }
    }
}

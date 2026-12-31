package org.andhub.sms.platform

import android.content.ContentResolver
import android.database.SQLException
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.Telephony.Sms

enum class TrialMatch { ABSENT, MATCHED, DUPLICATE, DENIED, UNAVAILABLE }

/** A deliberately narrow inbox adapter for an owner-armed acceptance run. */
class AndroidTrialInbox(private val resolver: ContentResolver) {
    fun verify(
        marker: String, fromInclusive: Long, untilExclusive: Long, signal: CancellationSignal,
    ): TrialMatch {
        if (!isTrialMarker(marker) || fromInclusive <= 0 || untilExclusive <= fromInclusive) {
            return TrialMatch.UNAVAILABLE
        }
        return try {
            resolver.query(
                Sms.Inbox.CONTENT_URI,
                arrayOf(Sms.DATE, Sms.BODY),
                "${Sms.BODY} = ? AND ${Sms.DATE} >= ? AND ${Sms.DATE} < ?",
                arrayOf(marker, fromInclusive.toString(), untilExclusive.toString()),
                null,
                signal,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return TrialMatch.ABSENT
                val date = cursor.getLong(cursor.getColumnIndexOrThrow(Sms.DATE))
                if (date !in fromInclusive until untilExclusive) return TrialMatch.UNAVAILABLE
                if (cursor.getString(cursor.getColumnIndexOrThrow(Sms.BODY)) != marker) {
                    return TrialMatch.UNAVAILABLE
                }
                if (cursor.moveToNext()) TrialMatch.DUPLICATE else TrialMatch.MATCHED
            } ?: TrialMatch.UNAVAILABLE
        } catch (_: SecurityException) {
            TrialMatch.DENIED
        } catch (_: OperationCanceledException) {
            TrialMatch.UNAVAILABLE
        } catch (_: IllegalArgumentException) {
            TrialMatch.UNAVAILABLE
        } catch (_: SQLException) {
            TrialMatch.UNAVAILABLE
        }
    }

    companion object {
        private val pattern = Regex("ANDHUB-READ-[A-F0-9]{16}")

        fun isTrialMarker(value: String): Boolean = pattern.matches(value)
    }
}

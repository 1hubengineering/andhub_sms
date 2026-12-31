package org.andhub.sms.platform

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.SQLException
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.Telephony.Sms
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.telephony.SubscriptionManager
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.andhub.sms.core.access.ScopedInbox
import org.andhub.sms.core.access.QueryGrant
import org.andhub.sms.core.sms.InboxBetaDisclosure
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.core.sms.SmsBatch
import org.andhub.sms.core.sms.SmsContentClass
import org.andhub.sms.core.sms.SmsDisclosure
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsIdentity
import org.andhub.sms.core.sms.SmsPosition
import org.andhub.sms.core.sms.SmsRow
import org.andhub.sms.core.sms.SmsRows
import org.andhub.sms.core.sms.SmsWindow

class AndroidQueryInbox(private val context: Context, val beta: Boolean = false) : SmsRows {
    private val prefs = context.getSharedPreferences("query_inbox_trial", Context.MODE_PRIVATE)
    private val arming = Any()
    private val identity by lazy { SmsIdentity(identityKey()) }
    private val peers = PeerNormalizer(EthiopianPhoneNumbers)

    class Trial(val tag: String, val window: SmsWindow) {
        val bodies = listOf("$tag payment A", "$tag payment B", "$tag verification 824163", "$tag protected 246810")
    }

    fun asScopedInbox(): ScopedInbox {
        val disclosure = if (beta) InboxBetaDisclosure else SmsDisclosure { row ->
            when (row.incarnation) {
                0L, 1L -> SmsContentClass.ORDINARY
                2L -> SmsContentClass.VERIFICATION_CODE
                else -> SmsContentClass.UNCLASSIFIED
            }
        }
        return ScopedInbox(this, identity, disclosure, shortTermTrial = !beta, subscription = ::subscriptionForSlot)
    }

    fun readAvailable(): Boolean = readGranted() && simGranted() && (beta || currentTrial() != null)

    fun readGranted() = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun simGranted() = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun currentTrial(): Trial? {
        if (beta) return null
        val tag = prefs.getString("tag", null)?.takeIf(tagPattern::matches) ?: return null
        val start = prefs.getLong("start", 0)
        val now = System.currentTimeMillis()
        return if (start > 0 && start in (now - DURATION + 1)..now) Trial(tag, SmsWindow(start, start + DURATION)) else null
    }

    fun arm(): Trial? = synchronized(arming) {
        if (beta || !readGranted() || !simGranted()) return@synchronized null
        currentTrial()?.let { return@synchronized it }
        val tag = "ANDHUB-Q2-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase(java.util.Locale.ROOT)
        val start = System.currentTimeMillis()
        if (prefs.edit().putString("tag", tag).putLong("start", start).commit()) currentTrial() else null
    }

    fun subscriptionForSlot(slot: Int): Int? {
        if (!simGranted()) return null
        return try {
            val subscriptions = context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            subscriptions.singleOrNull { it.simSlotIndex == slot - 1 }?.subscriptionId?.takeIf { it >= 0 }
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    override suspend fun scan(window: SmsWindow, after: SmsPosition?, maxRows: Int): SmsBatch =
        scanForPeers(window, after, maxRows, null)

    override suspend fun scanForPeers(window: SmsWindow, after: SmsPosition?, maxRows: Int, peers: Set<PeerKey>?): SmsBatch {
        require(maxRows in 1..256)
        val trial = activeTrial()
        val bounds = window.intersect(sourceWindow(trial)) ?: return SmsBatch(emptyList(), false)
        val seek = if (after == null) "" else " AND (${Sms.DATE} < ? OR (${Sms.DATE} = ? AND ${Sms._ID} < ?))"
        val args = if (after == null) emptyList() else listOf(after.observedAt.toString(), after.observedAt.toString(), after.rowId.toString())
        return query(trial, bounds, seek, args) { cursor ->
            val rows = ArrayList<SmsRow>(maxRows)
            while (rows.size < maxRows && cursor.moveToNext()) rows.add(cursor.row(trial, bounds, peers))
            SmsBatch(rows, cursor.moveToNext())
        }
    }

    override suspend fun find(rowId: Long): SmsRow? = findForPeers(rowId, null)

    override suspend fun findForPeers(rowId: Long, peers: Set<PeerKey>?): SmsRow? {
        val trial = activeTrial()
        val bounds = sourceWindow(trial)
        return query(trial, bounds, " AND ${Sms._ID} = ?", listOf(rowId.toString())) { cursor ->
            if (!cursor.moveToFirst()) return@query null
            val row = cursor.row(trial, bounds, peers)
            if (row.position.rowId != rowId || cursor.moveToNext()) throw IOException("Invalid inbox row")
            row
        }
    }

    private fun activeTrial(): Trial? = if (beta) null else currentTrial() ?: throw IOException("Inbox trial unavailable")

    private fun sourceWindow(trial: Trial?) = trial?.window ?: QueryGrant.recentWindow(System.currentTimeMillis())

    private suspend fun <T> query(trial: Trial?, bounds: SmsWindow, clause: String, args: List<String>, read: (Cursor) -> T): T =
        suspendCancellableCoroutine { continuation ->
            if (!readGranted() || !simGranted()) {
                continuation.resumeWithException(SecurityException("Inbox permissions required"))
                return@suspendCancellableCoroutine
            }
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            val result = try {
                val exactBody = if (trial == null) "" else " AND ${Sms.BODY} IN (?, ?, ?, ?)"
                val selection = "${Sms.DATE} >= ? AND ${Sms.DATE} < ?" + exactBody + clause
                val values = listOf(bounds.fromInclusive.toString(), bounds.untilExclusive.toString()) + trial?.bodies.orEmpty() + args
                queryProvider(selection, values, signal).use(read)
            } catch (error: SecurityException) {
                continuation.resumeWithException(error)
                return@suspendCancellableCoroutine
            } catch (_: OperationCanceledException) {
                continuation.resumeWithException(IOException("Inbox read cancelled"))
                return@suspendCancellableCoroutine
            } catch (_: SQLException) {
                continuation.resumeWithException(IOException("Inbox provider unavailable"))
                return@suspendCancellableCoroutine
            } catch (_: IllegalArgumentException) {
                continuation.resumeWithException(IOException("Inbox schema unavailable"))
                return@suspendCancellableCoroutine
            } catch (error: IOException) {
                continuation.resumeWithException(error)
                return@suspendCancellableCoroutine
            }
            continuation.resume(result)
        }

    private fun queryProvider(selection: String, args: List<String>, signal: CancellationSignal): Cursor {
        val resolver: ContentResolver = context.contentResolver
        return resolver.query(Sms.Inbox.CONTENT_URI, projection, selection, args.toTypedArray(),
            "${Sms.DATE} DESC, ${Sms._ID} DESC", signal) ?: throw IOException("Inbox query unavailable")
    }

    private fun Cursor.row(trial: Trial?, bounds: SmsWindow, allowed: Set<PeerKey>?): SmsRow {
        val id = getLong(0)
        val date = getLong(1)
        val address = getString(2)
        val sub = if (isNull(3)) null else getLong(3).takeIf { it in 0..Int.MAX_VALUE }?.toInt()
        val materializeBody = trial != null || (allowed != null && peers.normalize(address) in allowed)
        val body = if (materializeBody) getString(4) else null
        val variant = trial?.bodies?.indexOf(body) ?: 0
        if (id <= 0 || date !in bounds || variant < 0) throw IOException("Inbox returned an unexpected row")
        return SmsRow(SmsPosition(date, id), SmsDirection.INBOX, address, sub, body, variant.toLong())
    }

    private fun identityKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN).setKeySize(256).build())
            generateKey()
        }
    }

    private companion object {
        const val DURATION = 45 * 60 * 1000L
        const val KEY_ALIAS = "inbox-query-identity-v1"
        val tagPattern = Regex("ANDHUB-Q2-[0-9A-F]{16}")
        val projection = arrayOf(Sms._ID, Sms.DATE, Sms.ADDRESS, Sms.SUBSCRIPTION_ID, Sms.BODY)
    }
}

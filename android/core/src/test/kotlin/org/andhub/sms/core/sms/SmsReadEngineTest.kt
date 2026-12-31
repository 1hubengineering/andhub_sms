package org.andhub.sms.core.sms

import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.andhub.sms.core.sms.SmsReadResult.Error
import org.andhub.sms.core.sms.SmsReadResult.Ok
import org.junit.Assert.*
import org.junit.Test

class SmsReadEngineTest {
    private val window = SmsWindow(0, 100_010)
    private val sender = "LAB-NOTICE"
    private val peer = PeerKey.SenderId(sender)
    private val other = "X-LAB"
    private val sampleWord = ('a'..'e').joinToString("")
    private val normalizer = PeerNormalizer { null }
    private val identity = SmsIdentity(SecretKeySpec(ByteArray(32) { 0x56 }, "HmacSHA256"))

    private fun row(
        id: Long,
        time: Long = id,
        address: String? = sender,
        direction: SmsDirection? = SmsDirection.INBOX,
        subscription: Int? = 1,
        incarnation: Long = 0,
        body: String? = null,
    ) = SmsRow(SmsPosition(time, id), direction, address, subscription, body, incarnation)

    private inner class Lab(
        initial: Collection<SmsRow>,
        disclosure: SmsDisclosure = SmsDisclosure { SmsContentClass.ORDINARY },
    ) : SmsRows {
        var source = SyntheticSmsRows(initial)
        var grant: SmsReadGrant? = SmsReadGrant(
            UUID.randomUUID(), 1, setOf(peer), window, SmsDirection.entries.toSet(), SmsField.entries.toSet(),
        )
        var clock = 0L
        var scans = 0
        var looks = 0
        var afterScan: () -> Unit = {}
        var scanResult: SmsBatch? = null
        val engine = SmsReadEngine(this, { grant }, normalizer, identity, disclosure) { clock }

        override suspend fun scan(window: SmsWindow, after: SmsPosition?, maxRows: Int): SmsBatch {
            assertEquals(256, maxRows)
            scans++
            val result = scanResult ?: source.scan(window, after, maxRows)
            afterScan()
            return result
        }

        override suspend fun find(rowId: Long): SmsRow? {
            looks++
            return source.find(rowId)
        }
    }

    private fun <T> SmsReadResult<T>.unwrap(): T = (this as Ok).value

    @Test
    fun minimizedTelebirrTextAppliesToListDetailAndSearch() = runBlocking {
        val lab = Lab(listOf(telebirrRow(telebirrFixture)), InboxBetaDisclosure)
        lab.grant = lab.grant!!.copy(peers = setOf(PeerKey.SenderId("Telebirr")))
        val query = SmsQuery(window, fields = setOf(SmsField.BODY))
        val entry = lab.engine.list(query).unwrap().items.single()
        assertEquals("Telebirr transfer sent: ETB 12.50.", entry.body)
        assertEquals(entry.body, lab.engine.get(entry.id, query.fields).unwrap().body)
        assertTrue(lab.engine.list(query.copy(literal = "fixture-only")).unwrap().items.isEmpty())
        assertEquals(entry.id, lab.engine.list(query.copy(literal = "transfer sent")).unwrap().items.single().id)
        lab.grant = lab.grant!!.copy(fields = setOf(SmsField.PEER))
        assertNull(lab.engine.list(query).unwrap().items.single().body)
    }

    @Test
    fun cbeSearchAndLookupUseOnlyTheApprovedProjection() = runBlocking {
        val lab = Lab(listOf(cbeRow(cbeIncomingFixture)), InboxBetaDisclosure)
        val query = SmsQuery(window, fields = setOf(SmsField.BODY))
        assertTrue(lab.engine.list(query).unwrap().items.isEmpty())
        lab.grant = lab.grant!!.copy(peers = setOf(PeerKey.SenderId("CBE")))
        assertTrue(lab.engine.list(query.copy(literal = "fictional-cbe-receipt")).unwrap().items.isEmpty())
        assertTrue(lab.engine.list(query.copy(literal = "901.01")).unwrap().items.isEmpty())
        val entry = lab.engine.list(query.copy(literal = "account credited")).unwrap().items.single()
        assertEquals("CBE account credited: ETB 42.75.", entry.body)
        assertEquals(entry.body, lab.engine.get(entry.id, query.fields).unwrap().body)
    }

    @Test
    fun pagesWithEqualTimestampsUseTheRowTieBreakerAndBindTheCursor() = runBlocking {
        val lab = Lab(listOf(row(1, 10), row(2, 10), row(3, 10)))
        val request = SmsQuery(window, limit = 2)
        val first = lab.engine.list(request).unwrap()
        val cursor = requireNotNull(first.nextCursor)
        assertEquals(listOf(3L, 2L).map { identity.message(row(it, 10), peer) }, first.items.map { it.id })
        assertEquals(Instant.ofEpochMilli(10), first.items.first().observedAt)
        assertEquals(8, first.items.first().id.version())
        assertEquals(2, first.items.first().id.variant())
        assertEquals(Error.INVALID_CURSOR, lab.engine.list(request.copy(limit = 1), cursor))
        assertEquals(Error.INVALID_CURSOR, lab.engine.listConversations(request, cursor))
        val last = lab.engine.list(request, cursor).unwrap()
        assertEquals(identity.message(row(1, 10), peer), last.items.single().id)
        assertNull(last.nextCursor)
        lab.grant = lab.grant!!.copy(revision = 2)
        assertEquals(Error.INVALID_CURSOR, lab.engine.list(request, cursor))
        assertEquals(Error.NOT_FOUND, lab.engine.get(first.items.first().id, emptySet()))
        assertEquals(0, lab.looks)
    }

    @Test
    fun callerCannotReuseAnotherCallersHandlesAndExpiredEntriesDontReadTheSource() = runBlocking {
        val lab = Lab(listOf(row(1), row(2)))
        val query = SmsQuery(window, limit = 1)
        val first = lab.engine.list(query).unwrap()
        val grant = lab.grant!!
        lab.grant = grant.copy(principal = UUID.randomUUID())
        assertEquals(Error.INVALID_CURSOR, lab.engine.list(query, first.nextCursor))
        assertEquals(Error.NOT_FOUND, lab.engine.get(first.items.single().id, emptySet()))
        lab.grant = grant
        lab.clock = TimeUnit.MINUTES.toNanos(15)
        assertEquals(Error.INVALID_CURSOR, lab.engine.list(query, first.nextCursor))
        assertEquals(Error.NOT_FOUND, lab.engine.get(first.items.single().id, emptySet()))
        assertEquals(1, lab.scans)
        assertEquals(0, lab.looks)
    }

    @Test
    fun filtersAndProjectionsSuppressProtectedAndUnresolvedRowsBeforeSearch() = runBlocking {
        val composed = ('\u00c9').toString() + sampleWord
        val lab = Lab(
            listOf(
                row(1, body = composed), row(2, body = composed), row(3, address = other, body = composed),
                row(4, address = null), row(5, direction = null), row(6, incarnation = -1),
                row(7, direction = SmsDirection.SENT, subscription = -1),
            ),
            disclosure = { if (it.position.rowId in setOf(2L, 5L)) SmsContentClass.PROTECTED else SmsContentClass.ORDINARY },
        )
        val search = SmsQuery(window, literal = "e\u0301" + sampleWord.uppercase(), direction = SmsDirection.INBOX)
        assertEquals(identity.message(row(1), peer), lab.engine.list(search).unwrap().items.single().id)
        assertNull(lab.engine.list(search.copy(fields = emptySet())).unwrap().items.single().body)
        assertEquals(Error.INVALID_QUERY, lab.engine.list(search.copy(literal = "e\u0301")))
        assertEquals(emptyList<SmsMessage>(), lab.engine.list(SmsQuery(window, peers = setOf(PeerKey.SenderId(other)))).unwrap().items)
        val masked = lab.engine.list(SmsQuery(window, fields = setOf(SmsField.DIRECTION))).unwrap().items
        assertEquals(listOf(SmsDirection.SENT, SmsDirection.INBOX), masked.map { it.direction })
        assertTrue(masked.all { it.body == null && it.peer == null && it.subscription == null && it.observedAt == null })
        lab.grant = lab.grant!!.copy(fields = setOf(SmsField.OBSERVED_AT))
        assertEquals(Error.DENIED, lab.engine.list(search))
        assertEquals(Error.DENIED, lab.engine.listConversations(SmsQuery(window)))
        lab.grant = lab.grant!!.copy(peers = emptySet())
        val before = lab.scans
        assertTrue(lab.engine.list(SmsQuery(window)).unwrap().items.isEmpty())
        assertEquals(before, lab.scans)
    }

    @Test
    fun verificationOptInSharesExactTextOnlyInsideTheGrant() = runBlocking {
        val verification = "  Verification code 246810. Keep this line.\n"
        val lab = Lab(listOf(
            row(1, body = verification), row(2, body = verification, subscription = 2),
            row(3, body = verification, subscription = null), row(4, body = verification, address = other),
            row(5, body = verification), row(6, body = verification), row(7, body = verification),
            row(8, body = verification, direction = SmsDirection.SENT), row(9, 100_050, body = verification),
        )) { candidate ->
            when (candidate.position.rowId) {
                5L -> SmsContentClass.PROTECTED
                6L -> SmsContentClass.UNCLASSIFIED
                7L -> SmsContentClass.ORDINARY
                else -> SmsContentClass.VERIFICATION_CODE
            }
        }
        val sim1 = requireNotNull(identity.subscription(1))
        val sim2 = requireNotNull(identity.subscription(2))
        lab.grant = lab.grant!!.copy(fields = setOf(SmsField.DIRECTION), subscriptions = setOf(sim1, sim2),
            directions = setOf(SmsDirection.INBOX))
        val search = SmsQuery(window, literal = "246810", subscription = sim1)
        assertEquals(Error.DENIED, lab.engine.list(search))
        assertNull(lab.engine.list(SmsQuery(window)).unwrap().items.single().body)
        lab.grant = lab.grant!!.copy(includeVerification = true, revision = 2)
        val all = lab.engine.list(SmsQuery(window)).unwrap().items
        assertEquals(3, all.size)
        assertEquals(2, all.count { it.body == verification })
        val otp = lab.engine.list(search).unwrap().items.single()
        assertEquals(verification, otp.body)
        assertEquals(verification, lab.engine.get(otp.id, setOf(SmsField.BODY), sim1).unwrap().body)
        assertNull(lab.engine.get(otp.id, setOf(SmsField.DIRECTION), sim1).unwrap().body)
        assertEquals(Error.NOT_FOUND, lab.engine.get(otp.id, setOf(SmsField.BODY), sim2))
        lab.grant = lab.grant!!.copy(includeVerification = false, revision = 3)
        assertEquals(Error.NOT_FOUND, lab.engine.get(otp.id, setOf(SmsField.BODY), sim1))
    }

    @Test
    fun conversationDiscoveryAndTimelinesRespectSubscriptionAndFields() = runBlocking {
        val lab = Lab(listOf(row(1), row(2, subscription = 2), row(3), row(4, subscription = null)))
        val query = SmsQuery(window)
        val inventory = lab.engine.listConversations(query).unwrap().items
        assertEquals(3, inventory.size)
        val known = identity.conversation(peer, identity.subscription(1))
        val timeline = lab.engine.timeline(known, query).unwrap().items
        assertEquals(listOf(3L, 1L).map { identity.message(row(it), peer) }, timeline.map { it.id })
        val unknown = identity.conversation(peer, null)
        assertNull(lab.engine.timeline(unknown, query).unwrap().items.single().subscription)
        lab.grant = lab.grant!!.copy(subscriptions = setOf(requireNotNull(identity.subscription(1))))
        assertEquals(Error.NOT_FOUND, lab.engine.timeline(unknown, query))
        assertEquals(listOf(known), lab.engine.listConversations(query).unwrap().items)
        assertEquals(Error.NOT_FOUND, lab.engine.timeline(UUID.randomUUID(), query))
    }

    @Test
    fun sparseSearchUsesBoundedEmptyPagesInALargeSyntheticInbox() = runBlocking {
        val hit = 99_480L
        val lab = Lab((1L..100_000L).map { row(it, body = sampleWord.takeIf { _ -> it == hit }) })
        val request = SmsQuery(window, literal = sampleWord, limit = 1)
        val first = lab.engine.list(request).unwrap()
        assertTrue(first.items.isEmpty())
        val second = lab.engine.list(request, requireNotNull(first.nextCursor)).unwrap()
        assertTrue(second.items.isEmpty())
        val third = lab.engine.list(request, requireNotNull(second.nextCursor)).unwrap()
        assertEquals(identity.message(row(hit), peer), third.items.single().id)
        assertNotNull(third.nextCursor)
        assertEquals(3, lab.scans)
    }

    @Test
    fun bytesAreBoundedAndOversizedBodiesAreNotSearchable() = runBlocking {
        val body = ('x').toString().repeat(4096)
        val lab = Lab(listOf(row(1, body = body), row(2, body = body), row(3, body = body), row(4, body = body + sampleWord)))
        val request = SmsQuery(window)
        val first = lab.engine.list(request).unwrap()
        assertEquals(3, first.items.size)
        assertNull(first.items.first().body)
        assertEquals(1, lab.engine.list(request, requireNotNull(first.nextCursor)).unwrap().items.size)
        assertTrue(lab.engine.list(request.copy(literal = sampleWord)).unwrap().items.isEmpty())
    }

    @Test
    fun overlapReplaysStableIdsAndDetectsLateInsertionDeletionAndRowReuse() = runBlocking {
        val lab = Lab(listOf(row(1, 10), row(2, 20)))
        val request = SmsQuery(SmsWindow(10, 21))
        val first = lab.engine.list(request).unwrap().items
        val stable = first.first().id
        val deleted = first.last().id
        assertEquals(stable, lab.engine.get(stable, emptySet()).unwrap().id)
        lab.source = SyntheticSmsRows(listOf(row(2, 20), row(3, 15)))
        assertEquals(Error.NOT_FOUND, lab.engine.get(deleted, emptySet()))
        val replay = lab.engine.list(request).unwrap().items
        assertEquals(stable, replay.first().id)
        assertEquals(identity.message(row(3, 15), peer), replay.last().id)
        lab.source = SyntheticSmsRows(listOf(row(2, 20, incarnation = 1), row(3, 15)))
        assertEquals(Error.NOT_FOUND, lab.engine.get(stable, emptySet()))
        assertNotEquals(stable, lab.engine.list(request).unwrap().items.first().id)
    }

    @Test
    fun malformedSourceAndRevocationFailClosed() = runBlocking {
        val lab = Lab(listOf(row(1)))
        val request = SmsQuery(window)
        lab.scanResult = SmsBatch(listOf(row(1), row(2)), false)
        assertEquals(Error.UNAVAILABLE, lab.engine.list(request))
        lab.scanResult = SmsBatch((1L..257L).map { row(it) }, true)
        assertEquals(Error.UNAVAILABLE, lab.engine.list(request))
        lab.scanResult = SmsBatch(emptyList(), true)
        assertEquals(Error.UNAVAILABLE, lab.engine.list(request))
        lab.scanResult = null
        lab.afterScan = { throw IOException() }
        assertEquals(Error.UNAVAILABLE, lab.engine.list(request))
        lab.afterScan = { lab.grant = null }
        assertEquals(Error.DENIED, lab.engine.list(request))
        val before = lab.scans
        assertEquals(Error.DENIED, lab.engine.list(request))
        assertEquals(before, lab.scans)
    }
}

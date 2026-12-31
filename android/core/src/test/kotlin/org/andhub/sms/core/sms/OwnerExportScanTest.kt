package org.andhub.sms.core.sms

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerExportScanTest {
    @Test
    fun traversesBothOrdersPastTheFormerLimitsWithIdenticalTimestamps() = runBlocking {
        val positions = (1L..13_019L).map { id -> SmsPosition(id / 23, id) }
        for (oldestFirst in listOf(true, false)) {
            val source = if (oldestFirst) positions else positions.asReversed()
            val expected = source.filter { it.rowId % 10L == 0L }
            val progress = ArrayList<Pair<Long, Long>>()
            var calls = 0
            val scan = scanOwnerExport(
                oldestFirst,
                authorized = { true },
                progress = { scanned, matched -> progress.add(scanned to matched) },
            ) { after, limit ->
                calls++
                val page = source.asSequence().filter {
                    after == null || (if (oldestFirst) it > after else it < after)
                }.take(limit).toList()
                OwnerExportBatch(
                    page.size,
                    page.lastOrNull(),
                    page.filter { it.rowId % 10L == 0L },
                    page.count { it.rowId % 1000L == 1L },
                )
            }
            assertEquals(expected, scan?.matches)
            assertEquals(14L, scan?.omittedOversized)
            assertEquals(13_019L to 1_301L, progress.last())
            assertTrue(calls > 46)
            assertTrue(progress.zipWithNext().all { (before, after) ->
                after.first > before.first && after.second >= before.second
            })
        }
    }

    @Test
    fun authorizationLossDiscardsMatchesAndStopsAdditionalBatches() = runBlocking {
        var available = true
        var calls = 0
        val scan = scanOwnerExport(
            oldestFirst = true,
            authorized = { available },
            progress = { _, _ -> available = false },
        ) { _, limit ->
            calls++
            val position = SmsPosition(0L, limit.toLong())
            OwnerExportBatch(limit, position, listOf(position), 0)
        }
        assertNull(scan)
        assertEquals(1, calls)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsABatchThatDoesNotAdvanceTheCursor() {
        runBlocking {
            val repeated = SmsPosition(0L, 1L)
            scanOwnerExport(true, { true }, { _, _ -> }) { _, limit ->
                OwnerExportBatch(limit, repeated, listOf(repeated), 0)
            }
        }
    }
}

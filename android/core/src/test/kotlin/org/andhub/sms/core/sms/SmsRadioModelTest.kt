package org.andhub.sms.core.sms

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SmsRadioModelTest {
    private val attempt = UUID.randomUUID()
    private val route = SmsRoute(UUID.randomUUID(), 1)

    @Test
    fun routeSelectionDeniesAbsentReplacedAndAmbiguousSubscriptions() {
        val alternate = SmsRoute(UUID.randomUUID(), 1)
        assertEquals(route, resolveSmsRoute(route, listOf(alternate, route)))
        assertNull(resolveSmsRoute(route, listOf(alternate)))
        assertNull(resolveSmsRoute(route, listOf(route.copy(generation = 2))))
        assertNull(resolveSmsRoute(route, listOf(route, route.copy(generation = 2))))
    }

    @Test
    fun duplicateForeignAndOutOfOrderCallbacksKeepMultipartStateConservative() {
        val radio = SmsRadioAttempt(attempt, 2)
        assertEquals(SmsRadioStatus.WAITING, radio.record(UUID.randomUUID(), 0, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.WAITING, radio.record(attempt, -1, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.WAITING, radio.record(attempt, 1, SmsRadioEvent.DELIVERED))
        assertEquals(SmsRadioStatus.WAITING, radio.record(attempt, 1, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.SENT, radio.record(attempt, 0, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.SENT, radio.record(attempt, 0, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.DELIVERED, radio.record(attempt, 0, SmsRadioEvent.DELIVERED))
    }

    @Test
    fun partialAndMissingCallbacksStayUncertainAndKnownFailuresRemainDistinct() {
        val partial = SmsRadioAttempt(attempt, 2)
        partial.record(attempt, 0, SmsRadioEvent.SENT)
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, partial.record(attempt, 1, SmsRadioEvent.DEFINITELY_NOT_SENT))
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, partial.record(attempt, 1, SmsRadioEvent.DELIVERED))

        val timedOut = SmsRadioAttempt(attempt, 1)
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, timedOut.expire())
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, timedOut.record(attempt, 0, SmsRadioEvent.SENT))

        val failed = SmsRadioAttempt(attempt, 1)
        assertEquals(SmsRadioStatus.FAILED, failed.record(attempt, 0, SmsRadioEvent.DEFINITELY_NOT_SENT))
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, failed.record(attempt, 0, SmsRadioEvent.SENT))
        assertEquals(SmsRadioStatus.OUTCOME_UNKNOWN, failed.status)
    }
}

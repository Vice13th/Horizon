package horizon.observatory.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class IntegrityAuditTest {
    @Test
    fun unrecognizedStoredTimestampDomainRemainsUnknown() {
        assertEquals(TimestampDomain.UNKNOWN, TimestampDomain.fromStoredValue("FUTURE_DOMAIN"))
    }

    @Test
    fun contiguousAndMonotonicSessionPasses() {
        val result = IntegrityAudit.audit(listOf(
            RawObservationView(1, 100),
            RawObservationView(2, 200),
            RawObservationView(3, 300)
        ))
        assertTrue(result.isClean)
    }

    @Test
    fun sequenceGapFails() {
        val result = IntegrityAudit.audit(listOf(
            RawObservationView(1, 100),
            RawObservationView(3, 300)
        ))
        assertFalse(result.sequenceContiguous)
        assertFalse(result.isClean)
    }

    @Test
    fun sourceTimestampRegressionDoesNotFailIngressIntegrity() {
        val result = IntegrityAudit.audit(listOf(
            RawObservationView(sequenceNumber = 1, sourceMonotonicTimestampNs = 300, ingestionMonotonicTimestampNs = 100, timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS),
            RawObservationView(sequenceNumber = 2, sourceMonotonicTimestampNs = 200, ingestionMonotonicTimestampNs = 200, timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS)
        ))
        assertTrue(result.ingestionTimestampsNonDecreasing)
        assertEquals(1, result.sourceTimestampRegressions)
        assertTrue(result.isClean)
    }

    @Test
    fun sourceTimestampRegressionsAreComparedWithinKnownDomains() {
        val result = IntegrityAudit.audit(listOf(
            RawObservationView(1, 300, timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS),
            RawObservationView(2, 100, timestampDomain = TimestampDomain.SOURCE_TIMESTAMP),
            RawObservationView(3, 200, timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS),
            RawObservationView(4, 50)
        ))

        assertEquals(4, result.sourceTimestampedObservationCount)
        assertEquals(1, result.sourceTimestampRegressions)
    }

    @Test
    fun ingestionTimestampRegressionFailsIntegrity() {
        val result = IntegrityAudit.audit(listOf(
            RawObservationView(sequenceNumber = 1, sourceMonotonicTimestampNs = 100, ingestionMonotonicTimestampNs = 300),
            RawObservationView(sequenceNumber = 2, sourceMonotonicTimestampNs = 200, ingestionMonotonicTimestampNs = 200)
        ))
        assertFalse(result.ingestionTimestampsNonDecreasing)
        assertFalse(result.isClean)
    }

    @Test
    fun incrementalAuditMatchesBatchAuditWithMissingTimestampsAndSequenceGap() {
        val rows = listOf(
            RawObservationView(1, 400, 100),
            RawObservationView(2, null, null),
            RawObservationView(4, 200, 120),
            RawObservationView(5, 250, 110),
            RawObservationView(6, null, 130)
        )
        val batch = IntegrityAudit.audit(rows)
        val incremental = IncrementalIntegrityAudit().also { builder -> rows.forEach(builder::append) }.finish()
        assertEquals(batch, incremental)
    }

    @Test
    fun incrementalAuditRequiresStrictSequenceOrdering() {
        val builder = IncrementalIntegrityAudit()
        builder.append(RawObservationView(1, 10, 10))
        assertThrows(IllegalArgumentException::class.java) {
            builder.append(RawObservationView(1, 20, 20))
        }
    }

    @Test
    fun emptyIncrementalAuditMatchesEmptyBatchAudit() {
        assertEquals(IntegrityAudit.audit(emptyList()), IncrementalIntegrityAudit().finish())
    }

    @Test
    fun pagedAuditMatchesBatchAuditAcrossOrderedKeysetPages() = runBlocking {
        val rows = listOf(
            RawObservationView(1, 400, 100),
            RawObservationView(2, null, null),
            RawObservationView(4, 200, 120),
            RawObservationView(5, 250, 110),
            RawObservationView(6, null, 130)
        )
        val requests = mutableListOf<Pair<Long, Int>>()

        val paged = auditOrderedObservationPages(pageSize = 2) { afterSequence, limit ->
            requests += afterSequence to limit
            rows.filter { it.sequenceNumber > afterSequence }.take(limit)
        }

        assertEquals(IntegrityAudit.audit(rows), paged)
        assertEquals(
            listOf(
                Long.MIN_VALUE to 2,
                2L to 2,
                5L to 2,
                6L to 2
            ),
            requests
        )
    }
}

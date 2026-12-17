package horizon.observatory.analysis

import horizon.observatory.analysis.fusion.FusionAnalysisEngine
import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionEnginePort
import horizon.observatory.storage.entity.ObservationEntity
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Analysis boundary that consumes the same immutable, session-scoped row list as Fusion. */
interface SessionAnalysisEnginePort {
    fun analyze(observations: List<ObservationEntity>): AnalysisSnapshot
}

enum class SessionEventTimeBasis {
    NONE,
    ANDROID_ELAPSED_REALTIME_NANOS,
    SINGLE_KNOWN_DOMAIN,
    MIXED_OR_UNKNOWN
}

data class SessionAnalysisVersion(
    val sessionId: String,
    val lifecycleState: String,
    val observationCount: Int,
    val firstSequenceNumber: Long?,
    val lastSequenceNumber: Long?,
    val latestObservationId: Long?,
    val rowIdentitySha256: String
) {
    /** Stable identity for one committed session/window/lifecycle revision. */
    val token: String
        get() = "$sessionId|$lifecycleState|$observationCount|$rowIdentitySha256"
}

/**
 * Immutable read model for one committed observation window.
 *
 * Android elapsed-realtime values are comparable only within the same device boot.
 * A current-boot reference is therefore attached only to an active session whose entire
 * input window explicitly uses Android elapsedRealtimeNanos.
 */
class SessionObservationSnapshot internal constructor(
    val version: SessionAnalysisVersion,
    val observations: List<ObservationEntity>,
    val eventTimeBasis: SessionEventTimeBasis,
    val timestampDomains: List<String>,
    val sourceEventTimeStartNs: Long?,
    val sourceEventTimeEndNs: Long?,
    val referenceMonotonicNs: Long?
)

class SessionAnalysisRequest internal constructor(
    val generation: Long,
    val channel: String,
    val snapshot: SessionObservationSnapshot,
    val fusionEnabled: Boolean
)

data class SessionAnalysisResult(
    val snapshot: SessionObservationSnapshot,
    val analysis: AnalysisSnapshot,
    val fusionSnapshot: FusionAnalysisSnapshot?,
    val fusionEnabled: Boolean
)

internal object SessionObservationRowsPolicy {
    fun resolve(
        sessionId: String,
        persistedRows: List<ObservationEntity>,
        previousSnapshot: SessionObservationSnapshot?
    ): List<ObservationEntity> {
        if (persistedRows.isNotEmpty()) return persistedRows
        return previousSnapshot
            ?.takeIf { it.version.sessionId == sessionId && it.observations.isNotEmpty() }
            ?.observations
            ?: persistedRows
    }
}

enum class SessionAnalysisExecutionState {
    IDLE,
    QUEUED,
    RUNNING,
    DISABLED,
    COMMITTED,
    PARTIAL,
    ABSTAINED,
    STALE_RETAINED,
    FAILED
}

/** Classifies completed Fusion output without inventing completeness or reliability. */
object SessionAnalysisExecutionStatePolicy {
    fun afterCommit(
        fusionEnabled: Boolean,
        fusionSnapshot: FusionAnalysisSnapshot?
    ): SessionAnalysisExecutionState {
        if (!fusionEnabled) return SessionAnalysisExecutionState.COMMITTED
        if (fusionSnapshot == null) return SessionAnalysisExecutionState.FAILED

        val explicitlyAbstained = fusionSnapshot.features.isEmpty() &&
            fusionSnapshot.findings.any { it.code == "INSUFFICIENT_EVIDENCE" }
        if (explicitlyAbstained) return SessionAnalysisExecutionState.ABSTAINED

        val partialEvidence = fusionSnapshot.sourceSummaries.any { source ->
            source.state in setOf("FAILED", "PERMISSION_DENIED", "STALE_RESULT") ||
                source.freshness == horizon.observatory.analysis.fusion.FusionFreshness.STALE
        } || fusionSnapshot.findings.any { finding ->
            finding.code == "ASSOCIATION_RESULT_CAPPED"
        } || fusionSnapshot.truncatedAssociationsCount > 0

        return if (partialEvidence) {
            SessionAnalysisExecutionState.PARTIAL
        } else {
            SessionAnalysisExecutionState.COMMITTED
        }
    }
}

/**
 * App-scoped coordinator. It creates one defensive immutable row-list and passes that exact
 * instance to both engines. Request generations are isolated by consumer channel so an export
 * cannot invalidate the visible UI calculation. Superseded results are discarded before commit.
 */
class SessionAnalysisCoordinator(
    private val analysisEngine: SessionAnalysisEnginePort,
    private val fusionEngine: FusionEnginePort,
    private val monotonicClock: () -> Long
) {
    private val generations = ConcurrentHashMap<String, AtomicLong>()
    // A superseded synchronous engine call cannot be interrupted mid-loop. Serialize CPU work so
    // cancelled UI requests cannot overlap and multiply allocations on Dispatchers.Default.
    private val executionLock = Any()

    fun createSnapshot(
        sessionId: String,
        lifecycleState: String,
        observations: List<ObservationEntity>
    ): SessionObservationSnapshot {
        require(sessionId.isNotBlank()) { "Session ID must not be blank" }
        require(lifecycleState.isNotBlank()) { "Session lifecycle state must not be blank" }
        require(observations.all { it.sessionId == sessionId }) {
            "Observation window contains rows from another session"
        }

        val ordered = observations.sortedWith(
            compareBy<ObservationEntity> { it.sequenceNumber }.thenBy { it.observationId }
        )
        require(ordered.zipWithNext().none { (left, right) ->
            left.sequenceNumber == right.sequenceNumber
        }) { "Observation window contains duplicate sequence numbers" }

        val immutableRows = Collections.unmodifiableList(ArrayList(ordered))
        val domains = ordered.map { it.timestampDomain.trim().ifEmpty { "UNKNOWN" } }.distinct().sorted()
        val allEventTimesPresent = ordered.isNotEmpty() && ordered.all { it.monotonicTimestampNs != null }
        val timeBasis = when {
            ordered.isEmpty() -> SessionEventTimeBasis.NONE
            allEventTimesPresent && domains == listOf(FusionAnalysisEngine.ELAPSED_REALTIME_DOMAIN) ->
                SessionEventTimeBasis.ANDROID_ELAPSED_REALTIME_NANOS
            allEventTimesPresent && domains.size == 1 && domains.single() != "UNKNOWN" ->
                SessionEventTimeBasis.SINGLE_KNOWN_DOMAIN
            else -> SessionEventTimeBasis.MIXED_OR_UNKNOWN
        }
        val eventTimes = if (
            timeBasis == SessionEventTimeBasis.ANDROID_ELAPSED_REALTIME_NANOS ||
            timeBasis == SessionEventTimeBasis.SINGLE_KNOWN_DOMAIN
        ) ordered.mapNotNull { it.monotonicTimestampNs } else emptyList()
        val activeSession = lifecycleState.uppercase() in ACTIVE_LIFECYCLE_STATES
        val referenceNow = if (
            activeSession && timeBasis == SessionEventTimeBasis.ANDROID_ELAPSED_REALTIME_NANOS
        ) monotonicClock() else null

        val digest = MessageDigest.getInstance("SHA-256")
        ordered.forEach { row ->
            digest.update("${row.sequenceNumber}:${row.observationId}\n".toByteArray(StandardCharsets.UTF_8))
        }
        val identityHash = digest.digest().joinToString("") { "%02x".format(it) }
        val version = SessionAnalysisVersion(
            sessionId = sessionId,
            lifecycleState = lifecycleState,
            observationCount = ordered.size,
            firstSequenceNumber = ordered.firstOrNull()?.sequenceNumber,
            lastSequenceNumber = ordered.lastOrNull()?.sequenceNumber,
            latestObservationId = ordered.lastOrNull()?.observationId,
            rowIdentitySha256 = identityHash
        )

        return SessionObservationSnapshot(
            version = version,
            observations = immutableRows,
            eventTimeBasis = timeBasis,
            timestampDomains = Collections.unmodifiableList(ArrayList(domains)),
            sourceEventTimeStartNs = eventTimes.minOrNull(),
            sourceEventTimeEndNs = eventTimes.maxOrNull(),
            referenceMonotonicNs = referenceNow
        )
    }

    fun begin(
        snapshot: SessionObservationSnapshot,
        fusionEnabled: Boolean,
        channel: String = "ui"
    ): SessionAnalysisRequest {
        require(channel.isNotBlank()) { "Analysis request channel must not be blank" }
        val generation = generations.computeIfAbsent(channel) { AtomicLong(0L) }.incrementAndGet()
        return SessionAnalysisRequest(generation, channel, snapshot, fusionEnabled)
    }

    /** Returns null when a newer request superseded this calculation before it could commit. */
    fun execute(request: SessionAnalysisRequest): SessionAnalysisResult? = synchronized(executionLock) {
        if (!isCurrent(request)) return@synchronized null
        val analysis = analysisEngine.analyze(request.snapshot.observations)
        if (!isCurrent(request)) return@synchronized null

        val fusion = if (request.fusionEnabled) {
            fusionEngine.analyze(request.snapshot.observations, request.snapshot.referenceMonotonicNs)
        } else null
        if (!isCurrent(request)) return@synchronized null

        SessionAnalysisResult(
            snapshot = request.snapshot,
            analysis = analysis,
            fusionSnapshot = fusion,
            fusionEnabled = request.fusionEnabled
        )
    }

    /** Invalidates only this request; it cannot cancel a newer request on the same channel. */
    fun cancel(request: SessionAnalysisRequest) {
        generations[request.channel]?.compareAndSet(request.generation, request.generation + 1L)
    }

    private fun isCurrent(request: SessionAnalysisRequest): Boolean =
        generations[request.channel]?.get() == request.generation

    companion object {
        private val ACTIVE_LIFECYCLE_STATES = setOf("RECORDING", "STOPPING")
    }
}

package horizon.observatory.astronomy.identity

/**
 * Raw Android GNSS identity. Values are retained verbatim; they are never normalized to a
 * constellation/SVID guess before storage or export.
 */
data class RawGnssSignalIdentity(
    val constellationType: Int,
    val svid: Int,
    val carrierFrequencyHz: Double?
)

enum class GnssIdentityMappingState {
    MAPPED,
    UNKNOWN_CONSTELLATION,
    SVID_OUT_OF_DOCUMENTED_RANGE,
    GLONASS_FCN_ENCODED_UNVERIFIED
}

enum class GnssConstellation(
    val androidType: Int,
    val label: String,
    val minimumSvid: Int,
    val maximumSvid: Int
) {
    GPS(1, "GPS", 1, 32),
    SBAS(2, "SBAS", 120, 158),
    GLONASS(3, "GLONASS", 1, 24),
    QZSS(4, "QZSS", 193, 202),
    BEIDOU(5, "BeiDou", 1, 63),
    GALILEO(6, "Galileo", 1, 36),
    IRNSS(7, "IRNSS", 1, 14)
}

data class GnssIdentityResolution(
    val raw: RawGnssSignalIdentity,
    val constellation: GnssConstellation?,
    val mappingState: GnssIdentityMappingState,
    /** A possible FCN only; this does not identify a GLONASS satellite. */
    val glonassFrequencyChannelCandidate: Int? = null
) {
    val displayLabel: String
        get() = if (mappingState == GnssIdentityMappingState.MAPPED) {
            "${constellation!!.label} ${raw.svid}"
        } else {
            "UNK_C${raw.constellationType}_SV${raw.svid}"
        }
}

/**
 * Resolves Android constellation codes and documented SVID ranges without interpreting
 * frequencies as satellite identity. Ranges follow Android GnssStatus conventions; values
 * outside those ranges remain visible as raw, unmapped identities.
 */
object GnssConstellationRegistry {
    fun resolve(raw: RawGnssSignalIdentity): GnssIdentityResolution {
        val constellation = GnssConstellation.entries.firstOrNull {
            it.androidType == raw.constellationType
        } ?: return GnssIdentityResolution(
            raw = raw,
            constellation = null,
            mappingState = GnssIdentityMappingState.UNKNOWN_CONSTELLATION
        )

        if (constellation == GnssConstellation.GLONASS && raw.svid in 101..124) {
            return GnssIdentityResolution(
                raw = raw,
                constellation = constellation,
                mappingState = GnssIdentityMappingState.GLONASS_FCN_ENCODED_UNVERIFIED,
                glonassFrequencyChannelCandidate = raw.svid - 100
            )
        }

        val mapped = raw.svid in constellation.minimumSvid..constellation.maximumSvid
        return GnssIdentityResolution(
            raw = raw,
            constellation = constellation,
            mappingState = if (mapped) {
                GnssIdentityMappingState.MAPPED
            } else {
                GnssIdentityMappingState.SVID_OUT_OF_DOCUMENTED_RANGE
            }
        )
    }
}

enum class GnssSignalActivity {
    ACTIVE_EVIDENCE,
    INACTIVE_PLACEHOLDER,
    INDETERMINATE
}

data class GnssSignalObservation(
    val raw: RawGnssSignalIdentity,
    val cn0DbHz: Double?,
    val usedInFix: Boolean?,
    val navigationMessageCount: Int?,
    val navigationMessageType: Int?,
    val monotonicTimestampNs: Long?,
    /** True when at least one status, measurement, or navigation source emitted this row. */
    val sourcePresent: Boolean
) {
    init {
        require(navigationMessageCount == null || navigationMessageCount >= 0)
    }
}

data class UnknownGnssSignalSignature(
    val rawConstellationType: Int,
    val rawSvid: Int,
    val mappingState: GnssIdentityMappingState,
    val observations: Int,
    val activeEvidenceObservations: Int,
    val inactivePlaceholderObservations: Int,
    val indeterminateObservations: Int,
    val firstMonotonicTimestampNs: Long?,
    val lastMonotonicTimestampNs: Long?,
    val carrierFrequenciesHz: List<Double>,
    val navigationMessageTypes: List<Int>
)

data class GnssDiscoverySummary(
    val observedRows: Int,
    val unknownSignatures: List<UnknownGnssSignalSignature>
)

/**
 * Pure registry and unknown-signal aggregation. Positive C/N0, `usedInFix=true`, or a positive
 * navigation-message count is active evidence. A row is considered an empty placeholder only
 * when C/N0 is exactly zero and both `usedInFix=false` and zero navigation messages are explicit.
 */
object GnssSignalDiscovery {
    fun classify(observation: GnssSignalObservation): GnssSignalActivity {
        if (observation.cn0DbHz?.let { it.isFinite() && it > 0.0 } == true ||
            observation.usedInFix == true ||
            observation.navigationMessageCount?.let { it > 0 } == true
        ) {
            return GnssSignalActivity.ACTIVE_EVIDENCE
        }
        if (observation.sourcePresent &&
            observation.cn0DbHz == 0.0 &&
            observation.usedInFix == false &&
            observation.navigationMessageCount == 0
        ) {
            return GnssSignalActivity.INACTIVE_PLACEHOLDER
        }
        return GnssSignalActivity.INDETERMINATE
    }

    fun summarize(observations: List<GnssSignalObservation>): GnssDiscoverySummary {
        val unknown = observations
            .filter { GnssConstellationRegistry.resolve(it.raw).mappingState != GnssIdentityMappingState.MAPPED }
            .groupBy { it.raw.constellationType to it.raw.svid }
            .map { (key, rows) ->
                val resolution = GnssConstellationRegistry.resolve(rows.first().raw)
                val activities = rows.map(::classify)
                val timestamps = rows.mapNotNull { it.monotonicTimestampNs }.filter { it >= 0L }
                UnknownGnssSignalSignature(
                    rawConstellationType = key.first,
                    rawSvid = key.second,
                    mappingState = resolution.mappingState,
                    observations = rows.size,
                    activeEvidenceObservations = activities.count { it == GnssSignalActivity.ACTIVE_EVIDENCE },
                    inactivePlaceholderObservations = activities.count {
                        it == GnssSignalActivity.INACTIVE_PLACEHOLDER
                    },
                    indeterminateObservations = activities.count { it == GnssSignalActivity.INDETERMINATE },
                    firstMonotonicTimestampNs = timestamps.minOrNull(),
                    lastMonotonicTimestampNs = timestamps.maxOrNull(),
                    carrierFrequenciesHz = rows.mapNotNull { it.raw.carrierFrequencyHz }
                        .filter { it.isFinite() }.distinct().sorted(),
                    navigationMessageTypes = rows.mapNotNull { it.navigationMessageType }.distinct().sorted()
                )
            }
            .sortedWith(compareBy<UnknownGnssSignalSignature>({ it.rawConstellationType }, { it.rawSvid }))
        return GnssDiscoverySummary(observedRows = observations.size, unknownSignatures = unknown)
    }
}

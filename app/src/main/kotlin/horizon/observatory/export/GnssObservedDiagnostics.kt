package horizon.observatory.export

import horizon.observatory.analysis.gnss.GnssNavigationMessageTelemetry
import horizon.observatory.analysis.gnss.GnssCorrelationEngine
import horizon.observatory.analysis.gnss.NavigationStreamRecord
import horizon.observatory.astronomy.identity.GnssConstellationRegistry
import horizon.observatory.astronomy.identity.GnssSignalDiscovery
import horizon.observatory.astronomy.identity.GnssSignalObservation
import horizon.observatory.astronomy.identity.RawGnssSignalIdentity
import horizon.observatory.astronomy.identity.UnknownGnssSignalSignature
import horizon.observatory.storage.entity.ObservationEntity
import org.json.JSONArray
import org.json.JSONObject

internal data class IdentityKey(val constellationType: Int, val svid: Int)

internal class GnssObservedDiagnosticsBuilder {
    private val identities = sortedMapOf<IdentityKey, Int>(
        compareBy({ it.constellationType }, { it.svid })
    )
    private val unknown = linkedMapOf<IdentityKey, UnknownGnssSignalSignature>()
    private val navigationTelemetry = GnssNavigationMessageTelemetry.Accumulator()
    private val statusSignalsParser = GnssCorrelationEngine()
    private var statusObservationRows = 0
    private var navigationObservationRows = 0

    fun append(row: ObservationEntity) {
        when (row.type) {
            "GNSS_STATUS" -> {
                statusObservationRows += 1
                statusSignalsParser.parseStatus(row).orEmpty().forEach { status ->
                    val raw = RawGnssSignalIdentity(
                        status.constellationType,
                        status.svid,
                        status.carrierFrequencyHz
                    )
                    val key = IdentityKey(raw.constellationType, raw.svid)
                    identities[key] = (identities[key] ?: 0) + 1

                    val observation = GnssSignalObservation(
                        raw = raw,
                        cn0DbHz = status.cn0DbHz,
                        usedInFix = status.usedInFix,
                        navigationMessageCount = null,
                        navigationMessageType = null,
                        monotonicTimestampNs = status.monotonicTimestampNs,
                        sourcePresent = true
                    )
                    GnssSignalDiscovery.summarize(listOf(observation)).unknownSignatures
                        .singleOrNull()
                        ?.let { signature -> mergeUnknown(key, signature) }
                }
            }
            "GNSS_NAVIGATION_MESSAGE" -> {
                navigationObservationRows += 1
                navigationTelemetry.append(
                    NavigationStreamRecord(
                        sessionId = row.sessionId,
                        monotonicNs = row.monotonicTimestampNs,
                        rawPayload = row.rawPayloadJson
                    )
                )
            }
        }
    }

    fun finish(): GnssObservedDiagnostics = GnssObservedDiagnostics(
        statusObservationRows = statusObservationRows,
        observedSignalRows = identities.values.sum(),
        identityCounts = identities.toMap(),
        unknownSignatures = unknown.values.toList(),
        navigationObservationRows = navigationObservationRows,
        navigationSummary = navigationTelemetry.finish()
    )

    private fun mergeUnknown(key: IdentityKey, value: UnknownGnssSignalSignature) {
        val previous = unknown[key]
        unknown[key] = if (previous == null) value else previous.copy(
            observations = previous.observations + value.observations,
            activeEvidenceObservations = previous.activeEvidenceObservations + value.activeEvidenceObservations,
            inactivePlaceholderObservations =
                previous.inactivePlaceholderObservations + value.inactivePlaceholderObservations,
            indeterminateObservations = previous.indeterminateObservations + value.indeterminateObservations,
            firstMonotonicTimestampNs = listOfNotNull(
                previous.firstMonotonicTimestampNs,
                value.firstMonotonicTimestampNs
            ).minOrNull(),
            lastMonotonicTimestampNs = listOfNotNull(
                previous.lastMonotonicTimestampNs,
                value.lastMonotonicTimestampNs
            ).maxOrNull(),
            carrierFrequenciesHz = (previous.carrierFrequenciesHz + value.carrierFrequenciesHz).distinct().sorted(),
            navigationMessageTypes =
                (previous.navigationMessageTypes + value.navigationMessageTypes).distinct().sorted()
        )
    }
}

internal data class GnssObservedDiagnostics(
    val statusObservationRows: Int,
    val observedSignalRows: Int,
    private val identityCounts: Map<IdentityKey, Int>,
    private val unknownSignatures: List<UnknownGnssSignalSignature>,
    val navigationObservationRows: Int,
    private val navigationSummary: horizon.observatory.analysis.gnss.GnssNavigationMessageTelemetrySummary
) {
    fun toJson(): JSONObject {
        val identityRows = JSONArray()
        identityCounts.entries.sortedWith(
            compareBy({ it.key.constellationType }, { it.key.svid })
        ).forEach { (identityKey, observedRows) ->
            val resolution = GnssConstellationRegistry.resolve(
                RawGnssSignalIdentity(identityKey.constellationType, identityKey.svid, null)
            )
            identityRows.put(JSONObject()
                .put("rawConstellationType", identityKey.constellationType)
                .put("rawSvid", identityKey.svid)
                .put("displayLabel", resolution.displayLabel)
                .put("mappingState", resolution.mappingState.name)
                .put("observedRows", observedRows))
        }

        val unknownRows = JSONArray()
        unknownSignatures.forEach { signature ->
            unknownRows.put(JSONObject()
                .put("rawConstellationType", signature.rawConstellationType)
                .put("rawSvid", signature.rawSvid)
                .put("displayLabel", "UNK_C${signature.rawConstellationType}_SV${signature.rawSvid}")
                .put("mappingState", signature.mappingState.name)
                .put("observedRows", signature.observations)
                .put("activeEvidenceRows", signature.activeEvidenceObservations)
                .put("inactivePlaceholderRows", signature.inactivePlaceholderObservations)
                .put("indeterminateRows", signature.indeterminateObservations)
                .putNullable("firstMonotonicTimestampNs", signature.firstMonotonicTimestampNs)
                .putNullable("lastMonotonicTimestampNs", signature.lastMonotonicTimestampNs)
                .put("carrierFrequenciesHz", JSONArray(signature.carrierFrequenciesHz))
                .put("navigationMessageTypes", JSONArray(signature.navigationMessageTypes)))
        }

        val streams = JSONArray()
        navigationSummary.streams.forEach { stream ->
            streams.put(JSONObject()
                .put("sessionId", stream.sessionId)
                .putNullable("androidType", stream.androidType)
                .put("formatLabel", stream.formatLabel)
                .putNullable("svid", stream.svid)
                .put("recordCount", stream.recordCount)
                .put("receiverParityPassedCount", stream.receiverParityPassedCount)
                .put("receiverParityRebuiltCount", stream.receiverParityRebuiltCount)
                .put("receiverParityUnknownCount", stream.receiverParityUnknownCount)
                .put("decodedGalileoWordCount", stream.decodedGalileoWordCount)
                .put("decodeUnavailableCounts", JSONObject(stream.decodeUnavailableCounts))
                .put("crcMatches", stream.crcMatches)
                .put("crcMismatches", stream.crcMismatches)
                .put("crcUnavailable", stream.crcUnavailable)
                .put("observedWordTypes", JSONArray(stream.observedWordTypes))
                .putNullable("firstMonotonicNs", stream.firstMonotonicNs)
                .putNullable("lastMonotonicNs", stream.lastMonotonicNs)
                .putNullable("arrivalRateHz", stream.arrivalRateHz))
        }
        return JSONObject()
            .put("artifactType", "GNSS_OBSERVED_DIAGNOSTICS")
            .put("evidenceStatus", "OBSERVED")
            .put("diagnosticOnly", true)
            .put("scope", "PERSISTED_SESSION_ROWS_ONLY")
            .put("identityDiscovery", JSONObject()
                .put("sourceObservationType", "GNSS_STATUS")
                .put("statusObservationRows", statusObservationRows)
                .put("observedSignalRows", observedSignalRows)
                .put("distinctIdentityCount", identityRows.length())
                .put("identities", identityRows)
                .put("unknownIdentities", unknownRows))
            .put("navigationTelemetry", JSONObject()
                .put("sourceObservationType", "GNSS_NAVIGATION_MESSAGE")
                .put("observationRows", navigationObservationRows)
                .put("recordCount", navigationSummary.recordCount)
                .put("streams", streams))
            .put("nonClaims", JSONArray(listOf(
                "Does not establish callback or persisted-data completeness.",
                "Does not establish navigation-message authentication or frame completeness.",
                "Does not establish PVT suitability, position, accuracy, or integrity."
            )))
    }

    private fun JSONObject.putNullable(name: String, value: Any?): JSONObject =
        put(name, value ?: JSONObject.NULL)
}

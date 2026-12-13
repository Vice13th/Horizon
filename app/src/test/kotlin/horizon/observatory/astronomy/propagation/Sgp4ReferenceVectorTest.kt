package horizon.observatory.astronomy.propagation

import horizon.observatory.astronomy.OmmRecord
import horizon.observatory.astronomy.time.PropagationTime
import horizon.observatory.astronomy.time.TimeBasis
import horizon.observatory.orbitcore.OrbitCoreSgp4Sdp4Backend
import java.time.Instant
import kotlin.math.pow
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the production app engine and runtime backend against representative Vallado vectors. */
class Sgp4ReferenceVectorTest {
    private data class ReferenceState(
        val minutesSinceEpoch: Double,
        val positionKm: DoubleArray,
        val velocityKmS: DoubleArray,
    )

    @Test
    fun productionEngineMatchesNearAndDeepSpaceReferenceVectors() {
        val engine = Sgp4Sdp4PropagationEngine(OrbitCoreSgp4Sdp4Backend())
        val cases = listOf(
            5 to (PropagationModelFamily.SGP4_NEAR_EARTH to listOf(0.0, 360.0, 720.0)),
            24208 to (PropagationModelFamily.SDP4_DEEP_SPACE to listOf(0.0, 120.0, 720.0)),
        )

        for ((satelliteId, expectations) in cases) {
            val orbit = parseTle(satelliteId)
            val references = parseReferenceStates(satelliteId).filter {
                it.minutesSinceEpoch in expectations.second
            }
            assertEquals("satellite $satelliteId reference rows", expectations.second.size, references.size)
            for (reference in references) {
                val targetMillis = orbit.epochUtc.toEpochMilli() +
                    Math.round(reference.minutesSinceEpoch * MILLIS_PER_MINUTE)
                val result = engine.propagate(
                    orbit,
                    PropagationTime(targetMillis, TimeBasis.CATALOG_UTC),
                )
                val success = result as? PropagationResult.Success
                    ?: throw AssertionError("satellite $satelliteId propagation failed: $result")

                assertEquals("satellite $satelliteId model", expectations.first, success.modelUsed)
                assertEquals(
                    "satellite $satelliteId epoch offset",
                    reference.minutesSinceEpoch,
                    success.minutesFromEpoch,
                    EPOCH_OFFSET_TOLERANCE_MINUTES,
                )
                assertStateMatchesReference(satelliteId, reference, success.state)
            }
        }
    }

    @Test
    fun productionEngineSupportsPropagationBeforeTheElementEpoch() {
        val orbit = parseTle(5)
        val targetMillis = orbit.epochUtc.toEpochMilli() - 360L * MILLIS_PER_MINUTE.toLong()
        val result = Sgp4Sdp4PropagationEngine(OrbitCoreSgp4Sdp4Backend()).propagate(
            orbit,
            PropagationTime(targetMillis, TimeBasis.CATALOG_UTC),
        )
        val success = result as? PropagationResult.Success
            ?: throw AssertionError("pre-epoch propagation failed: $result")

        assertEquals(-360.0, success.minutesFromEpoch, EPOCH_OFFSET_TOLERANCE_MINUTES)
        assertTrue(success.state.xKm.isFinite() && success.state.yKm.isFinite() && success.state.zKm.isFinite())
        assertTrue(success.state.vxKmS.isFinite() && success.state.vyKmS.isFinite() && success.state.vzKmS.isFinite())
    }

    private fun assertStateMatchesReference(
        satelliteId: Int,
        reference: ReferenceState,
        state: TemeState,
    ) {
        val positionErrorKm = sqrt(
            (state.xKm - reference.positionKm[0]).pow(2) +
                (state.yKm - reference.positionKm[1]).pow(2) +
                (state.zKm - reference.positionKm[2]).pow(2),
        )
        val velocityErrorKmS = sqrt(
            (state.vxKmS - reference.velocityKmS[0]).pow(2) +
                (state.vyKmS - reference.velocityKmS[1]).pow(2) +
                (state.vzKmS - reference.velocityKmS[2]).pow(2),
        )
        // The app propagation API resolves request times to milliseconds; these bounds include
        // that quantization plus the printed precision of the published reference vectors.
        assertTrue(
            "satellite $satelliteId at ${reference.minutesSinceEpoch} min position error " +
                "$positionErrorKm km exceeds $POSITION_TOLERANCE_KM km",
            positionErrorKm <= POSITION_TOLERANCE_KM,
        )
        assertTrue(
            "satellite $satelliteId at ${reference.minutesSinceEpoch} min velocity error " +
                "$velocityErrorKmS km/s exceeds $VELOCITY_TOLERANCE_KM_S km/s",
            velocityErrorKmS <= VELOCITY_TOLERANCE_KM_S,
        )
    }

    private fun parseTle(satelliteId: Int): OmmRecord {
        val lines = resourceLines("SGP4-VER.TLE").filter { it.startsWith("1 ") || it.startsWith("2 ") }
        val pair = lines.chunked(2).firstOrNull {
            it.size == 2 && it[0].substring(2, 7).trim().toInt() == satelliteId
        } ?: throw AssertionError("TLE for satellite $satelliteId not found")
        val (line1, line2) = pair
        assertEquals(satelliteId, line2.substring(2, 7).trim().toInt())
        val shortYear = line1.substring(18, 20).toInt()
        val year = if (shortYear < 57) 2000 + shortYear else 1900 + shortYear
        val dayOfYear = line1.substring(20, 32).trim().toDouble()
        val epoch = Instant.parse("${year.toString().padStart(4, '0')}-01-01T00:00:00Z")
            .plusNanos(Math.round((dayOfYear - 1.0) * NANOS_PER_DAY))

        return OmmRecord(
            noradCatId = satelliteId.toLong(),
            objectName = null,
            objectId = line1.substring(9, 17).trim(),
            classification = line1.substring(7, 8),
            epochRaw = line1.substring(18, 32).trim(),
            epochUtc = epoch,
            meanMotionRevPerDay = line2.substring(52, 63).trim().toDouble(),
            eccentricity = ("0." + line2.substring(26, 33).trim()).toDouble(),
            inclinationDeg = line2.substring(8, 16).trim().toDouble(),
            raanDeg = line2.substring(17, 25).trim().toDouble(),
            argOfPericenterDeg = line2.substring(34, 42).trim().toDouble(),
            meanAnomalyDeg = line2.substring(43, 51).trim().toDouble(),
            ephemerisType = line1.substring(62, 63).trim().ifEmpty { "0" }.toInt(),
            elementSetNo = line1.substring(64, 68).trim().toInt(),
            revAtEpoch = line2.substring(63, 68).trim().toLong(),
            bstar = parseImpliedExponent(line1.substring(53, 61)),
            meanMotionDot = line1.substring(33, 43).trim().toDouble(),
            meanMotionDdot = parseImpliedExponent(line1.substring(44, 52)),
        )
    }

    private fun parseReferenceStates(satelliteId: Int): List<ReferenceState> {
        var inBlock = false
        return resourceLines("tcppver.out").mapNotNull { line ->
            val tokens = line.trim().split(Regex("\\s+"))
            if (tokens.size == 2 && tokens[1] == "xx") {
                inBlock = tokens[0].toInt() == satelliteId
                return@mapNotNull null
            }
            if (!inBlock || tokens.size < 7) return@mapNotNull null
            val values = tokens.take(7).map { it.toDouble() }
            ReferenceState(
                minutesSinceEpoch = values[0],
                positionKm = values.subList(1, 4).toDoubleArray(),
                velocityKmS = values.subList(4, 7).toDoubleArray(),
            )
        }
    }

    private fun parseImpliedExponent(field: String): Double {
        val value = field.trim()
        val sign = if (value.startsWith("-")) -1.0 else 1.0
        val body = value.trimStart('+', '-')
        val exponent = body.takeLast(2).toInt()
        return sign * ("0." + body.dropLast(2)).toDouble() * 10.0.pow(exponent)
    }

    private fun resourceLines(name: String): List<String> =
        checkNotNull(javaClass.getResourceAsStream("/sgp4/$name")) { "missing test resource /sgp4/$name" }
            .bufferedReader(Charsets.US_ASCII)
            .use { it.readLines() }

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000.0
        const val NANOS_PER_DAY = 86_400_000_000_000.0
        const val POSITION_TOLERANCE_KM = 0.01
        const val VELOCITY_TOLERANCE_KM_S = 0.0001
        const val EPOCH_OFFSET_TOLERANCE_MINUTES = 0.00002
    }
}

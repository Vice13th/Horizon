package horizon.observatory.orbitcore

import horizon.observatory.astronomy.propagation.BackendResult
import horizon.observatory.astronomy.propagation.BackendState
import horizon.observatory.astronomy.propagation.PropagationModelFamily
import horizon.observatory.astronomy.propagation.Sgp4Sdp4Backend
import horizon.observatory.astronomy.propagation.Sgp4Sdp4Input
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.time.Instant
import kotlin.math.PI

/**
 * OrbitCore adapter that intentionally has no compile-time reference to OrbitCore classes.
 *
 * OrbitCore is compiled with newer Kotlin metadata than the app's persistence-processing
 * toolchain can safely consume. Reflection is therefore used as the narrow containment mechanism:
 * OrbitCore is runtime-only and its types cannot become part of this module's Kotlin ABI or
 * compile classpath.
 */
class OrbitCoreSgp4Sdp4Backend : Sgp4Sdp4Backend {
    override val name: String = "OrbitCore"
    override val version: String = "0.1.1-nanosecond-time"
    override val supportsDeepSpace: Boolean = true

    override fun propagate(input: Sgp4Sdp4Input, minutesSinceEpoch: Double): BackendResult {
        validateInput(input)?.let { return BackendResult.Error(null, it) }
        if (!minutesSinceEpoch.isFinite()) {
            return BackendResult.Error(null, "minutesSinceEpoch must be finite")
        }

        val deltaNanosAsDouble = minutesSinceEpoch * NANOS_PER_MINUTE
        if (!deltaNanosAsDouble.isFinite() ||
            deltaNanosAsDouble >= Long.MAX_VALUE.toDouble() ||
            deltaNanosAsDouble <= Long.MIN_VALUE.toDouble()
        ) {
            return BackendResult.Error(null, "minutesSinceEpoch is outside nanosecond timestamp range")
        }

        return try {
            val targetEpoch = input.epochUtc.plusNanos(Math.round(deltaNanosAsDouble))
            val api = ORBIT_CORE_API
            val cachedSatellite = satelliteFor(input, api)
            val instant = api.kotlinInstantFromJavaInstant(targetEpoch)
            // Satellite caches its last PositionVelocity in mutable fields; synchronize per
            // instance so concurrent requests cannot observe a mismatched cache key/value.
            val pv = synchronized(cachedSatellite.instance) { api.positionAt.invoke(cachedSatellite.instance, instant) }
            val position = api.positionField.invoke(pv)
            val velocity = api.velocityField.invoke(pv)
            val state = BackendState(
                xKm = (api.vectorX.invoke(position) as Number).toDouble(),
                yKm = (api.vectorY.invoke(position) as Number).toDouble(),
                zKm = (api.vectorZ.invoke(position) as Number).toDouble(),
                vxKmS = (api.vectorX.invoke(velocity) as Number).toDouble(),
                vyKmS = (api.vectorY.invoke(velocity) as Number).toDouble(),
                vzKmS = (api.vectorZ.invoke(velocity) as Number).toDouble(),
            )
            if (!state.isFinite()) {
                return BackendResult.Error(null, "OrbitCore returned a non-finite position or velocity")
            }

            val periodMinutes = cachedSatellite.periodMinutes
            val model = if (periodMinutes >= DEEP_SPACE_PERIOD_MINUTES) {
                PropagationModelFamily.SDP4_DEEP_SPACE
            } else {
                PropagationModelFamily.SGP4_NEAR_EARTH
            }
            BackendResult.Ok(state, model)
        } catch (e: Exception) {
            BackendResult.Error(null, "OrbitCore reflection/propagation failure: ${e.rootCauseMessage()}")
        }
    }

    private data class CachedSatellite(val instance: Any, val periodMinutes: Double)

    private val satelliteCache = LinkedHashMap<Sgp4Sdp4Input, CachedSatellite>(16, 0.75f, true)

    private fun satelliteFor(input: Sgp4Sdp4Input, api: Api): CachedSatellite = synchronized(satelliteCache) {
        satelliteCache[input]?.let { return@synchronized it }
        val satellite = api.satelliteCtor.newInstance(api.createOmm(input))
        val period = (api.periodMinutes.invoke(satellite) as Number).toDouble()
        check(period.isFinite() && period > 0.0) { "OrbitCore returned invalid recovered period: ${period}" }
        val cached = CachedSatellite(satellite, period)
        satelliteCache[input] = cached
        if (satelliteCache.size > MAX_CACHED_SATELLITES) {
            val eldest = satelliteCache.entries.iterator()
            eldest.next()
            eldest.remove()
        }
        cached
    }

    private fun validateInput(input: Sgp4Sdp4Input): String? {
        if (input.noradCatId <= 0L) return "NORAD catalog ID must be positive"
        if (!input.meanMotionRadPerMin.isFinite() || input.meanMotionRadPerMin <= 0.0) {
            return "meanMotionRadPerMin must be finite and positive"
        }
        if (!input.eccentricity.isFinite() || input.eccentricity < 0.0 || input.eccentricity >= 1.0) {
            return "eccentricity must be finite and in [0, 1)"
        }
        val angles = listOf(
            "inclinationRad" to input.inclinationRad,
            "raanRad" to input.raanRad,
            "argOfPericenterRad" to input.argOfPericenterRad,
            "meanAnomalyRad" to input.meanAnomalyRad,
        )
        angles.firstOrNull { !it.second.isFinite() }?.let {
            return "${it.first} must be finite"
        }
        if (input.inclinationRad < 0.0 || input.inclinationRad > PI) return "inclinationRad must be within [0, PI]"
        if (!input.bstar.isFinite()) return "bstar must be finite"
        if (input.meanMotionDotRevPerDay2?.isFinite() == false) {
            return "meanMotionDotRevPerDay2 must be finite when provided"
        }
        if (input.meanMotionDdotRevPerDay3?.isFinite() == false) {
            return "meanMotionDdotRevPerDay3 must be finite when provided"
        }
        return null
    }

    private class Api private constructor(
        val satelliteCtor: Constructor<*>,
        val positionAt: Method,
        val periodMinutes: Method,
        val positionField: Method,
        val velocityField: Method,
        val vectorX: Method,
        val vectorY: Method,
        val vectorZ: Method,
        private val ommCtor: Constructor<*>,
        private val instantFactory: Method,
        private val instantCompanion: Any,
    ) {
        fun createOmm(input: Sgp4Sdp4Input): Any {
            val args = arrayOfNulls<Any>(17)
            args[0] = input.objectName ?: "NORAD-${input.noradCatId}"
            args[1] = input.objectId ?: "NORAD-${input.noradCatId}"
            args[2] = kotlinInstantFromJavaInstant(input.epochUtc)
            args[3] = input.meanMotionRadPerMin * 1440.0 / (2.0 * PI)
            args[4] = input.eccentricity
            args[5] = Math.toDegrees(input.inclinationRad)
            args[6] = Math.toDegrees(input.raanRad)
            args[7] = Math.toDegrees(input.argOfPericenterRad)
            args[8] = Math.toDegrees(input.meanAnomalyRad)
            args[9] = input.ephemerisType?.toLong() ?: 0L
            args[10] = input.classification ?: "U"
            args[11] = input.noradCatId
            args[12] = input.elementSetNo?.toLong() ?: 0L
            args[13] = input.revAtEpoch ?: 0L
            args[14] = input.bstar
            args[15] = input.meanMotionDotRevPerDay2 ?: 0.0
            args[16] = input.meanMotionDdotRevPerDay3 ?: 0.0
            return ommCtor.newInstance(*args)
        }

        fun kotlinInstantFromJavaInstant(instant: Instant): Any =
            instantFactory.invoke(instantCompanion, instant.epochSecond, instant.nano) ?: error("kotlin.time.Instant factory returned null")

        companion object {
            fun load(): Api {
                val ommClass = Class.forName("com.parodison.orbit.core.satellite.model.OrbitMeanElementsMessage")
                val satelliteClass = Class.forName("com.parodison.orbit.core.satellite.Satellite")
                val pvClass = Class.forName("com.parodison.orbit.core.sgp4.model.PositionVelocity")
                val vectorClass = Class.forName("com.parodison.orbit.core.sgp4.model.Vector3")
                val instantClass = Class.forName("kotlin.time.Instant")
                val instantCompanionClass = Class.forName("kotlin.time.Instant\$Companion")

                val ommCtor = ommClass.constructors.singleOrNull { it.parameterCount == 17 }
                    ?: error("OrbitCore OMM constructor with 17 parameters not found")
                val satelliteCtor = satelliteClass.constructors.singleOrNull { it.parameterCount == 1 }
                    ?: error("OrbitCore Satellite(OMM) constructor not found")

                val positionAt = satelliteClass.methods.singleOrNull { it.name == "positionAt" && it.parameterCount == 1 }
                    ?: error("OrbitCore Satellite.positionAt(Instant) not found")
                val periodMinutes = satelliteClass.methods.singleOrNull { it.name == "getPeriodMinutes" && it.parameterCount == 0 }
                    ?: error("OrbitCore Satellite.periodMinutes not found")
                val positionField = pvClass.methods.singleOrNull { it.name == "getPosition" && it.parameterCount == 0 }
                    ?: error("OrbitCore PositionVelocity.position not found")
                val velocityField = pvClass.methods.singleOrNull { it.name == "getVelocity" && it.parameterCount == 0 }
                    ?: error("OrbitCore PositionVelocity.velocity not found")
                val vectorX = vectorClass.methods.singleOrNull { it.name == "getX" && it.parameterCount == 0 }
                    ?: error("OrbitCore Vector3.x not found")
                val vectorY = vectorClass.methods.singleOrNull { it.name == "getY" && it.parameterCount == 0 }
                    ?: error("OrbitCore Vector3.y not found")
                val vectorZ = vectorClass.methods.singleOrNull { it.name == "getZ" && it.parameterCount == 0 }
                    ?: error("OrbitCore Vector3.z not found")

                val instantFactory = instantCompanionClass.methods.singleOrNull {
                    it.name == "fromEpochSeconds" &&
                        it.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType, Int::class.javaPrimitiveType))
                } ?: error("kotlin.time.Instant.fromEpochSeconds(Long, Int) not found")

                check(instantClass.isAssignableFrom(instantFactory.returnType)) { "OrbitCore Instant factory mismatch" }
                val instantCompanion = instantClass.getField("Companion").get(null) ?: error("kotlin.time.Instant.Companion is null")
                check(instantCompanionClass.isInstance(instantCompanion)) { "kotlin.time.Instant.Companion missing" }

                return Api(
                    satelliteCtor, positionAt, periodMinutes, positionField, velocityField,
                    vectorX, vectorY, vectorZ, ommCtor, instantFactory, instantCompanion
                )
            }
        }
    }

    private companion object {
        const val NANOS_PER_MINUTE = 60_000_000_000.0
        const val DEEP_SPACE_PERIOD_MINUTES = 225.0
        const val MAX_CACHED_SATELLITES = 128
        val ORBIT_CORE_API: Api by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { Api.load() }
    }
}

private fun BackendState.isFinite(): Boolean =
    xKm.isFinite() && yKm.isFinite() && zKm.isFinite() &&
        vxKmS.isFinite() && vyKmS.isFinite() && vzKmS.isFinite()

private fun Throwable.rootCauseMessage(): String {
    var t: Throwable = this
    while (t.cause != null && t.cause !== t) t = t.cause!!
    return t.message ?: t::class.java.name
}

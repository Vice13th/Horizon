package horizon.observatory.acquisition.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.core.content.ContextCompat
import horizon.observatory.acquisition.base.ObservationSource
import horizon.observatory.core.time.TimestampEngine
import horizon.observatory.domain.model.CapabilityState
import horizon.observatory.domain.model.EvidenceStatus
import horizon.observatory.domain.model.ObservationProvenance
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.domain.model.SourceStatus
import horizon.observatory.domain.model.TimestampDomain
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class SensorObservationSource(private val context: Context) : ObservationSource {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val activeRegistration = AtomicReference<SensorCallbackRegistration?>(null)
    private val stopRequested = AtomicBoolean(false)

    @Volatile
    private var closeFlow: (() -> Unit)? = null

    internal val deliveryDiagnostics = SensorDeliveryDiagnostics()

    override val status: SourceStatus
        get() = when {
            sensorManager == null -> SourceStatus.UNAVAILABLE
            sensorManager.getSensorList(Sensor.TYPE_ALL).none { it.type in SUPPORTED_TYPES } -> SourceStatus.UNAVAILABLE
            else -> SourceStatus.AVAILABLE
        }

    override val observationFlow: Flow<RawObservation> = callbackFlow {
        val manager = sensorManager ?: run {
            deliveryDiagnostics.markUnavailable("SENSOR_MANAGER_MISSING")
            close()
            return@callbackFlow
        }
        if (stopRequested.get()) {
            deliveryDiagnostics.markUnavailable("STOP_REQUESTED_BEFORE_REGISTRATION")
            close()
            return@callbackFlow
        }

        val activityRecognitionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.ACTIVITY_RECOGNITION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val availableSensors = try {
            manager.getSensorList(Sensor.TYPE_ALL)
        } catch (failure: Exception) {
            deliveryDiagnostics.markUnavailable("SENSOR_ENUMERATION_FAILED")
            Log.w(TAG, "Unable to enumerate Android sensors", failure)
            close()
            return@callbackFlow
        }
        val sensors = availableSensors
            .filter { it.type in SUPPORTED_TYPES || it.isStepSensor() }
            .filterNot { it.isStepSensor() && !activityRecognitionGranted }
        if (sensors.isEmpty()) {
            deliveryDiagnostics.markUnavailable("NO_SUPPORTED_SENSOR_OR_PERMISSION")
            close()
            return@callbackFlow
        }

        val callbackThread = HandlerThread(
            "HorizonSensorCallbacks-${System.identityHashCode(this@SensorObservationSource)}"
        ).apply { start() }
        val callbackHandler = Handler(callbackThread.looper)
        val eventListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val observation = try {
                    event.toRawObservation()
                } catch (failure: Exception) {
                    val type = runCatching { sensorObservationTypeFor(event.sensor.type) }
                        .getOrDefault(ObservationType.SENSOR_GENERIC)
                    deliveryDiagnostics.recordConversionFailure(type)
                    Log.w(TAG, "Unable to serialize sensor callback type=${type.name}", failure)
                    return
                }
                recordSensorTrySend(deliveryDiagnostics, observation.type) {
                    trySend(observation)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registrationLock = Any()
        val registration = SensorCallbackRegistration(
            unregister = { synchronized(registrationLock) { manager.unregisterListener(eventListener) } },
            quitSafely = { callbackThread.quitSafely() },
            awaitTermination = {
                callbackThread.join(SENSOR_CALLBACK_THREAD_JOIN_TIMEOUT_MS)
                check(!callbackThread.isAlive) { "Sensor callback HandlerThread did not stop before deadline" }
            }
        )
        activeRegistration.set(registration)
        closeFlow = { close() }

        var registeredCount = 0
        for (sensor in sensors) {
            val registered = synchronized(registrationLock) {
                if (stopRequested.get()) {
                    null
                } else {
                    try {
                        manager.registerListener(
                            eventListener,
                            sensor,
                            SensorManager.SENSOR_DELAY_NORMAL,
                            callbackHandler
                        )
                    } catch (failure: Exception) {
                        Log.w(TAG, "Sensor registration failed type=${sensor.type} name=${sensor.name}", failure)
                        false
                    }
                }
            } ?: break
            deliveryDiagnostics.recordRegistration(
                sensorType = sensor.type,
                sensorName = sensor.name.orEmpty(),
                success = registered
            )
            if (registered) registeredCount++
        }
        deliveryDiagnostics.finishRegistration()
        if (stopRequested.get() || registeredCount == 0) close()

        awaitClose {
            closeFlow = null
            activeRegistration.compareAndSet(registration, null)
            registration.stop { failure ->
                deliveryDiagnostics.recordCallbackThreadShutdownFailure()
                Log.w(TAG, "Sensor callback cleanup failed", failure)
            }
        }
    }.buffer(SENSOR_CHANNEL_CAPACITY)

    override fun start() = Unit

    override fun stop() {
        stopRequested.set(true)
        activeRegistration.getAndSet(null)?.stop { failure ->
            deliveryDiagnostics.recordCallbackThreadShutdownFailure()
            Log.w(TAG, "Sensor callback stop failed", failure)
        }
        closeFlow?.invoke()
    }

    internal fun resetDeliveryDiagnostics() {
        stopRequested.set(false)
        deliveryDiagnostics.resetForSession()
    }

    internal fun recordCollectorReceipt(type: ObservationType) {
        deliveryDiagnostics.recordCollected(type)
    }

    internal fun recordDurableEnqueue(type: ObservationType) {
        deliveryDiagnostics.recordEnqueued(type)
    }

    internal fun deliveryDiagnosticsSnapshot(): JSONObject = deliveryDiagnostics.snapshot()

    internal fun finalizeDeliveryDiagnostics(finalState: String = "FINALIZED") {
        deliveryDiagnostics.finalizeSession(finalState)
    }

    private fun SensorEvent.toRawObservation(): RawObservation {
        // Copy values synchronously: Android may reuse the SensorEvent instance after this callback.
        val elapsedNs = timestamp
        val copiedValues = values.map { it.toDouble() }
        val sourceSensor = sensor
        val type = sensorObservationTypeFor(sourceSensor.type)
        val payload = JSONObject().apply {
            put("sensorType", sourceSensor.type)
            put("sensorName", sourceSensor.name ?: JSONObject.NULL)
            put("vendor", sourceSensor.vendor ?: JSONObject.NULL)
            put("accuracy", accuracy)
            put("values", org.json.JSONArray(copiedValues))
            put("sensorTimestampNs", elapsedNs)
        }
        return RawObservation(
            type = type,
            utcTimestampMs = TimestampEngine.elapsedNanosToUtcMillis(elapsedNs),
            monotonicTimestampNs = elapsedNs,
            provider = "SensorManager",
            payloadJson = payload.toString(),
            technology = "SENSOR",
            capabilityState = CapabilityState.AVAILABLE_NOW,
            evidenceStatus = EvidenceStatus.MEASURED,
            provenance = ObservationProvenance.RAW_ACQUISITION,
            timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS
        )
    }

    private fun Sensor.isStepSensor(): Boolean =
        type == Sensor.TYPE_STEP_DETECTOR ||
            type == Sensor.TYPE_STEP_COUNTER ||
            name?.contains("step", ignoreCase = true) == true

    companion object {
        private const val TAG = "SensorObservationSource"
        internal const val SENSOR_CHANNEL_CAPACITY = 64
        private const val SENSOR_CALLBACK_THREAD_JOIN_TIMEOUT_MS = 1_000L

        private val SUPPORTED_TYPES = setOf(
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_LIGHT,
            Sensor.TYPE_PROXIMITY,
            Sensor.TYPE_GRAVITY,
            Sensor.TYPE_LINEAR_ACCELERATION,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_PRESSURE,
            Sensor.TYPE_STEP_DETECTOR,
            Sensor.TYPE_STEP_COUNTER
        )
    }
}

internal fun sensorObservationTypeFor(sensorType: Int): ObservationType = when (sensorType) {
    Sensor.TYPE_ACCELEROMETER -> ObservationType.SENSOR_ACCEL
    Sensor.TYPE_GYROSCOPE -> ObservationType.SENSOR_GYRO
    Sensor.TYPE_MAGNETIC_FIELD -> ObservationType.SENSOR_MAGNETIC
    Sensor.TYPE_LIGHT -> ObservationType.SENSOR_LIGHT
    Sensor.TYPE_PROXIMITY -> ObservationType.SENSOR_PROXIMITY
    Sensor.TYPE_GRAVITY -> ObservationType.SENSOR_GRAVITY
    Sensor.TYPE_LINEAR_ACCELERATION -> ObservationType.SENSOR_LINEAR_ACCEL
    Sensor.TYPE_ROTATION_VECTOR -> ObservationType.SENSOR_ROTATION
    Sensor.TYPE_PRESSURE -> ObservationType.SENSOR_PRESSURE
    Sensor.TYPE_STEP_DETECTOR,
    Sensor.TYPE_STEP_COUNTER -> ObservationType.SENSOR_STEP
    else -> ObservationType.SENSOR_GENERIC
}

/** Idempotent callback cleanup seam; unregister always precedes safe HandlerThread shutdown. */
internal class SensorCallbackRegistration(
    private val unregister: () -> Unit,
    private val quitSafely: () -> Unit,
    private val awaitTermination: () -> Unit = {}
) {
    private val stopped = AtomicBoolean(false)

    fun stop(onFailure: (Exception) -> Unit = {}) {
        if (!stopped.compareAndSet(false, true)) return
        try {
            unregister()
        } catch (failure: Exception) {
            onFailure(failure)
        }
        try {
            quitSafely()
        } catch (failure: Exception) {
            onFailure(failure)
        }
        try {
            awaitTermination()
        } catch (failure: Exception) {
            onFailure(failure)
        }
    }
}

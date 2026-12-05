package horizon.observatory.acquisition.sensor

import android.hardware.Sensor
import horizon.observatory.domain.model.ObservationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorObservationSourceTest {
    @Test
    fun mapsAndroidSensorTypesToStableObservationTypes() {
        assertEquals(ObservationType.SENSOR_ACCEL, sensorObservationTypeFor(Sensor.TYPE_ACCELEROMETER))
        assertEquals(ObservationType.SENSOR_GYRO, sensorObservationTypeFor(Sensor.TYPE_GYROSCOPE))
        assertEquals(ObservationType.SENSOR_MAGNETIC, sensorObservationTypeFor(Sensor.TYPE_MAGNETIC_FIELD))
        assertEquals(ObservationType.SENSOR_LINEAR_ACCEL, sensorObservationTypeFor(Sensor.TYPE_LINEAR_ACCELERATION))
        assertEquals(ObservationType.SENSOR_ROTATION, sensorObservationTypeFor(Sensor.TYPE_ROTATION_VECTOR))
        assertEquals(ObservationType.SENSOR_STEP, sensorObservationTypeFor(Sensor.TYPE_STEP_COUNTER))
        assertEquals(ObservationType.SENSOR_GENERIC, sensorObservationTypeFor(Int.MAX_VALUE))
    }

    @Test
    fun callbackCleanupUnregistersBeforeQuittingAndIsIdempotent() {
        val calls = mutableListOf<String>()
        val registration = SensorCallbackRegistration(
            unregister = { calls += "unregister" },
            quitSafely = { calls += "quitSafely" },
            awaitTermination = { calls += "join" }
        )

        registration.stop()
        registration.stop()

        assertEquals(listOf("unregister", "quitSafely", "join"), calls)
    }

    @Test
    fun callbackThreadIsSafelyQuitEvenWhenUnregisterThrows() {
        val calls = mutableListOf<String>()
        val failures = mutableListOf<Exception>()
        val registration = SensorCallbackRegistration(
            unregister = {
                calls += "unregister"
                throw IllegalStateException("simulated unregister failure")
            },
            quitSafely = { calls += "quitSafely" },
            awaitTermination = { calls += "join" }
        )

        registration.stop(failures::add)

        assertEquals(listOf("unregister", "quitSafely", "join"), calls)
        assertEquals(1, failures.size)
        assertTrue(failures.single().message!!.contains("simulated unregister failure"))
    }
}

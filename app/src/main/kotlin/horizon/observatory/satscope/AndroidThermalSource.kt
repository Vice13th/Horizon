package horizon.observatory.satscope

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import horizon.satscope.Conditions
import horizon.satscope.ThermalSource
import java.io.Closeable

@RequiresApi(29)
internal class AndroidThermalSource(context: Context) : ThermalSource, Closeable {
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    @Volatile private var status = runCatching { power?.currentThermalStatus }.getOrNull()
    private val listener = PowerManager.OnThermalStatusChangedListener { status = it }
    private val subscribed = runCatching { power?.addThermalStatusListener(listener) != null }.getOrDefault(false)
    private var forecast: Float? = null
    private var nextRead = 0L

    override fun read(): Conditions {
        val now = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= 30 && now >= nextRead) {
            forecast = runCatching { power?.getThermalHeadroom(10) }.getOrNull()
                ?.takeIf { it.isFinite() && it >= 0f }
            nextRead = now + 10_000
        }
        if (!subscribed) status = runCatching { power?.currentThermalStatus }.getOrNull()
        return Conditions(
            thermalStatus = status,
            headroom = forecast,
            batteryPercent = runCatching { battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
                .getOrNull()?.takeIf { it in 0..100 },
            charging = runCatching { battery?.isCharging == true }.getOrDefault(false),
        )
    }

    override fun close() {
        if (subscribed) runCatching { power?.removeThermalStatusListener(listener) }
    }
}

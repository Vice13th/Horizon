package horizon.observatory.satscope

import android.content.Context
import android.os.SystemClock
import androidx.annotation.RequiresApi
import horizon.observatory.core.time.TimestampEngine
import horizon.satscope.Channel
import horizon.satscope.Clock
import horizon.satscope.Conditions
import horizon.satscope.DspProfile
import horizon.satscope.Governor
import horizon.satscope.Mode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal data class MonitorState(
    val profile: DspProfile,
    val conditions: Conditions,
    val reason: String,
    val logError: Boolean,
)

/** Foreground preview only. No fabricated capture, transport or achieved-rate metrics. */
internal class GovernorMonitor(private val mode: Mode, locked: Int) {
    private var latest = Conditions()
    private val g = Governor(Clock { SystemClock.elapsedRealtimeNanos() }, { latest }, Channel(0, 6000), mode, locked)

    private val mutable = MutableStateFlow<MonitorState?>(null)
    val state = mutable.asStateFlow()

    @RequiresApi(29)
    suspend fun observe(context: Context, log: GovernorLog) = withContext(Dispatchers.IO) {
        AndroidThermalSource(context).use { sensor ->
            var logError = false
            while (currentCoroutineContext().isActive) {
                latest = sensor.read()
                val change = g.poll()
                mutable.value = MonitorState(g.profile, g.conditions, g.reason, logError)
                if (change != null) {
                    val entry = GovernorEntry(
                        utcMillis = TimestampEngine.elapsedNanosToUtcMillis(change.elapsedNanos),
                        elapsedNanos = change.elapsedNanos, mode = mode.name,
                        fromLevel = change.from, toLevel = change.profile.level,
                        triggerReason = change.reason, requestedHz = change.profile.rawHz,
                        achievedHz = change.achievedHz,
                    )
                    try {
                        log.record(entry)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        logError = true
                    }
                }
                delay(1000)
            }
        }
    }
}

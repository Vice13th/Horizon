package horizon.observatory.analysis.fusion

import android.content.Context

/**
 * Operator-controlled link between Horizon's immutable session-analysis pipeline and Fusion.
 *
 * Only the operator's desired connection intent is persisted. A process restart never silently
 * restores a healthy link: a previously connected intent is restored as DEGRADED and requires
 * an explicit reconnect before Fusion analysis can run again.
 */
enum class FusionConnectionState {
    FUSION_STANDALONE,
    FUSION_CONNECTED,
    FUSION_DISCONNECTED,
    FUSION_DEGRADED
}

data class FusionConnectionStatus(
    val state: FusionConnectionState,
    val detail: String
) {
    val analysisEnabled: Boolean
        get() = state == FusionConnectionState.FUSION_CONNECTED
}

/** Minimal persistence boundary so lifecycle and failure semantics remain JVM-testable. */
interface FusionConnectionPersistence {
    /** null means the operator has never configured a connection. */
    fun readConnectedIntent(): Boolean?

    /** Returns false when the requested state could not be durably committed. */
    fun writeConnectedIntent(connected: Boolean): Boolean
}

class FusionConnectionController(
    private val persistence: FusionConnectionPersistence,
    restoreOnInit: Boolean = true
) {
    private var status: FusionConnectionStatus = if (restoreOnInit) {
        restore()
    } else {
        degraded("Restoring saved Fusion connection state. Fusion analysis remains disabled until restoration completes.")
    }

    @Synchronized
    fun current(): FusionConnectionStatus = status

    /** Load saved intent on a background dispatcher; the app constructs this controller fail-closed. */
    @Synchronized
    fun restoreFromPersistence(): FusionConnectionStatus {
        status = restore()
        return status
    }

    /** Explicit operator action. A failed preference write must never enable analysis. */
    @Synchronized
    fun connect(): FusionConnectionStatus {
        status = try {
            if (persistence.writeConnectedIntent(true)) {
                FusionConnectionStatus(
                    FusionConnectionState.FUSION_CONNECTED,
                    "Fusion is connected to Horizon's shared session-analysis pipeline. Analysis runs only while Fusion Lab is visible."
                )
            } else {
                degraded("Connection intent could not be saved; Fusion analysis remains disabled.")
            }
        } catch (failure: Exception) {
            degraded("Connection intent could not be saved (${failure.javaClass.simpleName}); Fusion analysis remains disabled.")
        }
        return status
    }

    /** Immediately disables analysis in the caller before disk persistence is dispatched. */
    @Synchronized
    fun beginDisconnect(): FusionConnectionStatus {
        status = FusionConnectionStatus(
            FusionConnectionState.FUSION_DISCONNECTED,
            "Disconnect requested. Fusion analysis is disabled immediately while the preference is saved."
        )
        return status
    }

    /** Persist the disconnect intent after beginDisconnect has already failed closed. */
    @Synchronized
    fun persistDisconnectIntent(): FusionConnectionStatus {
        status = try {
            if (persistence.writeConnectedIntent(false)) {
                FusionConnectionStatus(
                    FusionConnectionState.FUSION_DISCONNECTED,
                    "Fusion is disconnected. Horizon analysis, acquisition and persistence continue independently."
                )
            } else {
                degraded("Fusion was disabled for this process, but the disconnected intent could not be saved.")
            }
        } catch (failure: Exception) {
            degraded("Fusion was disabled for this process, but preference storage failed (${failure.javaClass.simpleName}).")
        }
        return status
    }

    /** Synchronous convenience for deterministic callers and unit tests. */
    @Synchronized
    fun disconnect(): FusionConnectionStatus {
        beginDisconnect()
        return persistDisconnectIntent()
    }

    /** A failure in the active shared analysis path disables Fusion until an explicit reconnect. */
    @Synchronized
    fun markDegraded(reason: String): FusionConnectionStatus {
        if (status.state == FusionConnectionState.FUSION_CONNECTED) {
            status = degraded(reason.ifBlank { "The Fusion connection requires operator recovery." })
        }
        return status
    }

    private fun restore(): FusionConnectionStatus = try {
        when (persistence.readConnectedIntent()) {
            null -> FusionConnectionStatus(
                FusionConnectionState.FUSION_STANDALONE,
                "Fusion is standalone and has not been connected by the operator."
            )
            false -> FusionConnectionStatus(
                FusionConnectionState.FUSION_DISCONNECTED,
                "Fusion was explicitly disconnected. Horizon continues independently."
            )
            true -> degraded(
                "A prior Fusion connection was interrupted by process restart. Reconnect explicitly to resume analysis."
            )
        }
    } catch (failure: Exception) {
        degraded("Saved Fusion connection state could not be read (${failure.javaClass.simpleName}); reconnect explicitly.")
    }

    private fun degraded(detail: String) =
        FusionConnectionStatus(FusionConnectionState.FUSION_DEGRADED, detail)

    companion object {
        const val PREFERENCES_NAME = "horizon_fusion_connection"
        const val KEY_CONNECTED_INTENT = "fusion_connected_intent"
    }
}

/** App-private preference adapter; commit() makes persistence success observable to the controller. */
class SharedPreferencesFusionConnectionPersistence(
    private val context: Context
) : FusionConnectionPersistence {
    private val preferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        context.getSharedPreferences(FusionConnectionController.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    override fun readConnectedIntent(): Boolean? {
        if (!preferences.contains(FusionConnectionController.KEY_CONNECTED_INTENT)) return null
        return preferences.getBoolean(FusionConnectionController.KEY_CONNECTED_INTENT, false)
    }

    override fun writeConnectedIntent(connected: Boolean): Boolean =
        preferences.edit()
            .putBoolean(FusionConnectionController.KEY_CONNECTED_INTENT, connected)
            .commit()
}

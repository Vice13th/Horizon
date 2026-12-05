package horizon.observatory.acquisition.service

/**
 * Pure routing policy for started-service commands. Recovery-only work must never
 * fall through to the observation-start path, including a sticky null-intent restart.
 */
internal object ObservatoryServiceStartPolicy {
    enum class Disposition {
        START_OBSERVING,
        RECOVER_ONLY,
        PASS_THROUGH,
        IGNORE
    }

    fun decide(
        action: String?,
        recoveryOnlyPending: Boolean,
        continuityEnabled: Boolean,
        sessionActive: Boolean,
        startPending: Boolean
    ): Disposition {
        val recoveryRequested =
            action == ObservatoryService.ACTION_RECOVER_STALE_SESSIONS ||
                (action == null && recoveryOnlyPending)

        if (recoveryRequested) {
            return if (sessionActive || startPending) Disposition.IGNORE else Disposition.RECOVER_ONLY
        }

        if (recoveryOnlyPending) return Disposition.IGNORE

        return when (action) {
            ObservatoryService.ACTION_START -> Disposition.START_OBSERVING
            null -> if (continuityEnabled) Disposition.START_OBSERVING else Disposition.IGNORE
            else -> Disposition.PASS_THROUGH
        }
    }
}

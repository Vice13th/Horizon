package horizon.observatory.acquisition.gnss

/**
 * Policy/state labels for best-effort Android GNSS provider commands.
 * A command invocation is not evidence that PSDS/A-GPS data was downloaded or used.
 */
enum class AssistedDataRequestKind(val androidCommand: String) {
    PSDS_INJECTION("force_psds_injection"),
    TIME_INJECTION("force_time_injection")
}

enum class AssistedDataRequestStatus {
    NOT_REQUESTED,
    REQUEST_ATTEMPTED_UNVERIFIED,
    PROVIDER_UNAVAILABLE,
    PERMISSION_DENIED,
    PROVIDER_DISABLED,
    COMMAND_EXCEPTION,
    COOLDOWN_ACTIVE,
    POLICY_STORAGE_FAILED
}

data class AssistedDataRequestResult(
    val kind: AssistedDataRequestKind,
    val status: AssistedDataRequestStatus,
    val attemptedAtUtcMs: Long,
    val providerReturnValue: Boolean? = null,
    val detail: String,
    val lastProviderAttemptUtcMs: Long? = null
) {
    val outcomeVerified: Boolean get() = false
}

/** Pure request-rate policy. Automatic requests require explicit opt-in and a user-started recording; no periodic work is scheduled. */
object AssistedDataRequestPolicy {
    const val REQUEST_COOLDOWN_MS = 30L * 60L * 1000L

    /**
     * Returns null when a request is allowed, a positive remaining duration while cooling
     * down, or Long.MAX_VALUE when wall time regressed. A clock regression fails closed.
     */
    fun cooldownRemainingMs(nowUtcMs: Long, lastAttemptUtcMs: Long?): Long? {
        if (lastAttemptUtcMs == null) return null
        if (nowUtcMs < lastAttemptUtcMs) return Long.MAX_VALUE
        val remaining = REQUEST_COOLDOWN_MS - (nowUtcMs - lastAttemptUtcMs)
        return remaining.takeIf { it > 0L }
    }

    fun mayAutoRequest(
        enabledByUser: Boolean,
        isUserInitiatedRecordingStart: Boolean,
        alreadyAttemptedForSession: Boolean,
        nowUtcMs: Long,
        lastAttemptUtcMs: Long?
    ): Boolean {
        if (!enabledByUser || !isUserInitiatedRecordingStart || alreadyAttemptedForSession) return false
        return cooldownRemainingMs(nowUtcMs, lastAttemptUtcMs) == null
    }
}

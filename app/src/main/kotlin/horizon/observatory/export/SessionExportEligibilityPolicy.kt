package horizon.observatory.export

object SessionExportEligibilityPolicy {
    /**
     * Only terminal lifecycle states are stable export snapshots.
     * Unknown, READY, IDLE, active and stopping states must fail closed.
     */
    fun canExportArchive(lifecycleState: String?): Boolean =
        lifecycleState?.trim()?.uppercase() in TERMINAL_EXPORT_STATES

    fun canExportFusionPackage(lifecycleState: String?, observationCount: Int): Boolean =
        observationCount > 0 && canExportArchive(lifecycleState)

    private val TERMINAL_EXPORT_STATES = setOf("COMPLETED", "CRASH_CLOSED")
}

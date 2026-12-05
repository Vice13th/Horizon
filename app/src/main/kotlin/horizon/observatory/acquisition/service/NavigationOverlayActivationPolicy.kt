package horizon.observatory.acquisition.service

/** Pure gate for restoring an explicitly requested status overlay after service/session recreation. */
internal object NavigationOverlayActivationPolicy {
    fun shouldRestore(
        requested: Boolean,
        continuityEnabled: Boolean,
        sessionActive: Boolean,
        overlayPermissionGranted: Boolean
    ): Boolean = requested && continuityEnabled && sessionActive && overlayPermissionGranted
}

package horizon.observatory.ui

internal object PanelTiltPolicy {
    fun resolveMaxTiltDeg(requestedMaxTiltDeg: Float, enabled: Boolean): Float =
        if (enabled && requestedMaxTiltDeg.isFinite() && requestedMaxTiltDeg > 0f) {
            requestedMaxTiltDeg
        } else {
            0f
        }
}

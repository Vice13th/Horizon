package horizon.observatory.ui

/** Presentation-only sky-dome camera rotation. Observed bearings/elevations are never modified. */
object SkyDomeRotationPolicy {
    const val NORMAL_RADIANS_PER_SECOND = 0.18f

    fun reducedMotionEnabled(animatorDurationScale: Float): Boolean =
        !animatorDurationScale.isFinite() || animatorDurationScale <= 0f

    fun shouldAutoRotate(reducedMotionEnabled: Boolean): Boolean = !reducedMotionEnabled

    fun deltaRadians(frameDeltaNanos: Long): Float {
        require(frameDeltaNanos >= 0L) { "Frame delta cannot be negative" }
        return frameDeltaNanos / 1_000_000_000f * NORMAL_RADIANS_PER_SECOND
    }
}

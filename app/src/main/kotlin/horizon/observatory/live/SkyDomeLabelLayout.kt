package horizon.observatory.live

data class SkyDomeLabelCandidate(
    val key: String,
    val label: String,
    val centerX: Float,
    val centerY: Float,
    val markerRadiusPx: Float,
    val usedInFix: Boolean
)

data class SkyDomeLabelBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun overlaps(other: SkyDomeLabelBounds, paddingPx: Float = 0f): Boolean =
        left < other.right + paddingPx && right + paddingPx > other.left &&
            top < other.bottom + paddingPx && bottom + paddingPx > other.top
}

enum class SkyDomeLabelAlignment { LEFT, CENTER, RIGHT }

data class SkyDomeLabelPlacement(
    val key: String,
    val label: String,
    val visible: Boolean,
    val textX: Float,
    val baselineY: Float,
    val alignment: SkyDomeLabelAlignment,
    val bounds: SkyDomeLabelBounds?
)

/** Deterministic collision-aware labels; satellite markers and source data are never filtered. */
object SkyDomeLabelLayout {
    fun arrange(
        candidates: List<SkyDomeLabelCandidate>,
        widthPx: Float,
        heightPx: Float,
        textSizePx: Float = 22f,
        spacingPx: Float = 6f
    ): List<SkyDomeLabelPlacement> {
        val output = candidates.map { hidden(it) }.toMutableList()
        if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 0f || heightPx <= 0f ||
            !textSizePx.isFinite() || textSizePx <= 0f || !spacingPx.isFinite() || spacingPx < 0f
        ) return output

        val placed = mutableListOf<SkyDomeLabelBounds>()
        val textHeight = textSizePx * 1.25f
        val baselineOffset = textSizePx * 0.96f
        val collisionPadding = 3f
        val order = candidates.indices.sortedWith(
            compareByDescending<Int> { candidates[it].usedInFix }
                .thenBy { candidates[it].key }
                .thenBy { candidates[it].label }
                .thenBy { candidates[it].centerY }
                .thenBy { candidates[it].centerX }
        )

        order.forEach { index ->
            val candidate = candidates[index]
            if (candidate.key.isBlank() || candidate.label.isBlank() ||
                !candidate.centerX.isFinite() || !candidate.centerY.isFinite() ||
                !candidate.markerRadiusPx.isFinite() || candidate.markerRadiusPx < 0f
            ) return@forEach

            // MONOSPACE labels are measured conservatively so the estimated box safely contains
            // the rendered glyphs on Android without requiring platform text APIs in JVM tests.
            val textWidth = candidate.label.length * textSizePx * 0.66f
            val middleTop = candidate.centerY - textHeight / 2f
            val middleLeft = candidate.centerX - textWidth / 2f
            val radiusAndGap = candidate.markerRadiusPx + spacingPx
            val options = listOf(
                SkyDomeLabelBounds(
                    candidate.centerX + radiusAndGap,
                    middleTop,
                    candidate.centerX + radiusAndGap + textWidth,
                    middleTop + textHeight
                ) to SkyDomeLabelAlignment.LEFT,
                SkyDomeLabelBounds(
                    candidate.centerX - radiusAndGap - textWidth,
                    middleTop,
                    candidate.centerX - radiusAndGap,
                    middleTop + textHeight
                ) to SkyDomeLabelAlignment.RIGHT,
                SkyDomeLabelBounds(
                    middleLeft,
                    candidate.centerY - radiusAndGap - textHeight,
                    middleLeft + textWidth,
                    candidate.centerY - radiusAndGap
                ) to SkyDomeLabelAlignment.CENTER,
                SkyDomeLabelBounds(
                    middleLeft,
                    candidate.centerY + radiusAndGap,
                    middleLeft + textWidth,
                    candidate.centerY + radiusAndGap + textHeight
                ) to SkyDomeLabelAlignment.CENTER
            )

            val option = options.firstOrNull { (bounds, _) ->
                bounds.left >= 0f && bounds.top >= 0f &&
                    bounds.right <= widthPx && bounds.bottom <= heightPx &&
                    placed.none { bounds.overlaps(it, collisionPadding) }
            } ?: return@forEach

            val (bounds, alignment) = option
            placed += bounds
            val textX = when (alignment) {
                SkyDomeLabelAlignment.LEFT -> bounds.left
                SkyDomeLabelAlignment.CENTER -> (bounds.left + bounds.right) / 2f
                SkyDomeLabelAlignment.RIGHT -> bounds.right
            }
            output[index] = SkyDomeLabelPlacement(
                key = candidate.key,
                label = candidate.label,
                visible = true,
                textX = textX,
                baselineY = bounds.top + baselineOffset,
                alignment = alignment,
                bounds = bounds
            )
        }

        return output
    }

    private fun hidden(candidate: SkyDomeLabelCandidate) = SkyDomeLabelPlacement(
        key = candidate.key,
        label = candidate.label,
        visible = false,
        textX = candidate.centerX,
        baselineY = candidate.centerY,
        alignment = SkyDomeLabelAlignment.LEFT,
        bounds = null
    )
}

package horizon.observatory.domain.coordinate

/**
 * Explicit receiver-context coordinate. It is never a GNSS fix and has no accuracy unless supplied
 * independently by an observed fix. This small parser is intentionally platform-independent.
 */
data class CoordinatePayload(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val altitudeM: Double? = null
) {
    fun toShareText(): String = buildString {
        append(latitudeDeg.toString())
        append(", ")
        append(longitudeDeg.toString())
        altitudeM?.let {
            append(", ")
            append(it.toString())
            append(" m")
        }
    }

    companion object {
        fun parse(text: String): CoordinatePayload? {
            val normalized = text.trim()
                .removePrefix("geo:")
                .substringBefore('?')
                .trim()
                .replace(Regex("(?i)\\s*m$"), "")
            val parts = normalized.split(',', ';', ' ', '\n', '\t')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (parts.size !in 2..3) return null

            val latitude = parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 }
                ?: return null
            val longitude = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 }
                ?: return null
            val altitude = if (parts.size == 3) {
                parts[2].removeSuffix("m").trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                    ?: return null
            } else null

            return CoordinatePayload(latitude, longitude, altitude)
        }
    }
}

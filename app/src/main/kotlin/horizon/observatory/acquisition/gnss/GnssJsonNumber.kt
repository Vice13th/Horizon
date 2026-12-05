package horizon.observatory.acquisition.gnss

import org.json.JSONObject

/**
 * Stores finite numeric observations as JSON numbers and non-finite or absent values as JSON null.
 * Android vendor GNSS/location fields are not assumed finite; JSONObject rejects NaN and infinities.
 */
internal fun JSONObject.putFiniteNumber(key: String, value: Double?): JSONObject =
    put(key, value?.takeIf { it.isFinite() } ?: JSONObject.NULL)

package horizon.observatory.acquisition.gnss

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class GnssJsonNumberTest {
    @Test
    fun finiteDoubleIsPreserved() {
        val json = JSONObject()

        val returned = json.putFiniteNumber("value", -123.456)

        assertSame(json, returned)
        assertEquals(-123.456, json.getDouble("value"), 0.0)
    }

    @Test
    fun nonFiniteDoublesBecomeJsonNull() {
        val json = JSONObject()
            .putFiniteNumber("nan", Double.NaN)
            .putFiniteNumber("positiveInfinity", Double.POSITIVE_INFINITY)
            .putFiniteNumber("negativeInfinity", Double.NEGATIVE_INFINITY)

        assertEquals(JSONObject.NULL, json.get("nan"))
        assertEquals(JSONObject.NULL, json.get("positiveInfinity"))
        assertEquals(JSONObject.NULL, json.get("negativeInfinity"))
    }

    @Test
    fun absentOptionalNumberRemainsJsonNull() {
        val json = JSONObject().putFiniteNumber("optional", null)

        assertEquals(JSONObject.NULL, json.get("optional"))
    }
}

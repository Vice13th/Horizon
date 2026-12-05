package horizon.observatory.domain.coordinate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class CoordinatePayloadTest {
    @Test fun parsesLatitudeLongitudePair() {
        assertEquals(CoordinatePayload(50.0, 8.0), CoordinatePayload.parse("50.0, 8.0"))
    }

    @Test fun parsesGeoUriAndOptionalAltitude() {
        assertEquals(CoordinatePayload(50.0, 8.0, 123.5), CoordinatePayload.parse("geo:50.0,8.0,123.5"))
    }

    @Test fun rejectsOutOfRangeAndNonFiniteCoordinates() {
        assertNull(CoordinatePayload.parse("91, 8"))
        assertNull(CoordinatePayload.parse("50, 181"))
        assertNull(CoordinatePayload.parse("NaN, 8"))
        assertNull(CoordinatePayload.parse("Infinity, 8"))
    }

    @Test fun rejectsMissingOrMalformedFields() {
        assertNull(CoordinatePayload.parse(""))
        assertNull(CoordinatePayload.parse("50"))
        assertNull(CoordinatePayload.parse("50, 8, nope"))
        assertNull(CoordinatePayload.parse("50, 8, 2, 3"))
    }

    @Test fun shareTextRoundTripsWithoutInventingAccuracy() {
        val original = CoordinatePayload(50.0, 8.0, 123.5)
        val parsed = CoordinatePayload.parse(original.toShareText())
        assertNotNull(parsed)
        assertEquals(original, parsed)
    }
}

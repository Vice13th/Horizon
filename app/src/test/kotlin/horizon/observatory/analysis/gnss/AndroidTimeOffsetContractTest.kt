package horizon.observatory.analysis.gnss

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

/** Independent integer/decimal oracle: Android GnssMeasurement measurement time = TimeNanos + TimeOffsetNanos. */
class AndroidTimeOffsetContractTest {
    @Test fun signedFractionalOffsetsAgainstDecimalEpochOracle() {
        val week=GpsPseudorangeDeriver.GPS_WEEK_NANOS
        val bias=-2000L*week
        val rx=123456789012345L
        val tx=rx-80000000L
        for (offset in listOf(-123.75,-.125,0.0,.125,123.75)) {
            val expected=BigDecimal.valueOf(rx).subtract(BigDecimal.valueOf(bias))
                .subtract(BigDecimal.valueOf(2000L).multiply(BigDecimal.valueOf(week)))
                .add(BigDecimal.valueOf(offset)).subtract(BigDecimal("12.375"))
                .subtract(BigDecimal.valueOf(tx)).movePointLeft(9).toDouble()
            val actual=GpsPseudorangeDeriver.calculateTiming(rx,bias,12.375,offset,tx)!!
            assertEquals(expected,actual.travelTimeSeconds,2e-17)
        }
    }
}

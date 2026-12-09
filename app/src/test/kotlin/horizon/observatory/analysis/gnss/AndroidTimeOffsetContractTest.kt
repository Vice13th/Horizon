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
    @Test fun publicPixel10NonzeroOffsetsMatchDecimalContractAndRejectSignMutation() {
        val c=299792458.0
        val week=GpsPseudorangeDeriver.GPS_WEEK_NANOS
        val file=checkNotNull(javaClass.getResourceAsStream("/gnss/pixel10_gps_timing.csv"))
        val rows=file.bufferedReader().use { it.readLines().drop(1) }
        assertEquals(117,rows.size)
        var minMutationMeters=Double.POSITIVE_INFINITY
        var maxMutationMeters=0.0
        for(line in rows) {
            val (rxS,biasS,fractionS,offsetS,txS)=line.split(",")
            val rx=rxS.toLong();val bias=biasS.toLong()
            val fraction=fractionS.toDouble();val offset=offsetS.toDouble();val tx=txS.toLong()
            val base=BigDecimal(rxS).subtract(BigDecimal(biasS))
                .subtract(BigDecimal.valueOf(Math.floorDiv(-bias,week)).multiply(BigDecimal.valueOf(week)))
                .subtract(BigDecimal(txS)).subtract(BigDecimal(fractionS))
            val expected=base.add(BigDecimal(offsetS)).movePointLeft(9).toDouble()
            val actual=checkNotNull(GpsPseudorangeDeriver.calculateTiming(rx,bias,fraction,offset,tx))
            val mutated=checkNotNull(GpsPseudorangeDeriver.calculateTiming(rx,bias,fraction,-offset,tx))
            assertEquals(expected,actual.travelTimeSeconds,2e-16)
            assertEquals(base.subtract(BigDecimal(offsetS)).movePointLeft(9).toDouble(),mutated.travelTimeSeconds,2e-16)
            val delta=kotlin.math.abs(actual.travelTimeSeconds-mutated.travelTimeSeconds)*c
            minMutationMeters=minOf(minMutationMeters,delta);maxMutationMeters=maxOf(maxMutationMeters,delta)
        }
        // Public measurements exercise nonzero arithmetic; a common epoch offset is
        // confounded with receiver clock bias, so this is not physical sign calibration.
        assertTrue(minMutationMeters>250.0)
        assertTrue(maxMutationMeters>1798.0)
    }
}

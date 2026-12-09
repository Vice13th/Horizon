package horizon.observatory.analysis.gnss

import org.junit.Assert.*
import org.junit.Test

class GalileoSatellitePropagatorTest {
    private val e=GalileoCedCandidate("synthetic",12,5,0,1,
        GalileoCedWord.W1(5,100000,.3,.01,5440.0),
        GalileoCedWord.W2(5,1.2,.97,.7,1e-10),
        GalileoCedWord.W3(5,-8e-9,0.0,-3e-6,2e-6,-40.0,20.0,1),
        GalileoCedWord.W4(5,12,-2e-7,1e-7,100020,2e-4,-3e-12,4e-18))
    @Test fun matchesIndependentWolframHighPrecisionOracle() {
        val s=GalileoSatellitePropagator.propagate(e,100600.0)!!
        assertEquals(11475021.18976466,s.xMeters,1e-5)
        assertEquals(16494474.372005266,s.yMeters,1e-5)
        assertEquals(21350335.78170577,s.zMeters,1e-5)
        assertEquals(0.00019998933927290672,s.clockBiasSeconds,1e-15)
    }
    @Test fun rejectsStaleNonfiniteAndIncoherentInputs() {
        assertNull(GalileoSatellitePropagator.propagate(e,107201.0))
        assertNull(GalileoSatellitePropagator.propagate(e,704800.0))
        assertNull(GalileoSatellitePropagator.propagate(e,Double.NaN))
        assertNull(GalileoSatellitePropagator.propagate(e.copy(w4=e.w4.copy(svid=11)),100600.0))
    }
    @Test fun handlesExplicitReferenceWeekBoundaryAndSeparateToc() {
        val edge=e.copy(w1=e.w1.copy(toeSeconds=604740),w4=e.w4.copy(tocSeconds=0))
        assertNotNull(GalileoSatellitePropagator.propagate(edge,604810.0))
        assertNull(GalileoSatellitePropagator.propagate(edge,10.0))
    }
}

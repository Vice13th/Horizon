import json
import unittest
from audit_coasting import audit, NS
from evaluate_coasting_reference import evaluate

class TimingTests(unittest.TestCase):
    def test_delivery(self):
        def row(callback=None, collector=None, lock=None):
            data=dict(callbackElapsedRealtimeNanos=callback,collectorElapsedRealtimeNanos=collector,
                      writerLockElapsedRealtimeNanos=lock)
            return ("a",1,NS,7*NS,"GNSS_FIX",json.dumps(data))
        r=audit([row(),row(7*NS),row(2*NS,3*NS,5*NS),row(8*NS),row(2*NS,5*NS,4*NS)])
        c=r["counts"]
        self.assertEqual((2,1,2,1),(c["late_origin_unknown"],c["late_before_callback"],
                         c["late_threshold_crossed_in_app"],c["invalid_writer_timing"]))
        for name,value in [("callback_to_collector_s",1),("collector_to_lock_s",2),("lock_to_ingress_s",2)]:
            self.assertEqual(r["metrics"][name]["p95"],value)

    ref=dict(sessionId="a",phoneElapsedNs=NS,latitudeDeg=0,longitudeDeg=-179.999)
    def event(self,key="a"):
        estimate=dict(fixKind="SHORT_HORIZON_ESTIMATE",timestampMonotonicNs=NS+1,
                      latitudeDeg=0,longitudeDeg=179.999)
        return key,json.dumps(dict(event="RESILIENCE_UPDATE",details=dict(estimate=estimate)))

    def test_dateline_and_no_reuse(self):
        val=evaluate([self.event(),self.event(),self.event("b")],[self.ref],1)
        self.assertEqual((1,2),(val["matched"],val["unmatched"]))
        self.assertAlmostEqual(val["rmse_m"],222.39,places=2)

    def test_reject_wrong_session_duplicate_and_skew(self):
        for events,refs,tol in [([self.event("b")],[self.ref],1),([self.event()],[self.ref]*2,1),
                                ([self.event()],[self.ref],0)]:
            with self.assertRaises(ValueError):
                evaluate(events,refs,tol)

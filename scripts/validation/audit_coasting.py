"""Aggregate timing diagnostics for a local, consistent Horizon debug DB snapshot.

Run with Python 3.10+ and a private copy (include any WAL). Do not commit the DB.
Per-session clock comparisons only. A nearby GNSS fix is not ground truth.
"""
import argparse
import bisect
import collections
import contextlib
import itertools
import json
import math
import sqlite3
import statistics
from pathlib import Path


NS = 1_000_000_000
QUERY = """
SELECT sessionId, sequenceNumber, monotonicTimestampNs, ingestionMonotonicTimestampNs,
       type, rawPayloadJson
FROM observations
WHERE type = 'GNSS_FIX' OR (type = 'SYSTEM_EVENT' AND provider = 'HorizonResilienceRuntime')
ORDER BY sessionId, sequenceNumber
"""


def distance(a, b):
    lat1, lon1 = map(math.radians, a)
    lat2, lon2 = map(math.radians, b)
    h = (math.sin((lat2 - lat1) / 2) ** 2 +
         math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2)
    return 12_742_017.6 * math.asin(math.sqrt(min(1.0, h)))


def numeric(value):
    return type(value) in (float, int) and math.isfinite(value)


def coordinate(lat, lon):
    return numeric(lat) and numeric(lon) and abs(lat) <= 90 and abs(lon) <= 180


def audit(rows):
    counts = collections.Counter()
    metrics = collections.defaultdict(list)
    for _, session in itertools.groupby(rows, key=lambda row: row[0]):
        estimates, fixes = [], []
        anchor = 0
        for _, seq, t, arrival, kind, raw in session:
            payload = json.loads(raw)
            if kind == "GNSS_FIX":
                counts["fixes"] += 1
                if not (isinstance(t, int) and t > 0 and isinstance(arrival, int)):
                    counts["missing_clock"] += 1
                    continue
                callback = payload.get("callbackElapsedRealtimeNanos")
                if arrival < t:
                    counts["negative_ingress_delay"] += 1
                else:
                    metrics["fix_to_ingress_s"].append((arrival - t) / NS)
                valid_callback = type(callback) is int and t <= callback <= arrival
                if valid_callback:
                    metrics["fix_to_callback_s"].append((callback - t) / NS)
                    metrics["callback_to_ingress_s"].append((arrival - callback) / NS)
                    collector = payload.get("collectorElapsedRealtimeNanos")
                    lock = payload.get("writerLockElapsedRealtimeNanos")
                    if type(collector) is int and type(lock) is int and callback <= collector <= lock <= arrival:
                        metrics["callback_to_collector_s"].append((collector - callback) / NS)
                        metrics["collector_to_lock_s"].append((lock - collector) / NS)
                        metrics["lock_to_ingress_s"].append((arrival - lock) / NS)
                    elif collector is not None or lock is not None:
                        counts["invalid_writer_timing"] += 1
                else:
                    counts["missing_callback" if callback is None else "invalid_callback"] += 1
                if arrival - t > 5 * NS:
                    counts["over_5s_at_ingress"] += 1
                    if not valid_callback:
                        counts["late_origin_unknown"] += 1
                    elif callback - t > 5 * NS:
                        counts["late_before_callback"] += 1
                    else:
                        counts["late_threshold_crossed_in_app"] += 1
                pos = (payload.get("latitude"), payload.get("longitude"))
                acc = payload.get("accuracyMeters")
                if (payload.get("isMock") is not False or payload.get("provider") not in ("gps", "gnss")
                        or not coordinate(*pos) or not numeric(acc) or acc < 0):
                    counts["unconfirmed_fix"] += 1
                    continue
                fixes.append((t, seq, pos))
                if -NS <= arrival - t <= 5 * NS and t > anchor:
                    anchor = t
                continue
            if payload.get("event") != "RESILIENCE_UPDATE":
                continue
            counts["updates"] += 1
            d = payload["details"]
            if d.get("navigationState") == "FULL_GNSS" and not anchor:
                counts["full_before_first_admitted_fix"] += 1
            if d.get("navigationState") == "COASTING_ESTIMATE":
                counts["coasting_state"] += 1
            if d.get("coastingRejection"):
                counts["rejections"] += 1
                if d["coastingRejection"] == "MAX_AGE_EXCEEDED":
                    counts["age_rejections"] += 1
            e = d.get("estimate")
            if not isinstance(e, dict) or e.get("fixKind") != "SHORT_HORIZON_ESTIMATE":
                continue
            counts["estimates"] += 1
            ts = e["timestampMonotonicNs"]
            base = e.get("anchorTimestampMonotonicNs", anchor)
            uncertainty = e["horizontalUncertaintyM"]
            if base:
                metrics["anchor_age_s"].append((ts - base) / NS)
                if not 5 * NS < ts - base <= 20 * NS:
                    counts["outside_default_age"] += 1
            else:
                counts["missing_anchor"] += 1
            if not numeric(uncertainty) or not 0 <= uncertainty <= 150:
                counts["outside_default_uncertainty"] += 1
            else:
                metrics["reported_uncertainty_m"].append(uncertainty)
            estimates.append((ts, seq, (e["latitudeDeg"], e["longitudeDeg"])))
        if estimates:
            counts["sessions_with_estimates"] += 1
        fixes.sort()
        for ts, seq, pos in estimates:
            idx = bisect.bisect_left(fixes, (ts,))
            if not fixes:
                continue
            t, fix_seq, observed = min(fixes[max(idx - 1, 0):idx + 1], key=lambda f: abs(f[0] - ts))
            if abs(t - ts) <= NS // 2 and fix_seq > seq:
                counts["nearby_later_recorded_fix"] += 1
                metrics["nearby_separation_m"].append(distance(pos, observed))
    summary = {k: dict(n=len(v), minimum=min(v), median=statistics.median(v), p95=sorted(v)[math.ceil(.95*len(v))-1], maximum=max(v))
               for k, v in metrics.items() if v}
    return dict(counts=dict(counts), metrics=summary)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    args = parser.parse_args()
    with contextlib.closing(sqlite3.connect(args.snapshot.resolve().as_uri() + "?mode=ro", uri=True)) as db:
        db.execute("PRAGMA query_only=ON")
        db.execute("BEGIN")
        if db.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("Inconsistent database snapshot")
        print(json.dumps(audit(db.execute(QUERY)), indent=2, allow_nan=False))


if __name__ == "__main__":
    main()

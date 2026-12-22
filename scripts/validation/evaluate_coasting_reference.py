"""Evaluate short-horizon estimates against a private synchronized reference CSV.
Input must be aligned to phone elapsed realtime within the same session and boot.
Never infer alignment from wall time. One reference point per matched estimate.
"""
import argparse
import bisect
import csv
import json
import math
import sqlite3
from collections import defaultdict
from contextlib import closing
from pathlib import Path
from statistics import median
from audit_coasting import coordinate, distance

def evaluate(events, reference, tolerance_ns):
    if not 0 <= tolerance_ns <= 500_000_000:
        raise ValueError("invalid match tolerance")
    positions = defaultdict(dict)
    for row in reference:
        key = row["sessionId"]
        t = int(row["phoneElapsedNs"])
        pos = float(row["latitudeDeg"]), float(row["longitudeDeg"])
        if not key or t <= 0 or t in positions[key] or not coordinate(*pos):
            raise ValueError("invalid or duplicate reference")
        positions[key][t] = pos
    axes = {key: sorted(points) for key, points in positions.items()}
    errors, offsets, used = [], [], set()
    total = 0
    for key, raw in events:
        event = json.loads(raw)
        if event.get("event") != "RESILIENCE_UPDATE":
            continue
        est = event["details"].get("estimate")
        if not est or est.get("fixKind") != "SHORT_HORIZON_ESTIMATE":
            continue
        total += 1
        t = est["timestampMonotonicNs"]
        pos = est["latitudeDeg"], est["longitudeDeg"]
        if type(t) is not int or t <= 0 or not coordinate(*pos):
            raise ValueError("invalid estimate")
        axis = axes.get(key, [])
        i = bisect.bisect_left(axis, t)
        if not axis:
            continue
        nearest = min(axis[max(0, i-1):i+1], key=lambda x: abs(t-x))
        if abs(nearest-t) > tolerance_ns or (key, nearest) in used:
            continue
        used.add((key, nearest))
        errors.append(distance(pos, positions[key][nearest]))
        offsets.append(abs(t-nearest)/1e6)
    if not errors:
        raise ValueError("no aligned reference pairs")
    return dict(estimates=total, matched=len(errors), unmatched=total-len(errors),
                max_offset_ms=max(offsets), median_m=median(errors),
                p95_m=sorted(errors)[math.ceil(.95*len(errors))-1],
                rmse_m=math.sqrt(sum(x*x for x in errors)/len(errors)), max_m=max(errors))

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("reference", type=Path)
    parser.add_argument("--tolerance-ms", type=int, required=True)
    args = parser.parse_args()
    with closing(sqlite3.connect(args.snapshot.resolve().as_uri()+"?mode=ro", uri=True)) as db:
        db.execute("BEGIN")
        if db.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("inconsistent snapshot")
        rows = db.execute("SELECT sessionId,rawPayloadJson FROM observations WHERE type='SYSTEM_EVENT' AND provider='HorizonResilienceRuntime' ORDER BY sessionId,sequenceNumber")
        with args.reference.open(encoding="utf-8-sig", newline="") as src:
            print(json.dumps(evaluate(rows, csv.DictReader(src), args.tolerance_ms*1000000), allow_nan=False))

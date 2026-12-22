# Local telemetry panels

The Sensors, Cellular, and Timeline screens include compact summaries derived
only from the current persisted observation window. These panels are bounded by
the screen's existing row limits and do not start collection or perform network
requests.

- **Sensors** groups recorded SensorManager samples by observation type, shows
  the latest recorded value vector and monotonic timestamp age, and reports
  timestamp coverage. Missing values or timestamps remain `UNAVAILABLE`.
- **Cellular** summarizes observed technology counts, serving-marked rows,
  acquisition trigger, recorded source freshness/age, and available RSRP,
  RSRQ, and SINR fields. These are modem-reported measurements, not diagnoses.
- **Timeline** reports source/type counts and monotonic timestamp coverage for
  the displayed bounded timeline. Its age is a timestamp delta, not a freshness
  or health judgment.

Counts describe the supplied window only. Missing data is not treated as a
zero, and none of these summaries makes a causal, integrity, or sensor-health
claim.

# Public Galileo orbit and clock screening ? reproducible replay

This is a historical external-data comparison, not a fully aligned SISRE or release qualification. No phone data are used or exported by this script.

Inputs (download outside the repository, using the following exact names):
- broadcast.rnx.gz: https://igs.bkg.bund.de/root_ftp/IGS/BRDC/2023/049/BRDC00IGS_R_20230490000_01D_MN.rnx.gz
- precise.sp3: https://raw.githubusercontent.com/giorgiopicanco/OASIS/main/INPUT/GFZ0MGXRAP_20230490000_01D_05M_ORB.SP3

SHA-256 hashes are pinned in compare.py and residual_summary.json. The GFZ file is a public mirror, not independently authenticated against the original archive (archive requests returned 404 or TLS timeout). Do not silently substitute another product.

Run from repository root with Python 3, Java 17 and the existing Gradle dependency cache (Kotlin 2.4.0):
    python scripts/validation/galileo/compare.py --repo . --data PATH_TO_INPUTS

The runner compiles the actual Kotlin propagator and reads typed RINEX inputs. It uses GPS week 2249, day 049, the SP3 GPS time grid, I/NAV E1/E5b clock-source bits, zero health field, transmission no later than evaluation epoch and a +/-7200 s reference-age screen. It selects the latest eligible transmission; ambiguous duplicate records are not independently adjudicated. It compares all selected valid SP3 nodes without interpolation or residual rejection. SISA is unused by propagation, and the runner sets the diagnostic index to 0 rather than converting RINEX SISA. No absolute GST resolution or actual handset decoder is exercised. No APC/CoM, GTRF/IGS20 transformation or BGD/time-datum calibration is applied. Epoch median removal is descriptive only. Worst residuals are retained for further investigation.

TimeOffset public test fixture: app/src/test/resources/gnss/pixel10_gps_timing.csv contains five numeric timing fields of 117 GPS rows with TOW known/decoded from https://raw.githubusercontent.com/google/gps-measurement-tools/master/gnss_analysis_with_skills/10_epoch_test.txt (Google GPS Measurement Tools, Apache-2.0 repository). Source SHA-256 e09c3f538e8eb985d8fdca2629ef2f0f09e65b170bb4b450867eb19361289b5a. No location or sensor fields copied. The fixture uses each row's own full bias, not segment anchoring; it tests calculateTiming arithmetic, not full pseudorange selection. See timeoffset_scan.json for aggregate screening of seven public files; the source header identifies Pixel 10, but no independently calibrated measurement epoch is supplied. Epoch-common offset is confounded with receiver clock bias.

No reference input binaries are committed. The JSON files preserve observed results and source hashes.

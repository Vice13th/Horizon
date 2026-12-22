package horizon.observatory.ui.fusion

import horizon.observatory.analysis.PanelScopePolicy
import horizon.observatory.acquisition.radio.RadioScanUiState
import horizon.observatory.acquisition.radio.RadioScanPermissionPolicy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.fusion.FusionConnectionState
import horizon.observatory.analysis.fusion.FusionAnalysisSnapshot
import horizon.observatory.analysis.fusion.FusionConnectionStatus
import horizon.observatory.analysis.fusion.FusionDashboardAvailability
import horizon.observatory.analysis.fusion.FusionDashboardModel
import horizon.observatory.analysis.fusion.FusionDashboardPanelModelMapper
import horizon.observatory.analysis.fusion.FusionPrimaryProcessingEnvelope
import horizon.observatory.analysis.fusion.FusionReceiverFix
import horizon.observatory.analysis.fusion.FusionFinding
import horizon.observatory.analysis.ml.FusionDecisionPolicy
import horizon.observatory.analysis.ml.FusionDecisionOutcome
import horizon.observatory.analysis.ml.FusionDecisionTensor
import horizon.observatory.domain.coordinate.CoordinatePayload
import horizon.observatory.domain.coordinate.CoordinateDistance
import horizon.neurallab.contracts.GnssLoggerImportSummary
import horizon.neurallab.ui.NeuralLabImportPanel
import java.util.Locale

@Composable
fun FusionLabScreen(
    primaryEnvelope: FusionPrimaryProcessingEnvelope?,
    emptySnapshot: FusionAnalysisSnapshot,
    analysisRefreshing: Boolean,
    analysisExecutionState: SessionAnalysisExecutionState,
    analysisFailureMessage: String?,
    actionStatusMessage: String?,
    fusionEngineEnabled: Boolean,
    fusionConnectionState: FusionConnectionState,
    fusionConnectionDetail: String,
    connectionActionInProgress: Boolean,
    onConnectFusion: () -> Unit,
    onDisconnectFusion: () -> Unit,
    sessionActive: Boolean,
    radioScanUiState: RadioScanUiState,
    wifiScanPermissionGranted: Boolean,
    bleScanPermissionGranted: Boolean,
    navigationOverlayEnabled: Boolean,
    continuityActive: Boolean,
    onToggleNavigationOverlay: (Boolean) -> Unit,
    neuralLabImporting: Boolean,
    neuralLabImportSummary: GnssLoggerImportSummary?,
    neuralLabImportError: String?,
    onImportGnssLogger: () -> Unit,
    onRequestWifiPermissions: () -> Unit,
    onRequestBlePermissions: () -> Unit,
    onStartRadioScan: () -> Unit,
    onStopRadioScan: () -> Unit,
    onShareCoordinates: (String) -> Unit
) {
    var selectedHypothesis by remember { mutableStateOf("TEMPORAL_PROXIMITY") }
    var selectedFinding by remember { mutableStateOf<FusionFinding?>(null) }
    var manualCoordinatesText by remember { mutableStateOf("") }
    var incomingCoordinatesText by remember { mutableStateOf("") }
    var selectedCoordinates by remember { mutableStateOf<CoordinatePayload?>(null) }
    var coordinateStatus by remember { mutableStateOf("No manual/imported receiver context selected.") }

    val snapshot = primaryEnvelope?.fusionSnapshot ?: emptySnapshot
    val snapshotAvailable = primaryEnvelope?.fusionSnapshot != null
    val analysisWindowCount = primaryEnvelope?.observationCount ?: 0
    val providerFix = primaryEnvelope?.providerFix
    val decisionTensor = remember(snapshot, primaryEnvelope?.windowVersion) {
        FusionDecisionTensor.build(snapshot, primaryEnvelope?.windowVersion ?: "NO_COMMITTED_WINDOW")
    }
    val decisionAssessment = remember(snapshot, decisionTensor) {
        FusionDecisionPolicy.assess(snapshot, decisionTensor)
    }
    val dashboardModel = remember(
        primaryEnvelope,
        emptySnapshot,
        fusionConnectionState,
        fusionConnectionDetail,
        analysisExecutionState
    ) {
        val connectionStatus = FusionConnectionStatus(fusionConnectionState, fusionConnectionDetail)
        primaryEnvelope?.let { envelope ->
            FusionDashboardPanelModelMapper.map(
                envelope = envelope,
                connectionStatus = connectionStatus,
                executionState = analysisExecutionState
            )
        } ?: FusionDashboardPanelModelMapper.map(
            snapshot = emptySnapshot,
            snapshotAvailable = false,
            connectionStatus = connectionStatus,
            executionState = analysisExecutionState,
            inputObservationCount = 0,
            providerFix = null
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "esp32-diagnostics") {
            FusionCard(title = "NEURAL LAB // ESP32 DIAGNOSTICS") {
                BoardDiagnosticsPanel()
            }
        }

        item(key = "analysis-status") {
            FusionCard(title = "ANALYSIS STATUS // CURRENT SESSION", fixedHeight = 144.dp) {
                val stateText = when {
                    !fusionEngineEnabled -> "ENGINE OFF"
                    analysisExecutionState == SessionAnalysisExecutionState.FAILED ->
                        if (snapshotAvailable) "FAILED // LAST COMMIT RETAINED" else "FAILED // NO COMMIT"
                    analysisExecutionState == SessionAnalysisExecutionState.QUEUED -> "QUEUED"
                    analysisExecutionState == SessionAnalysisExecutionState.RUNNING ->
                        if (snapshotAvailable) "RUNNING // LAST COMMIT RETAINED" else "RUNNING"
                    analysisExecutionState == SessionAnalysisExecutionState.ABSTAINED -> "ABSTAINED // INSUFFICIENT EVIDENCE"
                    analysisExecutionState == SessionAnalysisExecutionState.PARTIAL -> "PARTIAL // SOURCE COVERAGE LIMITED"
                    analysisExecutionState == SessionAnalysisExecutionState.DISABLED -> "ENGINE OFF"
                    analysisExecutionState == SessionAnalysisExecutionState.STALE_RETAINED -> "STALE // LAST COMMIT RETAINED"
                    !snapshotAvailable -> "WAITING FOR FIRST COMMIT"
                    else -> "RESULT COMMITTED"
                }
                Text(
                    when (analysisExecutionState) {
                        SessionAnalysisExecutionState.FAILED ->
                            "The latest calculation failed. Any prior result remains visible with its original session/window identity; acquisition and persistence are unaffected."
                        SessionAnalysisExecutionState.ABSTAINED ->
                            "The engine completed but explicitly abstained because supported numeric evidence was insufficient. This is not a runtime failure."
                        SessionAnalysisExecutionState.PARTIAL ->
                            "Fusion committed a result with explicit source or temporal-coverage limitations. Counts and metadata remain tied to this committed window."
                        SessionAnalysisExecutionState.DISABLED ->
                            "Fusion is disabled. Ordinary Horizon analysis continues independently; no Fusion result is represented as committed."
                        SessionAnalysisExecutionState.STALE_RETAINED ->
                            "A newer request superseded this calculation. The previous committed result remains labelled with its original input window."
                        else ->
                            "Acquisition and persistence continue independently. A retained result belongs to its recorded session/window version; it is not a new measurement."
                    },
                    fontWeight = FontWeight.SemiBold,
                    minLines = 2,
                    maxLines = 3
                )
                Text(
                    "STATE: $stateText  |  INPUT: $analysisWindowCount / 512 observations",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    minLines = 1,
                    maxLines = 2
                )
                Text(
                    "COMMIT: ${primaryEnvelope?.sessionId ?: "NONE"} / ${primaryEnvelope?.windowVersion?.take(16) ?: "NO WINDOW"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
                if (!analysisFailureMessage.isNullOrBlank()) {
                    Text(
                        "Failure detail: ${analysisFailureMessage.take(180)}",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2
                    )
                }
            }
        }
        item(key = "fusion-dashboard-panels") {
            FusionDashboardPanelGrid(dashboardModel)
        }
        if (!actionStatusMessage.isNullOrBlank()) {
            item {
                FusionCard(title = "ACTION STATUS // LAST REQUEST", fixedHeight = 120.dp) {
                    Text(actionStatusMessage, style = MaterialTheme.typography.bodyMedium)
                    Text("Request status is not proof of sensor/provider completion; check the source state and event log.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            FusionCard(title = "FUSION CONNECTION // MANUAL HORIZON LINK", fixedHeight = 214.dp) {
                Text("STATE: ${fusionConnectionState.name}", fontWeight = FontWeight.SemiBold)
                Text(fusionConnectionDetail, style = MaterialTheme.typography.bodySmall, minLines = 2, maxLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !connectionActionInProgress && fusionConnectionState != FusionConnectionState.FUSION_CONNECTED,
                        onClick = onConnectFusion
                    ) {
                        Text(if (fusionConnectionState == FusionConnectionState.FUSION_DEGRADED) "RECONNECT" else "CONNECT TO HORIZON")
                    }
                    OutlinedButton(
                        enabled = !connectionActionInProgress && (fusionConnectionState == FusionConnectionState.FUSION_CONNECTED ||
                            fusionConnectionState == FusionConnectionState.FUSION_DEGRADED),
                        onClick = onDisconnectFusion
                    ) {
                        Text("DISCONNECT")
                    }
                }
                Text(
                    if (fusionEngineEnabled) "Fusion consumes the current bounded immutable session snapshot only while this workspace is visible."
                    else "Fusion computation is disabled. Horizon acquisition, analysis and persistence continue independently.",
                    style = MaterialTheme.typography.labelSmall
                )
                Text("Fusion output is derived evidence only; this connection does not write back into GNSS, SPP or acquisition.", style = MaterialTheme.typography.labelSmall)
            }
        }

        item {
            FusionCard(title = "NAVIGATION COMPANION // OPT-IN OVERLAY", fixedHeight = 232.dp) {
                Text(
                    "A small status-only overlay can remain above a navigation app while Horizon's foreground Location Continuity session is active. It does not inject coordinates into the other app or improve RF reception.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(if (navigationOverlayEnabled) "Overlay requested: ON" else "Overlay requested: OFF", fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = { onToggleNavigationOverlay(!navigationOverlayEnabled) },
                    enabled = continuityActive || navigationOverlayEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (navigationOverlayEnabled) "TURN OFF NAVIGATION OVERLAY" else "ENABLE NAVIGATION OVERLAY")
                }
                if (!continuityActive && !navigationOverlayEnabled) {
                    Text("Start Location Continuity first; overlay is deliberately unavailable without an active user-requested foreground session.", style = MaterialTheme.typography.labelSmall)
                }
                Text("Android will ask for display-over-other-apps permission. The overlay can be dismissed by tapping it.", style = MaterialTheme.typography.labelSmall)
            }
        }

        item {
            FusionCard(title = "RADIO ACQUISITION // BOUNDED REQUEST STATUS", fixedHeight = 244.dp) {
                Text(
                    when {
                        !sessionActive -> "A radio scan can run only inside an already-recording session. This action never starts GNSS recording."
                        else -> "Wi-Fi requests one platform scan; Android may throttle it or return cached/unattributed results. BLE uses a bounded 10-second low-power scan. No periodic/background scan is scheduled."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                val canStart = RadioScanPermissionPolicy.canStart(
                    sessionActive = sessionActive,
                    wifiPermissionGranted = wifiScanPermissionGranted,
                    blePermissionGranted = bleScanPermissionGranted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = canStart, onClick = onStartRadioScan) { Text("Start bounded scans") }
                    OutlinedButton(enabled = sessionActive, onClick = onStopRadioScan) { Text("Stop scans") }
                }
                if (!sessionActive) {
                    Text("Start a recording session first. Scan observations and request states are stored against the active session.")
                }
                if (!wifiScanPermissionGranted) {
                    OutlinedButton(onClick = onRequestWifiPermissions) { Text("Grant Wi-Fi scan location access") }
                }
                if (!bleScanPermissionGranted) {
                    OutlinedButton(onClick = onRequestBlePermissions) { Text("Grant Bluetooth scan access") }
                }
                Text(
                    "Wi-Fi: ${radioScanUiState.wifi.state} · results=${radioScanUiState.wifi.resultCount} · request=${radioScanUiState.wifi.requestId?.take(8) ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "BLE: ${radioScanUiState.ble.state} · results=${radioScanUiState.ble.resultCount} · request=${radioScanUiState.ble.requestId?.take(8) ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Counts are scoped to each adapter's latest persisted request ID. A platform-accepted request is not a fresh-result receipt; Wi-Fi broadcasts may be device-wide and results may be cached or unattributed. A zero-result BLE window does not prove no nearby devices exist. SSID/BSSID and BLE identity fields are omitted.",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        item {
            FusionCard(title = "FUSION ENGINE // PROCESSING LINK & EVIDENCE REPORT", fixedHeight = 260.dp) {
                val integrationState = when {
                    !fusionEngineEnabled -> "DISABLED"
                    analysisExecutionState == SessionAnalysisExecutionState.FAILED ->
                        if (snapshotAvailable) "FAILED · LAST COMMIT RETAINED" else "FAILED · NO COMMIT"
                    analysisExecutionState == SessionAnalysisExecutionState.QUEUED -> "QUEUED"
                    analysisExecutionState == SessionAnalysisExecutionState.RUNNING ->
                        if (snapshotAvailable) "RUNNING · LAST COMMIT RETAINED" else "RUNNING"
                    analysisExecutionState == SessionAnalysisExecutionState.ABSTAINED -> "COMPLETED · EXPLICIT ABSTENTION"
                    analysisExecutionState == SessionAnalysisExecutionState.PARTIAL -> "COMMITTED · PARTIAL SOURCE COVERAGE"
                    analysisExecutionState == SessionAnalysisExecutionState.DISABLED -> "DISABLED"
                    analysisExecutionState == SessionAnalysisExecutionState.STALE_RETAINED -> "STALE · LAST COMMIT RETAINED"
                    snapshotAvailable -> "IN-PROCESS · RESULT COMMITTED"
                    else -> "IN-PROCESS · AWAITING FIRST COMMIT"
                }
                Text("Main processing link: $integrationState", fontWeight = FontWeight.SemiBold)
                Text(
                    "Architecture: SessionAnalysisCoordinator → FusionEnginePort. Both engines receive the same immutable session-scoped observation snapshot. This is an in-process software integration, not a network/socket connection.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Algorithm ${snapshot.algorithmVersion} · inputs=$analysisWindowCount/512 · features=${snapshot.features.size} · associations=${snapshot.temporalAssociations.size} · outliers=${snapshot.outlierCandidates.size} · findings=${snapshot.findings.size} · sources=${snapshot.sourceSummaries.size} · truncated pairs=${snapshot.truncatedAssociationsCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                Text("SOURCE STATUS // latest persisted acquisition state", fontWeight = FontWeight.SemiBold)
                snapshot.sourceSummaries.take(8).forEach { source ->
                    Text(
                        "${source.source}: ${source.state} · ${source.freshness.name} · rows=${source.observationCount} · features=${source.featureCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    "UNCERTAINTY // NOT COMPUTED OR CALIBRATED. This engine does not emit covariance, confidence intervals, calibrated probabilities, PVT covariance, or protection levels. Robust z-scores are descriptive deviation statistics, not uncertainty bounds.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Abstention accounting is not yet aggregated as a single metric. Missing/unsupported features remain absent; an empty finding list is not proof of normal operation. No universal environment score is produced.",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        item {
            FusionCard(title = "RECEIVER COORDINATES // OBSERVED VS USER CONTEXT", fixedHeight = 240.dp) {
                // These values are retained with the committed envelope; never read the newer request window.
                val currentFixLatitude = providerFix?.latitude
                val currentFixLongitude = providerFix?.longitude
                val currentFixAltitudeM = providerFix?.altitudeM
                val currentFixAccuracyM = providerFix?.accuracyM
                val currentFixTimestampUtcMs = providerFix?.timestampUtcMs
                val currentFixProvider = providerFix?.provider
                val currentFixIsMock = providerFix?.isMock
                val hasCurrentFix = currentFixLatitude != null && currentFixLongitude != null
                val fixLabel = when {
                    !hasCurrentFix -> "GNSS FIX: UNAVAILABLE"
                    analysisExecutionState == SessionAnalysisExecutionState.STALE_RETAINED ->
                        "STALE COMMITTED GNSS FIX: ${currentFixLatitude}, ${currentFixLongitude}"
                    sessionActive -> "ACTIVE SESSION - LAST COMMITTED ANDROID GNSS FIX: ${currentFixLatitude}, ${currentFixLongitude}"
                    else -> "LAST PERSISTED GNSS FIX - NOT LIVE: ${currentFixLatitude}, ${currentFixLongitude}"
                }
                Text(fixLabel, fontWeight = FontWeight.SemiBold)
                Text("Altitude: ${currentFixAltitudeM?.let { "${it} m" } ?: "UNAVAILABLE"} | horizontal accuracy: ${currentFixAccuracyM?.let { "${it} m" } ?: "UNAVAILABLE"}")
                val fixAgeMs = currentFixTimestampUtcMs?.let { System.currentTimeMillis() - it }
                val fixAge = fixAgeMs?.let { if (it < 0) "CLOCK BASIS MISMATCH" else if (it < 60000) "${it / 1000}s" else "${it / 60000}m ${(it % 60000) / 1000}s" } ?: "UNAVAILABLE"
                Text("Fix timestamp (UTC ms): ${currentFixTimestampUtcMs ?: "UNAVAILABLE"} | age at render: $fixAge")
                Text("Provider: ${currentFixProvider ?: "UNAVAILABLE"} | Android mock flag: ${currentFixIsMock?.let { if (it) "YES" else "NO" } ?: "UNAVAILABLE"}")
                Text("Reported accuracy is not independently validated position error.", style = MaterialTheme.typography.labelSmall)
                if (selectedCoordinates != null && hasCurrentFix) {
                    val reference = selectedCoordinates!!
                    val distanceMeters = CoordinateDistance.haversineMeters(
                        reference.latitudeDeg, reference.longitudeDeg, currentFixLatitude!!, currentFixLongitude!!
                    )
                    Text(
                        if (distanceMeters == null) "Reference comparison unavailable: invalid coordinate."
                        else String.format(Locale.ROOT, "Reference-to-observed horizontal separation: %.1f m", distanceMeters),
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Reference is manually supplied context, not independent truth. Compare separation with the reported GNSS uncertainty; Google Maps does not expose its private live fix to this app.",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (hasCurrentFix) OutlinedButton(onClick = { onShareCoordinates(CoordinatePayload(currentFixLatitude!!, currentFixLongitude!!, currentFixAltitudeM).toShareText()) }) { Text("Share observed coordinates…") }
                Text("Manual/imported coordinates are separate context only; they do not replace a measured GNSS fix or become an accuracy claim.", style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(value = manualCoordinatesText, onValueChange = { manualCoordinatesText = it }, label = { Text("Reference point (e.g. Google Maps): lat, lon[, altitude m]") }, placeholder = { Text("50.1109, 8.6821, 112") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val parsed = CoordinatePayload.parse(manualCoordinatesText)
                        if (parsed == null) coordinateStatus = "Invalid coordinates. Latitude must be -90..90; longitude -180..180; values must be finite."
                        else { selectedCoordinates = parsed; coordinateStatus = "Manual context selected: ${parsed.toShareText()} (not a GNSS fix)." }
                    }) { Text("Validate / apply") }
                    OutlinedButton(onClick = { selectedCoordinates = null; manualCoordinatesText = ""; coordinateStatus = "Manual/imported context cleared." }) { Text("Clear") }
                }
                OutlinedTextField(value = incomingCoordinatesText, onValueChange = { incomingCoordinatesText = it }, label = { Text("Reference coordinate from Maps / geo: URI (paste manually)") }, placeholder = { Text("geo:50.1109,8.6821") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedButton(onClick = {
                    val parsed = CoordinatePayload.parse(incomingCoordinatesText)
                    if (parsed == null) coordinateStatus = "Import rejected: malformed or out-of-range coordinates."
                    else { selectedCoordinates = parsed; coordinateStatus = "Imported context selected: ${parsed.toShareText()} (not a GNSS fix)." }
                }) { Text("Validate received coordinates") }
                selectedCoordinates?.let { point ->
                    Text("Selected context: ${point.toShareText()}", fontFamily = FontFamily.Monospace)
                    OutlinedButton(onClick = { onShareCoordinates(point.toShareText()) }) { Text("Share selected context…") }
                }
                Text(coordinateStatus, style = MaterialTheme.typography.bodySmall)
                Text("Sharing opens the Android share sheet only after an explicit tap. No coordinates are transmitted automatically.", style = MaterialTheme.typography.labelSmall)
            }
        }

        item {
            FusionCard(title = "F1 · FUSION TOPOLOGY EXPLORER") {
                Text("Source groups: ${snapshot.sourceSummaries.size} · Feature definitions observed: ${snapshot.features.map { it.featureId }.distinct().size}")
                val displayedEdges = snapshot.temporalAssociations.take(PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT)
                val omittedForDisplay = snapshot.temporalAssociations.size - displayedEdges.size
                Text("Temporal edges: ${snapshot.temporalAssociations.size} retained · showing ${displayedEdges.size}/${PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT} · display omitted: $omittedForDisplay · engine omitted: ${snapshot.truncatedAssociationsCount}")
                displayedEdges.forEach { edge ->
                    Text(
                        "${edge.leftSource} #${edge.leftObservationId} ↔ ${edge.rightSource} #${edge.rightObservationId} · Δ ${edge.deltaNs / 1_000_000.0} ms",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (snapshot.temporalAssociations.isEmpty()) {
                    Text("No comparable cross-source temporal pairs met the current window.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            FusionCard(title = "F2 · MULTIMODAL EVIDENCE TENSOR") {
                Text("Feature/source × observation window. Each item retains units, event time, evidence state and the raw observation ID.")
                snapshot.sourceSummaries.forEach { source ->
                    Text(
                        "${source.source}: ${source.observationCount} rows · ${source.featureCount} numeric features · ${source.state} · ${source.freshness}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                snapshot.features.takeLast(PanelScopePolicy.FUSION_FEATURE_DETAIL_LIMIT).asReversed().forEach { feature ->
                    Text(
                        "${feature.featureId} = ${format(feature.value)} ${feature.unit} · obs #${feature.observationId} · ${feature.freshness} · evidence=${feature.evidenceStatus}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (snapshot.features.isEmpty()) {
                    Text("No supported numeric features in the current observation snapshot. Missing values are not imputed as zero.")
                }
            }
        }

        item {
            FusionCard(title = "F3 · ROBUST DEVIATION / UNCERTAINTY LIMITS") {
                Text("The current first-stage engine screens robust single-feature deviations. It does not yet claim a fused physical-state estimate.")
                val displayedOutliers = snapshot.outlierCandidates.take(PanelScopePolicy.FUSION_OUTLIER_DETAIL_LIMIT)
                Text("Outlier candidates: ${snapshot.outlierCandidates.size} total; showing ${displayedOutliers.size} in this panel. The Fusion Package retains the full result set.")
                if (snapshot.outlierCandidates.isEmpty()) {
                    Text("No robust deviation passed the current sample-count/MAD gate; this is not proof that the environment is normal.")
                } else {
                    displayedOutliers.forEach { outlier ->
                        Text(
                            "${outlier.featureId} = ${format(outlier.value)} ${outlier.unit} · robust z=${format(outlier.robustZScore)} · n=${outlier.sampleCount} · obs #${outlier.observationId}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Text("Robust z = 0.67448975 × (x − median) / MAD. MAD=0 and insufficient samples abstain.", style = MaterialTheme.typography.labelSmall)
                Text("Interpretation: this is a MAD-scaled outlier score, not a probability, covariance, confidence interval, calibrated measurement uncertainty or navigation protection level.", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
        }

        item {
            FusionCard(title = "F4 · FUSION HYPOTHESIS WORKBENCH") {
                Text("Choose a descriptive question. This does not infer physical cause.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { selectedHypothesis = "TEMPORAL_PROXIMITY" }) {
                        Text(if (selectedHypothesis == "TEMPORAL_PROXIMITY") "✓ Time proximity" else "Time proximity")
                    }
                    OutlinedButton(onClick = { selectedHypothesis = "ROBUST_DEVIATION" }) {
                        Text(if (selectedHypothesis == "ROBUST_DEVIATION") "✓ Robust deviation" else "Robust deviation")
                    }
                }
                when (selectedHypothesis) {
                    "TEMPORAL_PROXIMITY" -> Text(
                        "Current result: ${snapshot.temporalAssociations.size} comparable pairs inside ${snapshot.temporalAssociations.firstOrNull()?.toleranceNs?.div(1_000_000) ?: 500} ms tolerance. Pairing means temporal proximity only."
                    )
                    else -> Text(
                        "Current result: ${snapshot.outlierCandidates.size} candidate deviations using a robust z threshold of 3.5 and a minimum of 5 samples."
                    )
                }
            }
        }

        item {
            FusionCard(title = "F5 · REPLAY / ABLATION / EVALUATION BENCH") {
                Text("Offline re-analysis runner and external benchmark adapters are not yet implemented.")
                Text("Current validation scope: deterministic JVM tests, feature extraction, time-domain exclusion and robust-statistic behavior.")
                Text("Before any learned model: hold out collection sessions/devices/sites, measure event-level false alarms and detection delay, check calibration under missing modalities, and profile p95 latency/memory/battery.")
            }
        }

        item {
            FusionCard(title = "F6 · NEURAL DECISION OBSERVATORY // ADVISORY OUTPUT") {
                Text(
                    "Decision label: ${decisionAssessment.outcome.name.replace('_', ' ')}",
                    fontWeight = FontWeight.Bold
                )
                Text(decisionAssessment.explanation)
                Text(
                    "Evidence window: ${decisionTensor.windowVersion} · channels=${decisionTensor.availableChannelCount}/8 · trusted fresh features=${decisionTensor.freshFeatureCount} · fresh sources=${decisionTensor.freshSourceCount}/${decisionTensor.sourceCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                if (decisionAssessment.reasons.isNotEmpty()) {
                    Text(
                        "Decision reasons: ${decisionAssessment.reasons.joinToString()}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "This is a separated advisory projection of the committed Fusion window. It does not alter receiver fixes, acquisition, or navigation outputs.",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        item {
            FusionCard(title = "F7 · MODEL ACCURACY // CALIBRATION STATUS") {
                Text("Neural model: ${decisionAssessment.neuralModelStatus}")
                Text("Inference performed: NO · model correction applied: NO")
                Text(
                    "Accuracy, precision/recall, false-alarm rate, calibration error and cross-device generalization: NOT MEASURED. No validated model weights, inference runtime, labeled holdout set or calibration receipt is available in this app build.",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        item {
            FusionCard(title = "F8 · POSSIBLE ERRORS // LIMITATIONS") {
                Text(
                    "ERROR / REVIEW STATUS: ${if (decisionAssessment.outcome == FusionDecisionOutcome.REVIEW_REQUIRED) "REVIEW TRIGGERED" else "NO CALIBRATED ERROR ESTIMATE"}",
                    fontWeight = FontWeight.Bold,
                    color = if (decisionAssessment.outcome == FusionDecisionOutcome.REVIEW_REQUIRED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                Text("Potential error sources: multipath/NLOS, RF interference, antenna/device differences, receiver-clock effects, stale or missing modalities, Android callback/radio throttling, and uncalibrated source metrics.")
                Text(
                    "Current diagnostic flags: ${snapshot.outlierCandidates.size} outlier candidate(s) · ${snapshot.findings.count { it.severity.equals("WARNING", ignoreCase = true) }} warning finding(s)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Missing tensor channels: ${java.lang.Long.bitCount(decisionTensor.missingMask)} · sources not fresh: ${decisionTensor.sourceCount - decisionTensor.freshSourceCount}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "No numeric error bound, position accuracy, confidence interval or probability of error is available. A review label is not a diagnosis; an empty findings list is not proof of normal operation.",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        item {
            FusionCard(title = "F9 · NEURAL LAB INTAKE // RESEARCH CONTEXT") {
                Text("Imported CSV evidence is not mixed into the live Fusion decision window.")
                NeuralLabImportPanel(
                    isImporting = neuralLabImporting,
                    summary = neuralLabImportSummary,
                    errorMessage = neuralLabImportError,
                    onImport = onImportGnssLogger
                )
            }
        }

        item {
            FusionCard(title = "F6 · FUSION FINDING INSPECTOR") {
                Text("Findings retain evidence IDs and limitations. Selecting a finding reveals the assumptions and evidence gap.")
                Text(
                    "IDENTITY STATES: UNMAPPED means a raw source code has no verified catalogue mapping; the original code is retained. UNKNOWN means the available fields do not support a defensible classification. UNSUPPORTED means the platform adapter or current algorithm does not expose or implement that field. ABSTAINED means a support gate failed (for example, insufficient samples, incomparable time domains or an undefined robust scale). STALE means evidence exceeded its freshness limit. UNAVAILABLE means the source supplied no usable value. LABEL HIDDEN means only that the UI suppressed a label for density; it does not mean the observation disappeared.",
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    "A blank or suppressed display label is not an object classification. Raw identifiers remain evidence only; temporal proximity does not prove a common satellite, transmitter, device or physical cause.",
                    style = MaterialTheme.typography.labelSmall
                )
                Text("Export is initiated from Sessions → select a completed session → Export Fusion Package. The package contains manifest, typed features, temporal associations, robust deviations, findings, row counts and SHA-256 hashes; raw observations and radio identifiers are omitted.", style = MaterialTheme.typography.bodySmall)
                val displayedFindings = snapshot.findings.take(PanelScopePolicy.FUSION_FINDING_DETAIL_LIMIT)
                Text("Findings: ${snapshot.findings.size} total; showing ${displayedFindings.size} in this panel. The Fusion Package retains the full finding list.")
                if (snapshot.findings.isEmpty()) {
                    Text("No current finding. This is not a certificate of normal operation.")
                }
                displayedFindings.forEach { finding ->
                    OutlinedButton(
                        onClick = { selectedFinding = finding },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("${finding.severity} · ${finding.code}", fontWeight = FontWeight.SemiBold)
                            Text(finding.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                selectedFinding?.let { finding ->
                    Text("DETAIL // ${finding.code}", fontWeight = FontWeight.Bold)
                    Text(finding.message)
                    Text("Observation IDs: ${finding.observationIds.joinToString().ifBlank { "none supplied" }}")
                    finding.limitations.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun FusionDashboardPanelGrid(model: FusionDashboardModel) {
    BoxWithConstraints {
        val columns = FusionDashboardLayoutPolicy.columnsForWidth(maxWidth.value)
        val gutter = 10.dp
        val cardWidth = (maxWidth - gutter * (columns - 1).toFloat()) / columns.toFloat()
        val panels: List<@Composable () -> Unit> = listOf(
            {
                FusionCard(title = model.panelOrder[0].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.overview.availability}")
                    Text("Connection: ${model.overview.connectionStatus.state}")
                    Text("Execution: ${model.overview.executionState}")
                    Text("Snapshot: ${if (model.overview.snapshotAvailable) "COMMITTED" else "NOT AVAILABLE"}")
                    Text("Sources: ${model.overview.sourceCount?.toString() ?: "N/A"} | Features: ${model.overview.featureCount?.toString() ?: "N/A"}")
                    Text("Inputs: ${model.overview.inputObservationCount?.toString() ?: "N/A"} | Findings: ${model.overview.findingCount?.toString() ?: "N/A"}")
                }
            },
            {
                FusionCard(title = model.panelOrder[1].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.sensorReliability.availability}")
                    if (model.sensorReliability.sources.isEmpty()) {
                        Text(if (model.sensorReliability.availability == FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT) "No committed Fusion snapshot; source summaries are unavailable." else "No source summaries in the committed snapshot; sensor capability was not evaluated.")
                    } else {
                        model.sensorReliability.sources.forEach { source ->
                            Text("${source.source}: ${source.state} / ${source.freshness}")
                            Text("${source.observationCount} observations / ${source.featureCount} features", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text("Reliability score: NOT AVAILABLE (not calibrated)")
                }
            },
            {
                FusionCard(title = model.panelOrder[2].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.multimodalEvidence.availability}")
                    Text("Features: ${if (model.multimodalEvidence.availability == FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT) "N/A" else model.multimodalEvidence.features.size}")
                    Text("Temporal associations: ${model.multimodalEvidence.associations.size} shown of ${model.multimodalEvidence.totalAssociationCount?.toString() ?: "N/A"} · display omitted: ${model.multimodalEvidence.omittedForDisplayCount} · engine omitted: ${model.multimodalEvidence.truncatedAssociationsCount}")
                    model.multimodalEvidence.features.take(2).forEach { feature ->
                        Text("${feature.featureId} [${feature.source}]: ${feature.value} ${feature.unit} / ${feature.evidenceStatus} / ${feature.freshness}")
                    }
                    Text("Temporal proximity is not causation; missing values are not zero.")
                }
            },
            {
                FusionCard(title = model.panelOrder[3].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.processing.availability}")
                    Text("Algorithm: ${model.processing.algorithmVersion ?: "N/A"}")
                    Text("Execution: ${model.processing.executionState}")
                    Text("Inputs: ${model.processing.inputObservationCount?.toString() ?: "N/A"}")
                    Text("Features: ${model.processing.featureCount?.toString() ?: "N/A"} / Outliers: ${model.processing.outlierCount?.toString() ?: "N/A"}")
                    Text("Latency and throughput: NOT MEASURED")
                }
            },
            {
                FusionCard(title = model.panelOrder[4].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    val fix = model.positionMotion.providerFix
                    Text("Availability: ${model.positionMotion.availability}")
                    if (fix == null) {
                        Text("No persisted GNSS provider fix is available.")
                    } else if (fix.hasValidCoordinates) {
                        Text("Provider: ${fix.provider ?: "UNKNOWN"}")
                        Text("Latitude: ${fix.latitude} / Longitude: ${fix.longitude}")
                        Text("Altitude: ${fix.altitudeM?.let { it.toString() + " m" } ?: "N/A"}")
                        Text("Accuracy: ${fix.accuracyM?.let { it.toString() + " m" } ?: "N/A"}")
                        Text("Fix time (UTC ms): ${fix.timestampUtcMs?.toString() ?: "N/A"}")
                    } else {
                        Text("Persisted provider coordinates are incomplete or invalid.")
                    }
                    model.positionMotion.speedFeature?.let { speed ->
                        Text("Speed feature: ${speed.value} ${speed.unit} / ${speed.freshness}")
                    }
                    Text("Fusion PVT/INS: NOT IMPLEMENTED")
                    Text("Fused motion and covariance: NOT AVAILABLE")
                }
            },
            {
                FusionCard(title = model.panelOrder[5].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.topology.availability}")
                    Text(
                        "Sources: ${if (model.topology.availability == FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT) "N/A" else model.topology.sources.size} / Temporal edges: ${model.topology.associations.size} shown of ${model.topology.totalAssociationCount ?: "N/A"}"
                    )
                    model.topology.sources.forEach { Text("Source node: ${it.source}") }
                    model.topology.associations.forEach { edge ->
                        Text("${edge.leftSource} -> ${edge.rightSource} / delta ${edge.deltaNs} ns")
                    }
                    Text("Temporal overlap only; no causal or physical link is inferred.")
                    Text(
                        "Display omitted: ${model.topology.omittedForDisplayCount} · Engine omitted: ${model.topology.truncatedAssociationsCount}"
                    )
                }
            },
            {
                FusionCard(title = model.panelOrder[6].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.integrityDiagnostics.availability}")
                    Text("Findings: ${if (model.integrityDiagnostics.availability == FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT) "N/A" else model.integrityDiagnostics.findings.size} / Outlier candidates: ${if (model.integrityDiagnostics.availability == FusionDashboardAvailability.NO_COMMITTED_SNAPSHOT) "N/A" else model.integrityDiagnostics.outliers.size}")
                    model.integrityDiagnostics.findings.forEach { finding ->
                        Text("${finding.severity}: ${finding.code}")
                    }
                    model.integrityDiagnostics.outliers.forEach { outlier ->
                        Text("${outlier.featureId}: robust z = ${outlier.robustZScore}")
                    }
                    Text("Integrity detector: NOT EXECUTED")
                    Text("Protection level: NOT AVAILABLE / Covariance: NOT VALIDATED")
                }
            },
            {
                FusionCard(title = model.panelOrder[7].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Availability: ${model.processingLink.availability}")
                    Text("Connection: ${model.processingLink.connectionStatus.state}")
                    Text("Execution: ${model.processingLink.executionState}")
                    Text("Snapshot: ${if (model.processingLink.snapshotAvailable) "AVAILABLE" else "NOT AVAILABLE"}")
                    Text("Link kind: ${model.processingLink.linkKind}")
                    Text("Network transport: NOT USED")
                }
            },
            {
                FusionCard(title = model.panelOrder[8].title.uppercase(Locale.ROOT), fixedHeight = null) {
                    Text("Status: ${model.emergencyCommunications.status}")
                    Text("Configured transports: ${model.emergencyCommunications.configuredTransports.ifEmpty { listOf("NONE") }.joinToString()}")
                    Text("Persistent queue: NOT AVAILABLE")
                    Text("Acknowledgements: NOT AVAILABLE")
                    Text("No SMS, radio or satellite send action is configured.")
                }
            }
        )

        Column(verticalArrangement = Arrangement.spacedBy(gutter)) {
            Text(
                "FUSION DASHBOARD // 9 SOURCE-BACKED PANELS",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            panels.chunked(columns).forEach { rowPanels ->
                Row(horizontalArrangement = Arrangement.spacedBy(gutter)) {
                    rowPanels.forEach { panel ->
                        Box(Modifier.width(cardWidth)) {
                            panel()
                        }
                    }
                    repeat(columns - rowPanels.size) {
                        Spacer(Modifier.width(cardWidth))
                    }
                }
            }
        }
    }
}

internal object FusionDashboardLayoutPolicy {
    const val MIN_CARD_WIDTH_DP = 320f
    const val GUTTER_DP = 10f
    const val MAX_COLUMNS = 3

    fun columnsForWidth(availableWidthDp: Float): Int {
        if (!availableWidthDp.isFinite() || availableWidthDp <= 0f) return 1
        val fit = kotlin.math.floor(
            (availableWidthDp + GUTTER_DP) / (MIN_CARD_WIDTH_DP + GUTTER_DP)
        ).toInt()
        return fit.coerceIn(1, MAX_COLUMNS)
    }
}

@Composable
private fun FusionCard(
    title: String,
    fixedHeight: Dp? = 240.dp,
    content: @Composable () -> Unit
) {
    val previewScrollState = rememberScrollState()
    val detailScrollState = rememberScrollState()
    var detailsOpen by remember { mutableStateOf(false) }
    val cardModifier = if (fixedHeight == null) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().height(fixedHeight)
    }
    Card(
        modifier = cardModifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = if (fixedHeight == null) {
                Modifier.fillMaxWidth().padding(14.dp)
            } else {
                Modifier.fillMaxSize().padding(14.dp)
            },
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (fixedHeight != null) {
                    OutlinedButton(onClick = { detailsOpen = true }) {
                        Text("VIEW DETAILS")
                    }
                }
            }
            if (fixedHeight == null) {
                content()
            } else {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(previewScrollState),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (detailsOpen) {
                        Text("Full panel details are open in the expanded view.")
                    } else {
                        content()
                    }
                }
            }
        }
    }
    if (detailsOpen && fixedHeight != null) {
        Dialog(onDismissRequest = { detailsOpen = false }) {
            Card(
                modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp).heightIn(min = 280.dp, max = 560.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedButton(onClick = { detailsOpen = false }) { Text("CLOSE") }
                    }
                    Column(
                        Modifier.weight(1f).verticalScroll(detailScrollState),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

private fun format(value: Double): String = String.format(Locale.ROOT, "%.3f", value)

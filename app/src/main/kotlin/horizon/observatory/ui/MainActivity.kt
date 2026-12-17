package horizon.observatory.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.DocumentsContract
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import horizon.observatory.HorizonApplication
import horizon.observatory.BuildConfig
import horizon.observatory.R
import horizon.observatory.acquisition.service.ObservatoryService
import horizon.observatory.acquisition.radio.RadioScanObservation
import horizon.observatory.acquisition.radio.RadioScanUiState
import horizon.observatory.acquisition.radio.RadioScanPermissionPolicy
import horizon.observatory.analysis.AnalysisSnapshot
import horizon.observatory.analysis.SessionAnalysisDisplayPolicy
import horizon.observatory.analysis.SessionObservationRowsPolicy
import horizon.observatory.analysis.SessionAnalysisExecutionState
import horizon.observatory.analysis.SessionAnalysisExecutionStatePolicy
import horizon.observatory.analysis.SessionObservationSnapshot
import horizon.observatory.analysis.SessionAnalysisResult
import horizon.observatory.analysis.PanelScopePolicy
import horizon.observatory.domain.gnss.SatelliteEvidenceFreshness
import horizon.observatory.analysis.SessionAnalysisEngine
import horizon.observatory.analysis.integrity.GnssIntegrityIndicators
import horizon.observatory.analysis.integrity.IntegrityInputs
import horizon.observatory.analysis.integrity.IntegrityReport
import horizon.observatory.analysis.fusion.FusionEngineActivationPolicy
import horizon.observatory.analysis.fusion.FusionPrimaryProcessingEnvelope
import horizon.observatory.analysis.fusion.FusionReceiverFix
import horizon.observatory.analysis.fusion.FusionSnapshotDisplayPolicy
import horizon.observatory.analysis.fusion.FusionAnalysisBundleExporter
import horizon.observatory.export.SessionExportEligibilityPolicy
import horizon.observatory.ui.fusion.FusionLabScreen
import horizon.observatory.ui.navigation.AppNavigationState
import horizon.observatory.ui.navigation.AppSectionRegistry
import horizon.observatory.analysis.integrity.AgcPlotPoint
import horizon.observatory.analysis.integrity.GnssCarrierBand
import horizon.observatory.analysis.integrity.agcPlotPoints
import horizon.observatory.astronomy.orientation.ControllableOrientationSource
import horizon.observatory.domain.gnss.GnssDomainSnapshot
import horizon.observatory.domain.gnss.SatelliteEvidence
import horizon.observatory.domain.gnss.SatelliteEvidenceMatch
import horizon.observatory.storage.entity.ObservationEntity
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.live.LiveObservationSignal
import horizon.observatory.live.collectCoalescedRefreshRequests
import horizon.observatory.live.MagneticDeclinationProvider
import horizon.observatory.live.ObservedSkyState
import horizon.observatory.live.ObservedSkyPoint
import horizon.observatory.live.SkyOrientationDecision
import horizon.observatory.live.SkyOrientationMode
import horizon.observatory.live.SkyProjection
import horizon.observatory.domain.model.IntegrityAudit
import horizon.observatory.domain.model.RawObservationView
import horizon.observatory.domain.model.TimestampDomain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private const val RECENT_OBSERVATION_PER_TYPE_LIMIT = PanelScopePolicy.OBSERVATION_WINDOW_LIMIT
private const val LIVE_UI_REFRESH_PERIOD_MS = 500L
private const val ABOUT_SECTION = 13
private const val GUIDE_SECTION = 14
private const val PERMISSIONS_SECTION = 15
private const val NEURAL_LAB_SECTION = 16
private const val MICROCONTROLLER_MENU_ITEM = -100
private const val RETIRED_SECTION_ID = 19

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setContent { HorizonTheme { ObservatoryApp() } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ObservatoryApp() {
        val container = (application as HorizonApplication).container
        val lifecycleOwner = LocalLifecycleOwner.current
        var section by rememberSaveable { mutableStateOf(AppSectionRegistry.ENGINE_HUB) }
        var moreOrigin by rememberSaveable { mutableStateOf<Int?>(null) }

        fun applyNavigationState(nextState: AppNavigationState) {
            section = nextState.section
            moreOrigin = nextState.moreOrigin
        }

        fun navigateToSection(targetSection: Int) {
            applyNavigationState(AppNavigationState(section, moreOrigin).navigateTo(targetSection))
        }

        fun openMore() {
            applyNavigationState(AppNavigationState(section, moreOrigin).openMore())
        }

        LaunchedEffect(section, moreOrigin) {
            if (section == RETIRED_SECTION_ID || moreOrigin == RETIRED_SECTION_ID) {
                // Redirect state restored from the retired hardware page to the application hub.
                section = AppSectionRegistry.ENGINE_HUB
                moreOrigin = null
            }
        }

        val navigationState = AppNavigationState(section, moreOrigin)
        BackHandler(enabled = navigationState.back() != null) {
            navigationState.back()?.let(::applyNavigationState)
        }
        var message by rememberSaveable { mutableStateOf("Ready") }
        var sessionManagementMessage by rememberSaveable { mutableStateOf<String?>(null) }
        val continuitySnapshot by horizon.observatory.resilience.ContinuityStatusHub.state.collectAsStateWithLifecycle()
        var sessionStartRequestPending by rememberSaveable { mutableStateOf(false) }
        val navigationOverlayEnabled = continuitySnapshot.overlayVisible
        var automaticAssistanceRefreshEnabled by rememberSaveable { mutableStateOf(false) }
        var assistanceRequestStatus by rememberSaveable { mutableStateOf("Loading persisted PSDS request state...") }
        var assistanceRequestInProgress by rememberSaveable { mutableStateOf(false) }
        var lastAssistanceAttemptUtcMs by rememberSaveable { mutableStateOf<Long?>(null) }
        LaunchedEffect(Unit) {
            val persistedAttempt = withContext(Dispatchers.IO) {
                runCatching {
                    horizon.observatory.acquisition.gnss.AssistedDataCommandController(applicationContext)
                        .lastAttemptUtcMs()
                }
            }
            lastAssistanceAttemptUtcMs = persistedAttempt.getOrNull()
            assistanceRequestStatus = when {
                persistedAttempt.isFailure -> "Persisted PSDS policy state is unavailable; new requests will be withheld if it cannot be read."
                lastAssistanceAttemptUtcMs == null -> "No PSDS request recorded by this app."
                else -> "Last persisted PSDS provider attempt: ${formatUtc(lastAssistanceAttemptUtcMs!!)}."
            }
        }
        var autoAssistanceAttemptedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
        val sessions by container.sessionRepository.observeAllSessions().collectAsStateWithLifecycle(emptyList())
        var selectedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
        val selectedSessionForExport = sessions.firstOrNull { it.sessionId == selectedSessionId } ?: sessions.firstOrNull()
        var selectedSessionObservationCount by remember { mutableStateOf(0) }
        LaunchedEffect(sessions.map { it.sessionId }) {
            if (sessions.none { it.sessionId == selectedSessionId }) {
                selectedSessionId = sessions.firstOrNull()?.sessionId
            }
        }
        LaunchedEffect(selectedSessionForExport?.sessionId) {
            // Never display the previous selection's count while the new session query is pending.
            selectedSessionObservationCount = 0
            selectedSessionObservationCount = selectedSessionForExport?.let { session ->
                withContext(Dispatchers.IO) { container.sessionRepository.countObservations(session.sessionId) }
            } ?: 0
        }
        val latest = sessions.firstOrNull()
        LaunchedEffect(latest?.sessionId, latest?.lifecycleState, continuitySnapshot.status) {
            val sessionActive = latest?.lifecycleState == "RECORDING" || latest?.lifecycleState == "STOPPING"
            if (sessionActive || continuitySnapshot.status in setOf(
                    horizon.observatory.resilience.ContinuityServiceStatus.STOPPED,
                    horizon.observatory.resilience.ContinuityServiceStatus.FAILED
                )
            ) {
                sessionStartRequestPending = false
            }
        }
        val serviceStarting = sessionStartRequestPending ||
            continuitySnapshot.status == horizon.observatory.resilience.ContinuityServiceStatus.STARTING
        val serviceStopping = continuitySnapshot.status == horizon.observatory.resilience.ContinuityServiceStatus.STOPPING
        // Live UI is triggered by the post-persistence observation bus. Room remains the
        // authoritative store; this avoids making Room invalidation the sole real-time transport.
        // UI snapshots are coalesced to 2 Hz; acquisition and durable persistence remain full-rate.
        val liveSignalFlow: Flow<LiveObservationSignal> = remember {
            container.liveObservationBus.sampledAll(periodMs = LIVE_UI_REFRESH_PERIOD_MS)
        }
        val liveSignal by liveSignalFlow.collectAsStateWithLifecycle(initialValue = null as LiveObservationSignal?)
        var lifecycleResumeToken by remember { mutableStateOf(0) }
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) lifecycleResumeToken += 1
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        val currentSession = latest
        val latestIsActive = currentSession?.lifecycleState == "RECORDING" || currentSession?.lifecycleState == "STOPPING"
        var observationSnapshot by remember(currentSession?.sessionId) {
            mutableStateOf<SessionObservationSnapshot?>(null)
        }
        // Every panel consumes this same committed immutable window used by the analysis engines.
        // A lifecycle transition invalidates the previous committed version immediately.
        val currentObservationSnapshot = observationSnapshot?.takeIf {
            it.version.sessionId == currentSession?.sessionId &&
                it.version.lifecycleState == currentSession?.lifecycleState
        }
        val observations = currentObservationSnapshot?.observations ?: emptyList()
        var healthReportSnapshot by remember { mutableStateOf<Pair<String, IntegrityReport>?>(null) }
        LaunchedEffect(currentObservationSnapshot?.version?.token) {
            val snapshot = currentObservationSnapshot
            if (snapshot == null) {
                healthReportSnapshot = null
            } else {
                val report = withContext(Dispatchers.Default) {
                    GnssIntegrityIndicators.evaluate(IntegrityInputs.fromObservations(snapshot.observations))
                }
                healthReportSnapshot = snapshot.version.token to report
            }
        }
        val gnssHealthReport = healthReportSnapshot
            ?.takeIf { it.first == currentObservationSnapshot?.version?.token }
            ?.second
        LaunchedEffect(currentSession?.sessionId, currentSession?.lifecycleState) {
            val session = currentSession
            if (session == null) {
                observationSnapshot = null
            } else {
                snapshotFlow {
                    val signalSequence = liveSignal
                        ?.takeIf { it.sessionId == session.sessionId }
                        ?.sequenceNumber
                    signalSequence to lifecycleResumeToken
                }.distinctUntilChanged().collectCoalescedRefreshRequests {
                    // Keep every on-screen analysis bounded, including completed/crash-closed sessions.
                    // Full-history reports use a separately bounded, versioned export snapshot.
                    val rows = container.sessionRepository.getRecentPanelObservationsSnapshot(
                        session.sessionId,
                        LIVE_OBSERVATION_PER_TYPE_LIMIT
                    )
                    val retainedRows = SessionObservationRowsPolicy.resolve(
                        sessionId = session.sessionId,
                        persistedRows = rows,
                        previousSnapshot = observationSnapshot
                    )
                    if (rows.isEmpty() && retainedRows.isNotEmpty()) {
                        android.util.Log.w(
                            "HorizonSessionUI",
                            "Empty observation refresh for existing session=${session.sessionId}; retaining ${retainedRows.size} committed rows"
                        )
                    }
                    observationSnapshot = container.sessionAnalysisCoordinator.createSnapshot(
                        sessionId = session.sessionId,
                        lifecycleState = session.lifecycleState,
                        observations = retainedRows
                    )
                }
            }
        }
        var fusionConnectionStatus by remember(container.fusionConnectionController) {
            mutableStateOf(container.fusionConnectionController.current())
        }
        val fusionEngineEnabled = fusionConnectionStatus.analysisEnabled
        var fusionConnectionActionInProgress by remember { mutableStateOf(true) }
        LaunchedEffect(container.fusionConnectionController) {
            val restored = withContext(Dispatchers.IO) {
                container.fusionConnectionController.restoreFromPersistence()
            }
            fusionConnectionStatus = restored
            fusionConnectionActionInProgress = false
        }
        var fusionActionStatusMessage by rememberSaveable { mutableStateOf("Fusion analysis is off by default; GNSS acquisition remains independent.") }
        val emptyAnalysis = remember(container.analysisEngine) {
            container.analysisEngine.analyze(emptyList())
        }
        var committedPrimaryEnvelope by remember { mutableStateOf<FusionPrimaryProcessingEnvelope?>(null) }
        var analysisExecutionState by remember { mutableStateOf(SessionAnalysisExecutionState.IDLE) }
        var analysisFailureMessage by remember { mutableStateOf<String?>(null) }

        fun createPrimaryEnvelope(
            result: SessionAnalysisResult,
            executionState: SessionAnalysisExecutionState
        ): FusionPrimaryProcessingEnvelope {
            val fixRow = result.snapshot.observations.lastOrNull { it.type == "GNSS_FIX" }
            val providerFix = fixRow?.let { row ->
                val isMock = runCatching {
                    val raw = JSONObject(row.rawPayloadJson)
                    if (raw.has("isMock")) raw.optBoolean("isMock") else {
                        val normalized = JSONObject(row.normalizedPayloadJson)
                        if (normalized.has("isMock")) normalized.optBoolean("isMock") else null
                    }
                }.getOrNull()
                FusionReceiverFix(
                    latitude = numericFieldLocal(row, "latitude"),
                    longitude = numericFieldLocal(row, "longitude"),
                    altitudeM = numericFieldLocal(row, "altitude"),
                    accuracyM = numericFieldLocal(row, "accuracyMeters"),
                    timestampUtcMs = row.timestampUtcMs,
                    provider = row.provider,
                    isMock = isMock
                )
            }
            return FusionPrimaryProcessingEnvelope(
                observationSnapshot = result.snapshot,
                analysisSnapshot = result.analysis,
                fusionSnapshot = result.fusionSnapshot,
                fusionEnabled = result.fusionEnabled,
                executionState = executionState,
                providerFix = providerFix
            )
        }

        val analysisDisplayDecision = SessionAnalysisDisplayPolicy.decide(
            committed = committedPrimaryEnvelope?.observationSnapshot?.version,
            requested = currentObservationSnapshot?.version
        )
        val analysis = committedPrimaryEnvelope
            ?.takeIf { analysisDisplayDecision.showCommittedAnalysis }
            ?.analysisSnapshot
            ?: emptyAnalysis
        val wifiScanPermissionGranted = hasWifiScanPermissions()
        val bleScanPermissionGranted = hasBleScanPermissions()
        val radioScanUiState = remember(observations, wifiScanPermissionGranted, bleScanPermissionGranted) {
            RadioScanUiState.fromObservations(
                observations = observations.map { row ->
                    RadioScanObservation(
                        sequenceNumber = row.sequenceNumber,
                        type = row.type,
                        rawPayloadJson = row.rawPayloadJson,
                        timestampUtcMs = row.timestampUtcMs
                    )
                },
                wifiPermissionGranted = wifiScanPermissionGranted,
                blePermissionGranted = bleScanPermissionGranted
            )
        }
        val pipelineEnvelope = committedPrimaryEnvelope
            ?.takeIf { it.belongsTo(currentSession?.sessionId) }
        val fusionDisplayDecision = FusionSnapshotDisplayPolicy.decide(
            committedVersion = pipelineEnvelope?.observationSnapshot?.version,
            requestedVersion = currentObservationSnapshot?.version,
            fusionEngineEnabled = fusionEngineEnabled,
            committedFusionEnabled = pipelineEnvelope?.let { it.fusionEnabled && it.fusionSnapshot != null } == true
        )
        val fusionEnvelopeForDisplay = pipelineEnvelope
            ?.takeIf { fusionDisplayDecision.showCommittedSnapshot }
        val gnssPanelFusionTelemetry = fusionEnvelopeForDisplay
            ?.takeIf { it.windowVersion == currentObservationSnapshot?.version?.token }
            ?.fusionSnapshot
            ?.telemetry
        val primaryEnvelopeForFusionUi = when {
            pipelineEnvelope == null || !analysisDisplayDecision.showCommittedAnalysis -> null
            !fusionEngineEnabled -> pipelineEnvelope.copy(
                fusionSnapshot = null,
                fusionEnabled = false,
                executionState = SessionAnalysisExecutionState.DISABLED
            )
            else -> fusionEnvelopeForDisplay
        }
        val emptyFusionSnapshot = remember(container.fusionEnginePort) {
            container.fusionEnginePort.analyze(emptyList(), null)
        }
        val requestedWindowDiffers = pipelineEnvelope != null &&
            currentObservationSnapshot?.version?.token != pipelineEnvelope.windowVersion
        val fusionExecutionStateForDisplay = when {
            !fusionEngineEnabled -> SessionAnalysisExecutionState.DISABLED
            requestedWindowDiffers && analysisExecutionState in setOf(
                SessionAnalysisExecutionState.QUEUED,
                SessionAnalysisExecutionState.RUNNING
            ) -> SessionAnalysisExecutionState.STALE_RETAINED
            else -> analysisExecutionState
        }
        val observedSky = remember(analysis.gnssDomain.latestSatelliteEvidence) {
            observedSkyStateForUi(analysis.gnssDomain)
        }
        val observationVersion = currentObservationSnapshot?.version?.token
        LaunchedEffect(currentSession?.sessionId, currentSession?.lifecycleState, observationVersion, fusionEngineEnabled) {
            val snapshot = currentObservationSnapshot
            if (snapshot == null) {
                committedPrimaryEnvelope = null
                analysisExecutionState = SessionAnalysisExecutionState.IDLE
                analysisFailureMessage = null
                return@LaunchedEffect
            }

            // UI and export requests have independent generations; a report cannot invalidate
            // the visible panel calculation. A failed calculation never destroys the last commit.
            analysisFailureMessage = null
            analysisExecutionState = SessionAnalysisExecutionState.QUEUED
            val runFusion = FusionEngineActivationPolicy.shouldAnalyze(fusionEngineEnabled)
            var request: horizon.observatory.analysis.SessionAnalysisRequest? = null
            try {
                request = container.sessionAnalysisCoordinator.begin(snapshot, runFusion, channel = "ui")
                analysisExecutionState = SessionAnalysisExecutionState.RUNNING
                val computed = withContext(Dispatchers.Default) {
                    container.sessionAnalysisCoordinator.execute(requireNotNull(request))
                }
                if (computed != null) {
                    val committedState = if (runFusion) {
                        SessionAnalysisExecutionStatePolicy.afterCommit(
                            fusionEnabled = true,
                            fusionSnapshot = computed.fusionSnapshot
                        )
                    } else {
                        SessionAnalysisExecutionState.DISABLED
                    }
                    committedPrimaryEnvelope = createPrimaryEnvelope(computed, committedState)
                    analysisExecutionState = committedState
                } else {
                    val retained = SessionAnalysisDisplayPolicy.decide(
                        committed = committedPrimaryEnvelope
                            ?.takeIf { it.belongsTo(snapshot.version.sessionId) }
                            ?.observationSnapshot?.version,
                        requested = snapshot.version
                    ).showCommittedAnalysis
                    analysisExecutionState = if (retained) {
                        SessionAnalysisExecutionState.STALE_RETAINED
                    } else {
                        SessionAnalysisExecutionState.IDLE
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                analysisFailureMessage = failure.message?.take(240) ?: failure.javaClass.simpleName
                if (runFusion) {
                    fusionConnectionStatus = container.fusionConnectionController.markDegraded(
                        "Fusion analysis failed: ${failure.javaClass.simpleName}. Reconnect explicitly after reviewing the failure."
                    )
                    fusionActionStatusMessage = fusionConnectionStatus.detail
                }
                analysisExecutionState = SessionAnalysisExecutionState.FAILED
            } finally {
                request?.let(container.sessionAnalysisCoordinator::cancel)
            }
        }
        val uiScope = androidx.compose.runtime.rememberCoroutineScope()

        fun dispatchPsdsRequest(
            trigger: String,
            attemptedAtUtcMs: Long = System.currentTimeMillis()
        ): Boolean {
            if (assistanceRequestInProgress) {
                assistanceRequestStatus = "A PSDS provider request is already in progress; duplicate request ignored."
                return false
            }
            assistanceRequestInProgress = true
            assistanceRequestStatus = "$trigger REQUEST QUEUED — provider response pending; completion is not observable."
            uiScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        horizon.observatory.acquisition.gnss.AssistedDataCommandController(applicationContext)
                            .requestPsdsInjection(attemptedAtUtcMs)
                    }
                }.onSuccess { result ->
                    assistanceRequestStatus = "$trigger ${result.status}: ${result.detail}"
                    when (result.status) {
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.REQUEST_ATTEMPTED_UNVERIFIED,
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.COMMAND_EXCEPTION ->
                            lastAssistanceAttemptUtcMs = result.attemptedAtUtcMs
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.COOLDOWN_ACTIVE ->
                            lastAssistanceAttemptUtcMs = result.lastProviderAttemptUtcMs
                        else -> Unit
                    }
                    runCatching { recordAssistanceRequestForAudit(result) }
                        .onFailure { auditFailure ->
                            assistanceRequestStatus += " · audit event could not be persisted: ${auditFailure.message ?: auditFailure}"
                        }
                    message = when (result.status) {
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.REQUEST_ATTEMPTED_UNVERIFIED,
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.COMMAND_EXCEPTION ->
                            "PSDS provider command attempted; download/use remains unverified."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.COOLDOWN_ACTIVE ->
                            "PSDS request withheld by the persistent cooldown."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.POLICY_STORAGE_FAILED ->
                            "PSDS request withheld because cooldown state could not be verified."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.PERMISSION_DENIED ->
                            "PSDS request not sent: required permission was denied."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.PROVIDER_DISABLED ->
                            "PSDS request not sent: GPS provider is disabled."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.PROVIDER_UNAVAILABLE ->
                            "PSDS request not sent: GPS provider is unavailable."
                        horizon.observatory.acquisition.gnss.AssistedDataRequestStatus.NOT_REQUESTED ->
                            "No PSDS provider command was attempted."
                    }
                }.onFailure { failure ->
                    assistanceRequestStatus = "$trigger DISPATCH_FAILED: ${failure.message ?: failure}; no provider completion is implied."
                    message = "PSDS provider request dispatch failed."
                }
                assistanceRequestInProgress = false
            }
            return true
        }

        var exportStatus by rememberSaveable { mutableStateOf("No export package generated yet.") }
        var exportPath by rememberSaveable { mutableStateOf<String?>(null) }
        var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
        var exportSessionId by rememberSaveable { mutableStateOf<String?>(null) }
        var exportObservations by remember { mutableStateOf<List<ObservationEntity>>(emptyList()) }

        var identityStatus by rememberSaveable { mutableStateOf("") }
        val importIdentityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) uiScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val text = contentResolver.openInputStream(uri)?.use { horizon.observatory.astronomy.identity.IdentityTableCsv.readBounded(it) }
                            ?: error("Unable to read the selected file")
                        val parsed = horizon.observatory.astronomy.identity.IdentityTableCsv.parse(text)
                        if (parsed.entries.isNotEmpty()) horizon.observatory.astronomy.identity.IdentityTableStore.save(applicationContext, text)
                        parsed
                    }
                }.onSuccess { p ->
                    if (p.entries.isNotEmpty()) container.satelliteIdentityResolver.replace(p.entries)
                    identityStatus = "Identity table: ${p.entries.size} valid of ${p.dataRows} rows" +
                        (p.issues.firstOrNull()?.let { " · ${p.issues.size} issue(s); first: line ${it.line}: ${it.message}" } ?: "") +
                        (if (p.entries.isEmpty()) " · previous table kept" else "")
                }.onFailure { identityStatus = "Identity import failed: ${it.message ?: it}" }
            }
        }
        var neuralLabImportSummary by remember {
            mutableStateOf<horizon.neurallab.contracts.GnssLoggerImportSummary?>(null)
        }
        var neuralLabImportError by remember { mutableStateOf<String?>(null) }
        var neuralLabImporting by remember { mutableStateOf(false) }
        val importGnssLoggerLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) uiScope.launch {
                neuralLabImporting = true
                neuralLabImportError = null
                neuralLabImportSummary = null
                try {
                    val parsed = withContext(Dispatchers.IO) {
                        val stream = applicationContext.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("Unable to open the selected CSV document.")
                        stream.use { horizon.neurallab.importer.GnssLoggerRawCsvParser.parse(it) }
                    }
                    neuralLabImportSummary = parsed
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: java.io.IOException) {
                    neuralLabImportError = when (failure) {
                        is horizon.neurallab.importer.GnssLoggerCsvParseException ->
                            failure.message ?: "The selected document is not a supported GNSSLogger CSV."
                        else -> "Unable to read the selected GNSSLogger CSV."
                    }
                } catch (failure: SecurityException) {
                    neuralLabImportError = "Access to the selected document was denied."
                } finally {
                    neuralLabImporting = false
                }
            }
        }
        val saveExportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { treeUri ->
            val sourcePath = pendingSavePath
            pendingSavePath = null
            if (treeUri == null || sourcePath == null) return@rememberLauncherForActivityResult
            uiScope.launch(Dispatchers.IO) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                var createdTargetUri: android.net.Uri? = null
                runCatching {
                    val source = java.io.File(sourcePath)
                    check(source.isFile) { "Export ZIP no longer exists: $sourcePath" }
                    val targetName = source.name
                    check(DocumentsContract.isTreeUri(treeUri)) { "Selected URI is not a directory tree" }
                    val parentDocumentUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)
                    )
                    val targetUri = DocumentsContract.createDocument(
                        contentResolver,
                        parentDocumentUri,
                        "application/zip",
                        targetName
                    ) ?: error("Unable to create ZIP in the selected folder")
                    createdTargetUri = targetUri
                    val output = contentResolver.openOutputStream(targetUri, "w")
                        ?: error("Unable to open ZIP output in the selected folder")
                    val sourceDigest = java.security.MessageDigest.getInstance("SHA-256")
                    var sourceBytes = 0L
                    output.use { out ->
                        FileInputStream(source).use { input ->
                            val buffer = ByteArray(DEFAULT_COPY_BUFFER)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                sourceDigest.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                                sourceBytes += read
                            }
                        }
                    }
                    val targetDigest = java.security.MessageDigest.getInstance("SHA-256")
                    val copiedBytes = contentResolver.openInputStream(targetUri)?.use { input ->
                        val buffer = ByteArray(DEFAULT_COPY_BUFFER)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            targetDigest.update(buffer, 0, read)
                            total += read
                        }
                        total
                    } ?: 0L
                    val sourceSha256 = sourceDigest.digest().joinToString("") { "%02x".format(it) }
                    val targetSha256 = targetDigest.digest().joinToString("") { "%02x".format(it) }
                    check(
                        sourceBytes == source.length() &&
                            copiedBytes == sourceBytes &&
                            copiedBytes > 0L &&
                            sourceSha256 == targetSha256
                    ) {
                        "ZIP read-back verification failed: sourceBytes=$sourceBytes destinationBytes=$copiedBytes sourceSha256=$sourceSha256 destinationSha256=$targetSha256"
                    }
                    targetUri to sourceSha256
                }.onSuccess { (targetUri, sha256) ->
                    withContext(Dispatchers.Main) {
                        exportStatus = "ZIP saved and byte-for-byte verified: $targetUri | SHA-256: $sha256"
                        message = "ZIP export completed and verified."
                    }
                }.onFailure { error ->
                    createdTargetUri?.let { uri ->
                        runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
                    }
                    withContext(Dispatchers.Main) {
                        exportStatus = "Folder export failed: ${error.message ?: error}. Any partial ZIP was removed when the document provider allowed it."
                        message = "ZIP export failed."
                    }
                }
            }
        }

        val exportSelectedSession: (String) -> Unit = { sessionId ->
            val selected = sessions.firstOrNull { it.sessionId == sessionId }
            if (!SessionExportEligibilityPolicy.canExportArchive(selected?.lifecycleState)) {
                exportStatus = "Session export requires a closed session; current state is ${selected?.lifecycleState ?: "UNAVAILABLE"}."
                message = exportStatus
            } else {
                navigateToSection(9)
                exportSessionId = sessionId
                exportPath = null
                pendingSavePath = null
                exportStatus = "Generating persisted session archive for $sessionId …"
                uiScope.launch {
                    runCatching {
                        val window = withContext(Dispatchers.IO) {
                            container.sessionRepository.getRecentPanelObservationsSnapshot(sessionId, LIVE_OBSERVATION_PER_TYPE_LIMIT)
                        }
                        val result = container.exportEngine.exportSession(sessionId)
                        window to result
                    }.onSuccess { (window, result) ->
                        exportObservations = window
                        when (result) {
                            is horizon.observatory.export.ExportEngine.ExportResult.Success -> {
                                exportPath = result.zipFile.absolutePath
                                exportStatus = "Session package ready: ${result.observationCount} persisted observations. Diagnostics below use the newest ${LIVE_OBSERVATION_PER_TYPE_LIMIT} rows per observation type (${window.size} rows total), not full-session analysis."
                                message = "Selected session package ready; choose a folder to save it."
                            }
                            is horizon.observatory.export.ExportEngine.ExportResult.Failed -> {
                                exportStatus = "Export failed at ${result.stage}: ${result.reason}"
                                message = "Selected session export failed; see Export section for details."
                            }
                        }
                    }.onFailure { failure ->
                        exportStatus = "Session export failed: ${failure.message ?: failure}"
                        message = "Selected session export failed."
                    }
                }
            }
        }

        val exportSelectedFusionPackage: (String) -> Unit = { sessionId ->
            val selected = sessions.firstOrNull { it.sessionId == sessionId }
            if (!SessionExportEligibilityPolicy.canExportArchive(selected?.lifecycleState)) {
                exportStatus = "Fusion Package requires a closed session; current state is ${selected?.lifecycleState ?: "UNAVAILABLE"}."
                message = exportStatus
            } else {
                navigateToSection(9)
                exportSessionId = sessionId
                exportPath = null
                pendingSavePath = null
                exportStatus = "Preparing selected-session Fusion analysis package …"
                uiScope.launch {
                    var request: horizon.observatory.analysis.SessionAnalysisRequest? = null
                    runCatching {
                        val session = container.sessionRepository.getSession(sessionId)
                            ?: error("Selected session no longer exists.")
                        val rows = withContext(Dispatchers.IO) {
                            container.sessionRepository.getRecentPanelObservationsSnapshot(sessionId, LIVE_OBSERVATION_PER_TYPE_LIMIT)
                        }
                        val totalRows = withContext(Dispatchers.IO) {
                            container.sessionRepository.countObservations(sessionId)
                        }
                        check(SessionExportEligibilityPolicy.canExportFusionPackage(session.lifecycleState, totalRows)) {
                            "Fusion Package requires a closed session with at least one persisted observation."
                        }
                        exportObservations = rows
                        val snapshot = container.sessionAnalysisCoordinator.createSnapshot(
                            sessionId = sessionId,
                            lifecycleState = session.lifecycleState,
                            observations = rows
                        )
                        request = container.sessionAnalysisCoordinator.begin(
                            snapshot = snapshot,
                            fusionEnabled = true,
                            channel = "fusion-export"
                        )
                        val result = withContext(Dispatchers.Default) {
                            container.sessionAnalysisCoordinator.execute(requireNotNull(request))
                        }
                        val fusion = result?.fusionSnapshot
                            ?: error("Fusion analysis did not produce a committed snapshot for the selected session.")
                        val generatedAt = System.currentTimeMillis()
                        val outputPath = withContext(Dispatchers.IO) {
                            val directory = java.io.File(getExternalFilesDir(null) ?: filesDir, "fusion").apply { mkdirs() }
                            val safeSessionId = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_")
                            val output = java.io.File(directory, "fusion-${safeSessionId}-${generatedAt}.zip")
                            val receipt = FusionAnalysisBundleExporter.writeZip(
                                outputFile = output,
                                sessionId = sessionId,
                                generatedAtUtcMs = generatedAt,
                                inputObservationCount = rows.size,
                                snapshot = fusion,
                                sessionObservationCount = totalRows,
                                analysisScope = if (rows.size == totalRows) "FULL_SESSION" else "LATEST_PER_TYPE_WINDOW",
                                inputWindowLimit = LIVE_OBSERVATION_PER_TYPE_LIMIT,
                                firstSequenceNumber = snapshot.version.firstSequenceNumber,
                                lastSequenceNumber = snapshot.version.lastSequenceNumber
                            )
                            val validation = FusionAnalysisBundleExporter.validateZip(receipt.outputFile)
                            check(validation.isValid) { validation.errors.joinToString("; ") }
                            receipt.outputFile.absolutePath
                        }
                        Triple(outputPath, rows.size, totalRows)
                    }.onSuccess { (path, inputCount, totalCount) ->
                        exportPath = path
                        val scope = if (inputCount == totalCount) "FULL_SESSION" else "LATEST_PER_TYPE_WINDOW"
                        exportStatus = "Fusion package verified: $inputCount of $totalCount session observations analyzed ($scope). Raw observations and radio identifiers are omitted."
                        message = "Selected-session Fusion Package ready; choose a folder to save it."
                    }.onFailure { failure ->
                        exportStatus = "Fusion Package failed: ${failure.message ?: failure}"
                        message = "Selected-session Fusion Package failed."
                    }
                    request?.let(container.sessionAnalysisCoordinator::cancel)
                }
            }
        }

        val generateExport: () -> Unit = {
            val selectedId = selectedSessionForExport?.sessionId
            if (selectedId != null && SessionExportEligibilityPolicy.canExportArchive(selectedSessionForExport.lifecycleState)) {
                exportSelectedSession(selectedId)
            } else {
                uiScope.launch {
                    val completed = container.sessionRepository.getLatestCompletedSession()
                    val id = completed?.sessionId
                    if (id == null) {
                        exportStatus = if (latest == null) {
                            "No session is available for export."
                        } else {
                            "Export requires a completed session; current state is ${latest.lifecycleState}."
                        }
                        message = exportStatus
                    } else {
                        exportSelectedSession(id)
                    }
                }
            }
        }

        val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val grantedCount = result.values.count { it }
            message = if (grantedCount > 0) {
                "Permission response received. Check each feature's readiness indicator; other capabilities may remain unavailable."
            } else {
                "No requested permission was granted. The affected feature remains unavailable; no unrelated permission is assumed."
            }
        }

        val sessionControlsContent: @Composable () -> Unit = {
            SessionControls(
                session = currentSession,
                serviceStarting = serviceStarting,
                serviceStopping = serviceStopping,
                onPermissions = { navigateToSection(PERMISSIONS_SECTION); message = "Review the feature-specific permission matrix before granting access." },
                onStart = {
                    if (!hasFineLocationPermission()) {
                        message = "Grant precise (fine) location permission to start GNSS/cellular observation."
                    } else {
                        val intent = Intent(this@MainActivity, ObservatoryService::class.java)
                            .setAction(ObservatoryService.ACTION_START)
                        ContextCompat.startForegroundService(this@MainActivity, intent)
                        sessionStartRequestPending = true
                        val nowUtcMs = System.currentTimeMillis()
                        val activeSessionId = currentSession?.sessionId
                        if (horizon.observatory.acquisition.gnss.AssistedDataRequestPolicy.mayAutoRequest(
                                enabledByUser = automaticAssistanceRefreshEnabled,
                                isUserInitiatedRecordingStart = true,
                                alreadyAttemptedForSession = activeSessionId != null && autoAssistanceAttemptedSessionId == activeSessionId,
                                nowUtcMs = nowUtcMs,
                                lastAttemptUtcMs = lastAssistanceAttemptUtcMs
                            )
                        ) {
                            if (dispatchPsdsRequest("AUTO", nowUtcMs)) {
                                autoAssistanceAttemptedSessionId = activeSessionId ?: "START_REQUESTED_${nowUtcMs}"
                            }
                        }
                        message = if (currentSession?.lifecycleState == "RECORDING" ||
                            currentSession?.lifecycleState == "STOPPING"
                        ) "Observation recovery/start requested."
                        else "Observation start requested."
                    }
                },
                onStop = {
                    if (currentSession?.lifecycleState == "RECORDING" || serviceStarting) {
                        startService(
                            Intent(this@MainActivity, ObservatoryService::class.java)
                                .setAction(ObservatoryService.ACTION_STOP)
                        )
                        message = "Observation stop requested."
                    } else if (serviceStopping) {
                        message = "Observation stop is already in progress."
                    } else message = "No active observation session."
                }
            )
        }
        val exportSession = sessions.firstOrNull { it.sessionId == exportSessionId }
        // This source set ships only as the canonical Horizon Observatory product.
        val productBrand = stringResource(R.string.studio_name)
        val currentSectionTitle = if (section == ABOUT_SECTION) {
            stringResource(R.string.about_title)
        } else {
            sectionTitle(section, productBrand)
        }
        val navDestinations = AppSectionRegistry.primaryDestinations
        val selectedNav = AppSectionRegistry.selectedPrimaryIndex(section)

        Scaffold(
            containerColor = HorizonColors.background,
            topBar = {
                InstrumentTopBar(
                    title = currentSectionTitle,
                    showBrand = section != ABOUT_SECTION,
                    active = latestIsActive,
                    analysisUpdating = analysisExecutionState == SessionAnalysisExecutionState.QUEUED ||
                        analysisExecutionState == SessionAnalysisExecutionState.RUNNING,
                    onOpenMore = { openMore() }
                )
            },
            bottomBar = {
                NavigationBar(
                    modifier = Modifier.navigationBarsPadding(),
                    containerColor = HorizonColors.instrument,
                    contentColor = HorizonColors.text,
                    tonalElevation = 0.dp
                ) {
                    listOf("Overview", "GNSS", "Fusion", "Sessions", "Pipeline").forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = selectedNav == index,
                            onClick = { navigateToSection(navDestinations[index]) },
                            icon = { NavigationGlyph(index = index) },
                            label = {
                                Text(
                                    label.uppercase(),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = HorizonColors.background,
                                selectedTextColor = HorizonColors.observed,
                                indicatorColor = HorizonColors.observed.copy(alpha = 0.16f),
                                unselectedIconColor = HorizonColors.muted,
                                unselectedTextColor = HorizonColors.muted
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (section) {
                    0 -> androidx.compose.runtime.CompositionLocalProvider(
                        LocalPredictedViews provides container.predictedViews
                    ) {
                        OverviewScreen(
                            session = currentSession,
                            analysis = analysis,
                            healthReport = gnssHealthReport,
                            cnoSamples = gnssCn0Samples(observations),
                            orientationSource = container.deviceOrientationSource,
                            declinationProvider = container.magneticDeclinationProvider,
                            isLive = latestIsActive,
                            observed = observedSky,
                            observerLat = observations.lastOrNull { it.type == "GNSS_FIX" }?.let { numericFieldLocal(it, "latitude") },
                            observerLon = observations.lastOrNull { it.type == "GNSS_FIX" }?.let { numericFieldLocal(it, "longitude") },
                            observerAlt = observations.lastOrNull { it.type == "GNSS_FIX" }?.let { numericFieldLocal(it, "altitude") },
                            message = message.takeUnless { it == "Ready" },
                            sessionControls = sessionControlsContent,
                            onOpenGnssHealth = { navigateToSection(AppSectionRegistry.GNSS_HEALTH) },
                            locationContinuity = {
                                LocationContinuityCard(
                                    onRequestPermissions = { permissionLauncher.launch(requestableWifiPermissions()) }
                                )
                            }
                        )
                    }
                    1 -> GnssScreen(
                        obs = observations,
                        analysis = analysis,
                        healthReport = gnssHealthReport,
                        orientationSource = container.deviceOrientationSource,
                        declinationProvider = container.magneticDeclinationProvider,
                        isLive = latestIsActive,
                        observedSky = observedSky,
                        onOpenHealth = { navigateToSection(AppSectionRegistry.GNSS_HEALTH) }
                    )
                    AppSectionRegistry.GNSS_HEALTH -> GnssHealthScreen(
                        session = currentSession,
                        analysis = analysis,
                        report = gnssHealthReport,
                        isLive = latestIsActive,
                        fusionTelemetry = gnssPanelFusionTelemetry,
                        sessionControls = sessionControlsContent
                    )
                    2 -> SessionScreen(
                        sessions = sessions,
                        selectedSession = selectedSessionForExport,
                        selectedSessionObservationCount = selectedSessionObservationCount,
                        managementMessage = sessionManagementMessage,
                        onSelectSession = { selectedSessionId = it },
                        onDeleteSession = { sessionId ->
                            uiScope.launch {
                                sessionManagementMessage = "Deleting session…"
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        container.sessionRepository.deleteSession(sessionId)
                                    }
                                }.onSuccess { deleted ->
                                    sessionManagementMessage = if (deleted) {
                                        "Session deleted."
                                    } else {
                                        "This session is active, acquiring, or no longer available and cannot be deleted."
                                    }
                                }.onFailure { failure ->
                                    sessionManagementMessage =
                                        "Session deletion failed: ${failure.message ?: failure.javaClass.simpleName}"
                                }
                            }
                        },
                        onExportSelectedSession = exportSelectedSession,
                        onExportFusionPackage = exportSelectedFusionPackage
                    )
                    3 -> SystemScreen(
                        session = latest,
                        capabilityJson = container.capabilityScanner.buildReport().json.toString(2)
                    )
                    4 -> MoreScreen(
                        onNavigate = { navigateToSection(it) },
                        hasCompletedSession = exportSession != null || sessions.any { it.lifecycleState == "COMPLETED" || it.lifecycleState == "CRASH_CLOSED" }
                    )
                    5 -> CellularScreen(observations, analysis)
                    6 -> SensorsScreen(observations, analysis)
                    7 -> TimelineScreen(observations, analysis)
                    8 -> DiagnosticsScreen(latest, container.capabilityScanner.buildReport().json.toString(2), analysis)
                    9 -> ExportScreen(
                        session = exportSession ?: selectedSessionForExport,
                        observations = exportObservations,
                        exportPath = exportPath,
                        exportStatus = exportStatus,
                        onGenerate = generateExport,
                        identityEntries = container.satelliteIdentityResolver.entryCount,
                        identityStatus = identityStatus,
                        onImportIdentity = { importIdentityLauncher.launch(arrayOf("*/*")) },
                        onReport = { sel ->
                            uiScope.launch {
                                exportStatus = "Building ${sel?.title ?: "all"} report …"
                                runCatching {
                                    val reportSession = exportSession ?: selectedSessionForExport ?: currentSession ?: sessions.firstOrNull()
                                    val reportObservationCount = reportSession?.let {
                                        withContext(Dispatchers.IO) { container.sessionRepository.countObservations(it.sessionId) }
                                    } ?: observations.size
                                    // Section reports are intentionally bounded to the same recent window used by the live UI.
                                    // The separate session ZIP remains the full, paged archive for the complete recording.
                                    val reportObs = if (reportSession != null) {
                                        withContext(Dispatchers.IO) {
                                            container.sessionRepository.getRecentPanelObservationsSnapshot(
                                                reportSession.sessionId,
                                                LIVE_OBSERVATION_PER_TYPE_LIMIT
                                            )
                                        }
                                    } else observations.takeLast(LIVE_OBSERVATION_PER_TYPE_LIMIT)
                                    val reportScope = when {
                                        reportSession == null -> "CURRENT_PER_TYPE_WINDOW"
                                        reportObs.size == reportObservationCount -> "FULL_SESSION"
                                        else -> "LATEST_PER_TYPE_WINDOW"
                                    }
                                    val reportSnapshot = reportSession?.let { session ->
                                        container.sessionAnalysisCoordinator.createSnapshot(
                                            sessionId = session.sessionId,
                                            lifecycleState = session.lifecycleState,
                                            observations = reportObs
                                        )
                                    }
                                    val reportInputObservations = reportSnapshot?.observations
                                        ?: java.util.Collections.unmodifiableList(ArrayList(reportObs))
                                    val reportAnalysis = if (reportSnapshot != null) {
                                        val request = container.sessionAnalysisCoordinator.begin(
                                            reportSnapshot,
                                            fusionEnabled = false,
                                            channel = "report"
                                        )
                                        try {
                                            withContext(Dispatchers.Default) {
                                                container.sessionAnalysisCoordinator.execute(request)?.analysis
                                                    ?: error("Report analysis was superseded before commit.")
                                            }
                                        } finally {
                                            container.sessionAnalysisCoordinator.cancel(request)
                                        }
                                    } else {
                                        withContext(Dispatchers.Default) {
                                            container.analysisEngine.analyze(reportInputObservations)
                                        }
                                    }
                                    val nowMs = System.currentTimeMillis()
                                    val predicted = if (sel == null || sel == horizon.observatory.export.ReportSection.PREDICTED) {
                                        val fix = reportInputObservations.lastOrNull { it.type == "GNSS_FIX" }
                                        horizon.observatory.export.buildPredictedReportData(
                                            container.satellitePredictionUseCase, reportAnalysis,
                                            fix?.let { numericFieldLocal(it, "latitude") },
                                            fix?.let { numericFieldLocal(it, "longitude") },
                                            fix?.let { numericFieldLocal(it, "altitude") },
                                            nowMs
                                        )
                                    } else null
                                    val identityHints = if (sel == null || sel == horizon.observatory.export.ReportSection.IDENTITY_HINTS) {
                                        val hintFix = reportInputObservations.lastOrNull { it.type == "GNSS_FIX" }
                                        horizon.observatory.export.buildIdentityHints(
                                            container.orbitDataSource, container.orbitPropagationEngine, reportAnalysis,
                                            reportInputObservations.lastOrNull { it.type == "GNSS_STATUS" }?.timestampUtcMs,
                                            hintFix?.let { numericFieldLocal(it, "latitude") },
                                            hintFix?.let { numericFieldLocal(it, "longitude") },
                                            hintFix?.let { numericFieldLocal(it, "altitude") }
                                        )
                                    } else null
                                    val integrity = if (sel == null || sel == horizon.observatory.export.ReportSection.INTEGRITY) {
                                        withContext(Dispatchers.Default) {
                                            horizon.observatory.analysis.integrity.GnssIntegrityIndicators.evaluate(
                                                horizon.observatory.analysis.integrity.IntegrityInputs.fromObservations(reportInputObservations)
                                            )
                                        }
                                    } else null
                                    val input = horizon.observatory.export.ReportInput(
                                        session = reportSession,
                                        observations = reportInputObservations,
                                        analysis = reportAnalysis,
                                        capabilityJson = container.capabilityScanner.buildReport().json.toString(2),
                                        antennaRecords = reportAnalysis.gnssDomain.antennaEvidence.map { container.exportEngine.antennaEvidenceJson(it) },
                                        generatedAtUtcMs = nowMs,
                                        predicted = predicted,
                                        identityHints = identityHints,
                                        integrity = integrity,
                                        sessionObservationCount = reportSession?.let { reportObservationCount },
                                        analysisScope = reportScope,
                                        inputWindowLimit = LIVE_OBSERVATION_PER_TYPE_LIMIT
                                    )
                                    withContext(Dispatchers.IO) {
                                        val dir = java.io.File(getExternalFilesDir(null) ?: filesDir, "reports").apply { mkdirs() }
                                        val name = "horizon_report_${sel?.slug ?: "all"}_${input.generatedAtUtcMs}.zip"
                                        horizon.observatory.export.ReportExporter.buildZip(
                                            java.io.File(dir, name),
                                            sel?.let { listOf(it) } ?: horizon.observatory.export.ReportSection.values().toList(),
                                            input
                                        ).also { horizon.observatory.export.ReportExporter.pruneOldReports(dir) }
                                    }
                                }.onSuccess {
                                    exportPath = it.absolutePath
                                    exportStatus = "Report ready: ${it.name} — use CHOOSE FOLDER & SAVE ZIP."
                                    message = "Report ready."
                                }.onFailure {
                                    exportStatus = "Report failed: ${it.message ?: it}"
                                    message = "Report export failed."
                                }
                            }
                        },
                        onSave = {
                            val path = exportPath
                            if (path == null) {
                                exportStatus = "Generate an export package first."
                            } else {
                                pendingSavePath = path
                                saveExportLauncher.launch(null)
                            }
                        }
                    )
                    10 -> LogsScreen(observations)
                    11 -> AntennaScreen(analysis.gnssDomain, observations.size)
                    NEURAL_LAB_SECTION -> horizon.neurallab.ui.NeuralLabScreen(
                        isImporting = neuralLabImporting,
                        summary = neuralLabImportSummary,
                        errorMessage = neuralLabImportError,
                        onImport = {
                            importGnssLoggerLauncher.launch(
                                arrayOf("text/csv", "text/plain", "application/vnd.ms-excel")
                            )
                        }
                    )
                    AppSectionRegistry.ENGINE_HUB -> {
                        EngineControlCenterScreen(
                            sessionActive = latestIsActive,
                            observationCount = pipelineEnvelope?.observationCount ?: observations.size,
                            fusionState = buildString {
                                append(fusionConnectionStatus.state.name)
                                pipelineEnvelope?.let { envelope ->
                                    append(" · ")
                                    append(fusionExecutionStateForDisplay.name)
                                    append(" · ")
                                    append(envelope.sessionId)
                                    append(" · ")
                                    append(envelope.windowVersion.take(12))
                                    if (currentObservationSnapshot?.version?.token != envelope.windowVersion) {
                                        append(" · STALE")
                                    }
                                }
                            },
                            fusionSnapshotAvailable = fusionDisplayDecision.showCommittedSnapshot,
                            onNavigate = { navigateToSection(it) }
                        )
                    }
                    AppSectionRegistry.SCIENCE -> ScienceHubScreen(
                        onNavigate = { navigateToSection(it) }
                    )
                    AppSectionRegistry.ORBITAL_SYSTEMS -> OrbitalSystemsPlaceholderScreen(
                        container = container,
                        onBackToScience = { navigateToSection(AppSectionRegistry.SCIENCE) }
                    )
                    12 -> FusionLabScreen(
                        primaryEnvelope = primaryEnvelopeForFusionUi,
                        emptySnapshot = emptyFusionSnapshot,
                        analysisRefreshing = analysisExecutionState == SessionAnalysisExecutionState.QUEUED ||
                            analysisExecutionState == SessionAnalysisExecutionState.RUNNING,
                        analysisExecutionState = fusionExecutionStateForDisplay,
                        analysisFailureMessage = analysisFailureMessage,
                        actionStatusMessage = fusionActionStatusMessage,
                        fusionEngineEnabled = fusionEngineEnabled,
                        fusionConnectionState = fusionConnectionStatus.state,
                        fusionConnectionDetail = fusionConnectionStatus.detail,
                        connectionActionInProgress = fusionConnectionActionInProgress,
                        onConnectFusion = {
                            if (!fusionConnectionActionInProgress) {
                                fusionConnectionActionInProgress = true
                                uiScope.launch {
                                    try {
                                        val next = withContext(Dispatchers.IO) { container.fusionConnectionController.connect() }
                                        fusionConnectionStatus = next
                                        fusionActionStatusMessage = next.detail
                                    } finally {
                                        fusionConnectionActionInProgress = false
                                    }
                                }
                            }
                        },
                        onDisconnectFusion = {
                            if (!fusionConnectionActionInProgress) {
                                fusionConnectionStatus = container.fusionConnectionController.beginDisconnect()
                                fusionConnectionActionInProgress = true
                                fusionActionStatusMessage = fusionConnectionStatus.detail
                                uiScope.launch {
                                    try {
                                        val next = withContext(Dispatchers.IO) { container.fusionConnectionController.persistDisconnectIntent() }
                                        fusionConnectionStatus = next
                                        fusionActionStatusMessage = next.detail
                                    } finally {
                                        fusionConnectionActionInProgress = false
                                    }
                                }
                            }
                        },
                        sessionActive = currentSession?.lifecycleState == "RECORDING",
                        radioScanUiState = radioScanUiState,
                        wifiScanPermissionGranted = wifiScanPermissionGranted,
                        bleScanPermissionGranted = bleScanPermissionGranted,
                        navigationOverlayEnabled = navigationOverlayEnabled,
                        continuityActive = continuitySnapshot.status == horizon.observatory.resilience.ContinuityServiceStatus.ACTIVE,
                        onToggleNavigationOverlay = { enabled ->
                            val continuityRequested = horizon.observatory.resilience.EmergencyNavigationController(this@MainActivity).enabled
                            if (enabled && !continuityRequested) {
                                message = "Enable Location Continuity first. The overlay is only available during an explicit foreground GNSS session."
                            } else if (enabled && !android.provider.Settings.canDrawOverlays(this@MainActivity)) {
                                startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:$packageName")
                                    )
                                )
                                message = "Grant display-over-other-apps permission, return to Fusion Lab, then tap Enable again."
                            } else {
                                startService(
                                    Intent(this@MainActivity, ObservatoryService::class.java)
                                        .setAction(ObservatoryService.ACTION_SET_NAVIGATION_OVERLAY)
                                        .putExtra(ObservatoryService.EXTRA_ENABLED, enabled)
                                )
                                message = if (enabled) "Navigation status overlay requested." else "Navigation status overlay disabled."
                            }
                        },
                        automaticAssistanceRefreshEnabled = automaticAssistanceRefreshEnabled,
                        assistanceRequestStatus = assistanceRequestStatus,
                        assistanceRequestInProgress = assistanceRequestInProgress,
                        assistanceRequestLastAttemptUtc = lastAssistanceAttemptUtcMs?.let(::formatUtc) ?: "NOT ATTEMPTED",
                        onToggleAutomaticAssistanceRefresh = { enabled ->
                            automaticAssistanceRefreshEnabled = enabled
                            assistanceRequestStatus = if (enabled) {
                                "Opted in for this app session: at most one automatic PSDS attempt at a user-started recording start. The opt-in resets after a full app relaunch. Manual and automatic requests share a persisted 30-minute cooldown; no periodic polling."
                            } else "Automatic PSDS request disabled."
                        },
                        onRequestAssistanceRefresh = {
                            dispatchPsdsRequest("MANUAL")
                        },
                        onShareCoordinates = { coordinates ->
                            runCatching {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, coordinates)
                                }
                                startActivity(Intent.createChooser(sendIntent, "Share receiver coordinates"))
                            }.onSuccess {
                                message = "Coordinate share sheet opened by explicit user action."
                            }.onFailure {
                                message = "Unable to open coordinate share sheet: ${it.message ?: it}"
                            }
                        },
                        onRequestWifiPermissions = {
                            permissionLauncher.launch(requestableWifiPermissions())
                        },
                        onRequestBlePermissions = {
                            permissionLauncher.launch(requestableBlePermissions())
                        },
                        onStartRadioScan = {
                            if (RadioScanPermissionPolicy.canStart(
                                    sessionActive = currentSession?.lifecycleState == "RECORDING",
                                    wifiPermissionGranted = wifiScanPermissionGranted,
                                    blePermissionGranted = bleScanPermissionGranted
                                )
                            ) {
                                startService(Intent(this@MainActivity, ObservatoryService::class.java).setAction(ObservatoryService.ACTION_START_RADIO_SCAN))
                                message = "Bounded radio scan requested; each adapter reports its own outcome."
                            } else {
                                message = "Start a recording session and grant at least one radio's required permission before scanning."
                            }
                        },
                        onStopRadioScan = {
                            startService(Intent(this@MainActivity, ObservatoryService::class.java).setAction(ObservatoryService.ACTION_STOP_RADIO_SCAN))
                            message = "Radio scan stop requested."
                        },
                    )
                    ABOUT_SECTION -> AboutScreen()
                    GUIDE_SECTION -> GuideScreen()
                    PERMISSIONS_SECTION -> PermissionsScreen(
                        apiLevel = Build.VERSION.SDK_INT,
                        fineLocationGranted = hasFineLocationPermission(),
                        coarseLocationGranted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
                        phoneStateGranted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED,
                        activityRecognitionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED,
                        bleScanGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED,
                        bleConnectGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED,
                        notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
                        overlayGranted = android.provider.Settings.canDrawOverlays(this@MainActivity),
                        wifiReady = wifiScanPermissionGranted,
                        locationServicesEnabled = isLocationServicesEnabled(),
                        onRequestFineLocation = { permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                        onRequestPhoneState = { permissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE)) },
                        onRequestActivityRecognition = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) permissionLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                        },
                        onRequestBle = { permissionLauncher.launch(requestableBlePermissions()) },
                        onRequestNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        },
                        onOpenOverlaySettings = {
                            runCatching {
                                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
                            }.onFailure { message = "Android could not open overlay settings: ${it.message ?: it}" }
                        },
                        onOpenBatterySettings = {
                            runCatching {
                                startActivity(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = android.net.Uri.fromParts("package", packageName, null)
                                    }
                                )
                            }.onFailure { message = "Android could not open battery settings: ${it.message ?: it}" }
                        }
                    )
                }
            }
        }
    }

    private fun gnssCn0Samples(observations: List<ObservationEntity>): List<Double> =
        observations.asSequence()
            .filter { it.type == "GNSS_RAW_MEASUREMENT" }
            .mapNotNull { row -> numericField(row, "cn0DbHz") }
            .filter { it.isFinite() }
            .toList()
            .takeLast(PanelScopePolicy.OVERVIEW_CN0_SAMPLE_LIMIT)

    private fun cellularRsrpSamples(observations: List<ObservationEntity>): List<Double> =
        observations.asSequence()
            .filter { it.type == "CELLULAR_INFO" }
            .mapNotNull { row ->
                numericField(row, "rsrp", "ssRsrp")
            }
            .filter { it.isFinite() }
            .toList()
            .takeLast(PanelScopePolicy.CELLULAR_RSRP_SAMPLE_LIMIT)

    private fun numericField(row: ObservationEntity, vararg keys: String): Double? {
        fun read(jsonText: String): Double? = runCatching {
            val json = JSONObject(jsonText)
            keys.firstNotNullOfOrNull { key ->
                when (val value = json.opt(key)) {
                    is Number -> value.toDouble()
                    else -> null
                }
            }
        }.getOrNull()
        return read(row.rawPayloadJson) ?: read(row.normalizedPayloadJson)
    }

    private fun recordAssistanceRequestForAudit(
        result: horizon.observatory.acquisition.gnss.AssistedDataRequestResult
    ) {
        val status = result.status.name
        val intent = Intent(this, ObservatoryService::class.java)
            .setAction(ObservatoryService.ACTION_RECORD_ASSISTANCE_COMMAND)
            .putExtra(ObservatoryService.EXTRA_ASSISTANCE_COMMAND, result.kind.androidCommand)
            .putExtra(ObservatoryService.EXTRA_ASSISTANCE_STATUS, status)
            .putExtra(ObservatoryService.EXTRA_ASSISTANCE_DETAIL, result.detail)
            .putExtra(ObservatoryService.EXTRA_ASSISTANCE_ATTEMPTED_AT_UTC_MS, result.attemptedAtUtcMs)
        result.providerReturnValue?.let {
            intent.putExtra(ObservatoryService.EXTRA_ASSISTANCE_PROVIDER_RETURN_VALUE, it)
        }
        startService(intent)
    }

    companion object {
        private const val DEFAULT_COPY_BUFFER = 64 * 1024
        private const val LIVE_OBSERVATION_PER_TYPE_LIMIT = RECENT_OBSERVATION_PER_TYPE_LIMIT
        }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasFineLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isLocationServicesEnabled(): Boolean {
        val manager = getSystemService(android.location.LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.isLocationEnabled
        } else {
            manager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
                manager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun hasWifiScanPermissions() =
        hasFineLocationPermission() &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_WIFI_STATE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CHANGE_WIFI_STATE) == PackageManager.PERMISSION_GRANTED

    private fun hasBleScanPermissions() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        hasFineLocationPermission()
    }

    private fun requestableWifiPermissions(): Array<String> =
        if (hasFineLocationPermission()) emptyArray() else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun requestableBlePermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
            .toTypedArray()
    } else {
        requestableWifiPermissions()
    }

}

private fun sectionTitle(section: Int, @Suppress("UNUSED_PARAMETER") brand: String = "HORIZON // OBSERVATORY"): String = when (section) {
    0 -> "Horizon Observatory"
    1 -> "GNSS OBSERVATORY"
    2 -> "SESSION HISTORY"
    3 -> "SYSTEM & CAPABILITIES"
    4 -> "MORE"
    5 -> "CELLULAR OBSERVATORY"
    6 -> "SENSOR OBSERVATORY"
    7 -> "EVIDENCE TIMELINE"
    8 -> "DIAGNOSTICS"
    9 -> "EXPORT CENTER"
    10 -> "INTERNAL LOG"
    11 -> "ANTENNA OBSERVATORY"
    AppSectionRegistry.GNSS_HEALTH -> "GNSS HEALTH & CONTROLS"
    12 -> "FUSION LAB"
    ABOUT_SECTION -> "ABOUT"
    GUIDE_SECTION -> "TUTORIAL & USER GUIDE"
    PERMISSIONS_SECTION -> "PERMISSIONS & BATTERY"
    NEURAL_LAB_SECTION -> "NEURAL LAB // RAW INTAKE"
    AppSectionRegistry.ENGINE_HUB -> "ENGINE CONTROL CENTER"
    AppSectionRegistry.SCIENCE -> "SCIENCE HUB"
    AppSectionRegistry.ORBITAL_SYSTEMS -> "ORBITAL SYSTEMS"
    else -> "Horizon Observatory"
}

/**
 * Navigation glyphs are deliberately decorative: NavigationBarItem owns the
 * accessible destination name through its visible label.
 */
@Composable
private fun NavigationGlyph(index: Int) {

    val color = androidx.compose.material3.LocalContentColor.current
    Canvas(
        Modifier.size(24.dp)
    ) {
        val line = 1.8.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        val small = size.minDimension * 0.24f
        val large = size.minDimension * 0.39f
        when (index) {
            0 -> {
                drawCircle(color, large, center, style = Stroke(line))
                val horizon = Path().apply {
                    moveTo(center.x - large, center.y + large * 0.15f)
                    lineTo(center.x - small, center.y + large * 0.15f)
                    lineTo(center.x, center.y - small * 0.15f)
                    lineTo(center.x + small, center.y + large * 0.15f)
                    lineTo(center.x + large, center.y + large * 0.15f)
                }
                drawPath(horizon, color, style = Stroke(line))
            }
            1 -> {
                drawCircle(color, small, center, style = Stroke(line))
                drawCircle(color, large, center, style = Stroke(line))
                drawLine(color, Offset(center.x - large, center.y), Offset(center.x + large, center.y), line)
                drawLine(color, Offset(center.x, center.y - large), Offset(center.x, center.y + large), line)
            }
            2 -> {
                val nodes = listOf(
                    Offset(center.x, center.y - large * 0.75f),
                    Offset(center.x - large * 0.7f, center.y + large * 0.45f),
                    Offset(center.x + large * 0.7f, center.y + large * 0.45f)
                )
                nodes.forEach { drawLine(color, center, it, line) }
                drawCircle(color, small * 0.7f, center)
                nodes.forEach { drawCircle(color, line * 2f, it) }
            }
            3 -> {
                drawCircle(color, large, center, style = Stroke(line))
                drawLine(color, center, Offset(center.x, center.y - small), line)
                drawLine(color, center, Offset(center.x + small * 0.8f, center.y + small * 0.5f), line)
            }
            else -> {
                val orbitSize = androidx.compose.ui.geometry.Size(
                    width = large * 2f,
                    height = large * 0.72f,
                )
                val orbitTopLeft = Offset(center.x - large, center.y - orbitSize.height / 2f)
                rotate(0f, pivot = center) {
                    drawOval(color, topLeft = orbitTopLeft, size = orbitSize, style = Stroke(line))
                }
                rotate(60f, pivot = center) {
                    drawOval(color, topLeft = orbitTopLeft, size = orbitSize, style = Stroke(line))
                }
                rotate(-60f, pivot = center) {
                    drawOval(color, topLeft = orbitTopLeft, size = orbitSize, style = Stroke(line))
                }
                drawCircle(color, line * 1.6f, center)
            }
        }
    }
}

@Composable
private fun SessionControls(
    session: SessionEntity?,
    serviceStarting: Boolean,
    serviceStopping: Boolean,
    onPermissions: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val active = session?.lifecycleState == "RECORDING" ||
        session?.lifecycleState == "STOPPING" ||
        serviceStarting ||
        serviceStopping
    val canCreateSession = !active && (session == null ||
        session.lifecycleState == "COMPLETED" ||
        session.lifecycleState == "CRASH_CLOSED")
    val stateLabel = when {
        serviceStopping && session?.lifecycleState != "STOPPING" -> "STOPPING"
        serviceStarting && session?.lifecycleState != "RECORDING" -> "STARTING"
        else -> session?.lifecycleState ?: "NO SESSION"
    }
    Card3D(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            val inlineActions = sessionControlsUseInlineActions(maxWidth.value, fontScale)
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("SESSION CONTROL", style = MaterialTheme.typography.labelSmall)
                        Text(stateLabel, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        if (active) "ACTIVE" else "IDLE",
                        color = if (active) HorizonColors.observed else HorizonColors.muted,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (inlineActions) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onStart,
                            enabled = canCreateSession,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(if (canCreateSession) "CREATE SESSION" else "SESSION BUSY", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onStop,
                            enabled = active,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("STOP", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onPermissions,
                            modifier = Modifier.weight(1.2f).heightIn(min = 48.dp)
                                .semantics { contentDescription = "Manage app permissions" }
                        ) {
                            Text("PERMS", maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onStart,
                            enabled = canCreateSession,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(if (canCreateSession) "CREATE SESSION" else "SESSION BUSY", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onStop,
                            enabled = active,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("STOP", maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = onPermissions,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { contentDescription = "Manage app permissions" }
                    ) {
                        Text("PERMISSIONS", maxLines = 1, softWrap = false)
                    }
                }
                Text(
                    when {
                        canCreateSession -> "Creates a saved session and starts acquisition through the existing recording service."
                        active -> "Stop the active session before creating another."
                        else -> "Session lifecycle is ${session?.lifecycleState ?: "UNKNOWN"}; wait for it to close before creating another."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = HorizonColors.muted
                )
            }
        }
    }
}

@Composable
private fun MoreScreen(onNavigate: (Int) -> Unit, hasCompletedSession: Boolean) {
    var showMicrocontroller by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showMicrocontroller) { showMicrocontroller = false }
    if (showMicrocontroller) {
        MicrocontrollerControlScreen(onBack = { showMicrocontroller = false })
        return
    }

    val aboutTitle = stringResource(R.string.about_destination)
    val aboutSummary = stringResource(R.string.about_destination_summary)
    val destinations = listOf(
        MICROCONTROLLER_MENU_ITEM to ("Microcontroller Link" to "ESP32-WROOM USB Host control, framed serial diagnostics and board capabilities"),
        3 to ("System & Capabilities" to "Device identity, runtime capabilities and environment diagnostics"),
        5 to ("Cellular" to "Serving and neighboring cell observations"),
        6 to ("Sensors" to "Runtime-discovered sensor observations"),
        7 to ("Timeline" to "Chronological evidence stream"),
        8 to ("Diagnostics" to "Capabilities, integrity and runtime diagnostics"),
        9 to ("Export" to if (hasCompletedSession) "Verified session package and save" else "Export requires a completed session"),
        10 to ("Internal Log" to "Persisted system and error events for the current session"),
        11 to ("Antenna" to "GNSS antenna evidence and observed receiver context"),
        AppSectionRegistry.GNSS_HEALTH to ("GNSS Health & Controls" to "Current-window diagnostic candidates, tracking/freshness evidence and delivery counters"),
        GUIDE_SECTION to ("Tutorial & User Guide" to "Application workflow, scientific terminology and section-by-section instructions"),
        PERMISSIONS_SECTION to ("Permissions & Battery" to "Feature-specific Android access, runtime status and power behavior"),
        ABOUT_SECTION to (aboutTitle to aboutSummary)
    )
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("OBSERVATORY MODULES", style = MaterialTheme.typography.titleMedium)
                    Text("Overview, GNSS, Fusion, Sessions and Science are the primary work areas. Additional observatories, diagnostics, exports, guidance and permissions are grouped here.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        items(destinations, key = { it.first }) { (target, content) ->
            OutlinedButton(
                onClick = {
                    if (target == MICROCONTROLLER_MENU_ITEM) showMicrocontroller = true else onNavigate(target)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                    Text(content.first, fontWeight = FontWeight.SemiBold)
                    Text(content.second, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun StableInfoCard(
    title: String,
    collapsedHeight: Int = 200,
    content: @Composable () -> Unit
) {
    var detailsOpen by remember { mutableStateOf(false) }
    val previewScrollState = rememberScrollState()
    val detailScrollState = rememberScrollState()
    Card(
        modifier = Modifier.fillMaxWidth().height(collapsedHeight.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = { detailsOpen = true }) {
                    Text("VIEW DETAILS")
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(previewScrollState),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                if (detailsOpen) {
                    Text("Full panel details are open in the expanded view.")
                } else {
                    content()
                }
            }
        }
    }
    if (detailsOpen) {
        Dialog(onDismissRequest = { detailsOpen = false }) {
            Card(
                modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp).heightIn(min = 280.dp, max = 560.dp),
                colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
            ) {
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedButton(onClick = { detailsOpen = false }) { Text("CLOSE") }
                    }
                    Column(
                        Modifier.weight(1f).verticalScroll(detailScrollState),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(name: String, purpose: String, status: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
        Text(purpose, style = MaterialTheme.typography.bodySmall)
        Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AboutScreen() {
    val bidiFormatter = android.text.BidiFormatter.getInstance()
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            StableInfoCard("HORIZON OBSERVATORY // IDENTITY", collapsedHeight = 220) {
                BrandMark(size = BrandMarkSize.Regular, emphasis = BrandMarkEmphasis.Accent)
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Ltr))
                Text(
                    "A local, multi-sensor GNSS and radio-observation instrument for engineering investigation, field diagnostics and evidence review.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(stringResource(R.string.about_version, bidiFormatter.unicodeWrap(BuildConfig.VERSION_NAME)))
                Text(stringResource(R.string.about_build, bidiFormatter.unicodeWrap(BuildConfig.VERSION_CODE.toString()), bidiFormatter.unicodeWrap(BuildConfig.BUILD_TYPE)))
            }
        }
        item {
            StableInfoCard("HOW THE APPLICATION OPERATES", collapsedHeight = 230) {
                Text("Acquisition adapters receive Android GNSS, telephony, Wi-Fi, Bluetooth and device-sensor callbacks or scan results.")
                Text("Typed observations are timestamped, assigned source/provenance metadata, passed through the persistence pipeline and stored in the local session database.")
                Text("The analysis coordinator creates an immutable, bounded observation snapshot. Domain analysis and the optional Fusion Engine consume that snapshot and publish separate derived results.")
                Text("The Fusion Engine is an in-process analysis module. It is not a separate radio, a cloud service, a receiver firmware component or a network connection.")
            }
        }
        item {
            StableInfoCard("PROCESS LIFECYCLE & ENDURANCE", collapsedHeight = 230) {
                Text("Recording uses a user-started location foreground service. A foreground service reduces background restrictions but does not make the process immune to force-stop, reboot, OEM policy, thermal/resource pressure or operating-system process death. Android Doze can suspend Wi-Fi scans even while the app has a foreground service.")
                Text("The recording service uses non-sticky restart semantics. On the next app launch, unfinished READY, RECORDING or STOPPING sessions are reconciled as CRASH_CLOSED and remain selectable for export. Observations not persisted before process death cannot be reconstructed.")
                Text("Fusion analysis consumes a bounded snapshot of up to 512 rows per observed type. Live UI refresh is coalesced to at most 2 Hz, and large outlier/finding lists are capped in the on-screen view; these UI limits do not truncate the underlying acquisition or session archive.")
                Text("A process closure is not, by itself, proof of an application exception. A device logcat/bug report is required to distinguish a fatal crash, ANR, force-stop, system reclaim or OEM power policy.")
            }
        }
        item {
            StableInfoCard("SCIENTIFIC SCOPE & LIMITATIONS", collapsedHeight = 230) {
                Text("Raw GNSS measurements, receiver fixes, derived features and Fusion findings are distinct evidence classes. A derived range is not automatically a corrected physical range.")
                Text("The current Fusion stage performs evidence extraction, temporal association and robust deviation analysis. It does not produce a validated position/velocity/time solution, covariance, protection level or calibrated probability.")
                Text("Android may cache or throttle Wi-Fi and cellular observations. A PSDS provider command is not proof that assistance data was downloaded, injected or consumed.")
                Text("This application is not an aviation-certified receiver, a certified interference detector or a safety-critical navigation system.")
            }
        }
        item {
            StableInfoCard("DATA, EXPORTS & USER CONTROL", collapsedHeight = 210) {
                Text("Observation sessions are persisted locally. The user chooses when to start and stop acquisition, which session to export and where to save an archive.")
                Text("The optional orbit-catalog fetcher performs public HTTPS GET requests to the configured catalog URL. Its implementation sends no cookies, credentials, device data or observation data; live endpoint execution remains a separate verification item.")
                Text("PSDS is a provider command, not an app-managed download. It does not establish that any network transfer occurred.")
                Text("The exported read-only latest-location provider is protected by a signature-level permission; only same-certificate companion apps can read it.")
                Text("Session archives include integrity metadata and checksums. Fusion Packages describe the selected analysis input scope and omit raw observation payloads and radio identity fields.")
                Text("A report or package must identify whether it covers a full session or a bounded recent window. Missing or unsupported evidence is not silently converted into a positive identification.")
            }
        }
    }
}

@Composable
private fun GuideScreen() {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            StableInfoCard("QUICK START // RECOMMENDED WORKFLOW", collapsedHeight = 230) {
                Text("1. Open Permissions & Battery and grant only the access needed for the features you intend to use.")
                Text("2. Start a recording session from the session controls. Keep the foreground notification visible while recording.")
                Text("3. Use Overview for a concise status view and GNSS for receiver, satellite and raw-measurement evidence.")
                Text("4. Open Fusion and explicitly enable the Fusion Engine. The last committed result remains visible while a newer per-type bounded window is analyzed.")
                Text("5. Request Wi-Fi/BLE scans only when needed. Each adapter reports its own permission, request and result state.")
                Text("6. PSDS is optional. A provider request is an attempt, not a delivery confirmation.")
                Text("7. Stop the session, select it in Sessions, then choose Export Selected Session or Export Fusion Package.")
            }
        }
        item {
            StableInfoCard("OVERVIEW & GNSS", collapsedHeight = 230) {
                Text("Overview summarizes the active session, source freshness and high-level evidence. It is a status view, not a substitute for source-level inspection.")
                Text("GNSS exposes satellite status, raw measurements, receiver clock evidence, antenna observations and navigation-message availability when Android provides them.")
                Text("C/N₀ is carrier-to-noise density ratio in dB-Hz. Doppler is a frequency/range-rate observable. ADR is accumulated delta range; it is not automatically a validated carrier-phase solution.")
                Text("Pseudorange is a code-based measurement with receiver/satellite clock, atmosphere, multipath and hardware effects. Do not interpret an uncorrected pseudorange as ground-truth distance.")
            }
        }
        item {
            StableInfoCard("CELLULAR, WI-FI, BLUETOOTH & SENSORS", collapsedHeight = 230) {
                Text("Cellular observations include serving/neighbor cell information and signal metrics when the modem and Android permission model expose them. Android may rate-limit requests or return cached cell information.")
                Text("Wi-Fi scan results can be throttled and may be cached or not uniquely attributable to the latest request. Android documents a foreground-app limit of four scans per two minutes on Android 9+; all background apps combined are limited to one scan per 30 minutes. A rejected request or cached result is not proof that no access points exist.")
                Text("The app performs a user-triggered bounded Wi-Fi request and records request lifecycle separately from result count. WifiManager.startScan() was deprecated in API 28 and may be removed in a future platform release. Android 10+ scan-completion broadcasts are device-wide, so results after a request are not exclusively attributable to this app. The platform's scan-throttling policy cannot be bypassed by granting more permissions.")
                Text("BLE scanning is bounded and opt-in. The adapter intentionally omits device addresses, names and raw manufacturer payloads from the observation projection. Because BLUETOOTH_SCAN is declared with neverForLocation, Android may filter some beacon types; a zero-result window does not prove that no BLE devices are nearby.")
                Text("ACTIVITY_RECOGNITION is needed for step-detection/counter APIs on supported Android versions; ordinary accelerometer/gyroscope samples do not use that runtime permission.")
            }
        }
        item {
            StableInfoCard("FUSION ENGINE // INTERPRETATION", collapsedHeight = 230) {
                Text("Fusion consumes a bounded, session-scoped observation snapshot. It extracts typed features, associates observations over time and emits findings only when the evidence rules are met.")
                Text("An association means observations satisfy the implemented temporal/feature rules; it does not prove a common physical cause or common transmitter.")
                Text("Abstention means the available evidence did not meet the current support requirements. It is not a negative detection.")
                Text("The current engine does not calculate a calibrated uncertainty covariance, confidence interval, posterior probability, PVT solution or protection level. Treat robust deviation scores as descriptive statistics.")
            }
        }
        item {
            StableInfoCard("PSDS, SESSIONS & EXPORT", collapsedHeight = 230) {
                Text("PSDS is a provider-specific GNSS assistance request. The public command result cannot confirm download, injection or subsequent use. The control does not erase aiding data. Automatic mode is opt-in for the current app session and resets after a full relaunch. It acts only at user-started recording; manual and automatic requests share a persisted 30-minute cooldown, with no periodic polling.")
                Text("Sessions keeps persisted recordings. Select a closed session before exporting to avoid presenting a moving snapshot as a final archive.")
                Text("Export Selected Session creates the persisted session archive. Export Fusion Package recomputes a bounded Fusion result for that selected session and records whether the input was the full session or a recent window.")
                Text("A successful archive integrity check validates the generated package; it does not validate the scientific truth of every measurement.")
            }
        }
        item {
            StableInfoCard("TECHNICAL TERMS & EVIDENCE STATES", collapsedHeight = 230) {
                Text("RAW: received from an Android/provider source. DERIVED: computed from raw observations under a named algorithm. ASSOCIATED: linked by explicit temporal/feature rules. FINDING: a rule-supported analytical statement.")
                Text("ABSTAINED: insufficient or unsupported evidence. UNKNOWN: the source or object could not be classified. STALE: a prior observation exists but is outside the freshness policy. UNAVAILABLE: the platform/API does not expose the requested information.")
                Text("Ingress time is the app's monotonic persistence-order timestamp. Source time is supplied by the originating sensor/provider and may arrive out of order across asynchronous sources.")
                Text("A GNSS fix is a receiver/provider solution. It is not the same thing as a raw satellite measurement, a derived pseudorange or a validated independent reference position.")
            }
        }
    }
}

@Composable
private fun PermissionsScreen(
    apiLevel: Int,
    fineLocationGranted: Boolean,
    coarseLocationGranted: Boolean,
    phoneStateGranted: Boolean,
    activityRecognitionGranted: Boolean,
    bleScanGranted: Boolean,
    bleConnectGranted: Boolean,
    notificationsGranted: Boolean,
    overlayGranted: Boolean,
    wifiReady: Boolean,
    locationServicesEnabled: Boolean,
    onRequestFineLocation: () -> Unit,
    onRequestPhoneState: () -> Unit,
    onRequestActivityRecognition: () -> Unit,
    onRequestBle: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            StableInfoCard("LOCATION & GNSS", collapsedHeight = 230) {
                PermissionRow("ACCESS_FINE_LOCATION", "Required for raw GNSS measurements and precise location-derived observations; also used by Wi-Fi scan results.", if (fineLocationGranted) "GRANTED" else "NOT GRANTED")
                PermissionRow("ACCESS_COARSE_LOCATION", "Approximate-location fallback. It is not sufficient for the app's raw GNSS measurement workflow.", if (coarseLocationGranted) "GRANTED" else "NOT GRANTED")
                PermissionRow("SYSTEM LOCATION SERVICES", "Android Location must be enabled for GNSS and the current Wi-Fi scan API.", if (locationServicesEnabled) "ENABLED" else "DISABLED")
                PermissionRow("ACCESS_BACKGROUND_LOCATION", "Not declared. Horizon does not request silent background location access.", "NOT REQUESTED BY DESIGN")
                if (!fineLocationGranted) Button(onClick = onRequestFineLocation) { Text("REQUEST LOCATION ACCESS") }
            }
        }
        item {
            StableInfoCard("WI-FI SCANNING", collapsedHeight = 210) {
                PermissionRow("ACCESS_WIFI_STATE", "Manifest-declared normal permission used to inspect Wi-Fi scan state.", "NORMAL · NO RUNTIME PROMPT")
                PermissionRow("CHANGE_WIFI_STATE", "Manifest-declared normal permission used to request a Wi-Fi scan.", "NORMAL · NO RUNTIME PROMPT")
                PermissionRow(
                    "ACCESS_FINE_LOCATION",
                    "Required by WifiManager.startScan()/getScanResults() on modern Android; Location services must also be enabled.",
                    when {
                        !fineLocationGranted -> "NOT GRANTED"
                        !locationServicesEnabled -> "LOCATION SERVICES DISABLED"
                        wifiReady -> "READY"
                        else -> "NOT READY"
                    }
                )
                Text("NEARBY_WIFI_DEVICES is not requested because this adapter uses scan APIs that retain the fine-location requirement.")
                if (!fineLocationGranted) Button(onClick = onRequestFineLocation) { Text("REQUEST LOCATION FOR WI-FI SCANS") }
            }
        }
        item {
            StableInfoCard("CELLULAR OBSERVATIONS", collapsedHeight = 210) {
                PermissionRow("ACCESS_FINE_LOCATION", "Required for location-sensitive cell information returned by Android telephony APIs.", if (fineLocationGranted) "GRANTED" else "NOT GRANTED")
                PermissionRow("READ_PHONE_STATE", "Optional runtime access used for telephony state/cell-info callback paths. Android may still rate-limit or cache cell information.", if (phoneStateGranted) "GRANTED" else "NOT GRANTED")
                if (!phoneStateGranted && apiLevel >= 23) Button(onClick = onRequestPhoneState) { Text("REQUEST PHONE-STATE ACCESS") }
            }
        }
        item {
            StableInfoCard("BLUETOOTH LOW-ENERGY SCANNING", collapsedHeight = 210) {
                if (apiLevel >= 31) {
                    PermissionRow("BLUETOOTH_SCAN", "Runtime permission for bounded BLE scanning. The manifest asserts neverForLocation because this adapter does not derive physical location; Android may filter some beacon types under this assertion.", if (bleScanGranted) "GRANTED · NEVER-FOR-LOCATION" else "NOT GRANTED")
                    PermissionRow("BLUETOOTH_CONNECT", "Runtime permission used by the adapter to access the Bluetooth adapter on Android 12+.", if (bleConnectGranted) "GRANTED" else "NOT GRANTED")
                    if (!bleScanGranted || !bleConnectGranted) Button(onClick = onRequestBle) { Text("REQUEST BLUETOOTH ACCESS") }
                } else {
                    PermissionRow("BLUETOOTH / BLUETOOTH_ADMIN", "Legacy manifest permissions on Android 11 and earlier; location permission is also required for BLE scan results.", "LEGACY PERMISSION PATH")
                    PermissionRow("ACCESS_FINE_LOCATION", "Required for legacy BLE scan results.", if (fineLocationGranted) "GRANTED" else "NOT GRANTED")
                }
            }
        }
        item {
            StableInfoCard("MOTION SENSORS & NOTIFICATIONS", collapsedHeight = 220) {
                PermissionRow("ACTIVITY_RECOGNITION", "Runtime permission for step detector/counter sensor APIs on Android 10+; not required for ordinary accelerometer/gyroscope samples.", if (apiLevel < 29) "NOT REQUIRED ON THIS API LEVEL" else if (activityRecognitionGranted) "GRANTED" else "NOT GRANTED")
                if (apiLevel >= 29 && !activityRecognitionGranted) Button(onClick = onRequestActivityRecognition) { Text("REQUEST ACTIVITY RECOGNITION") }
                PermissionRow("POST_NOTIFICATIONS", "Android 13+ runtime permission controls notification-drawer visibility. If denied, a qualifying foreground service can still run; its notification is hidden from the drawer, while Android continues to show the active service in Task Manager. This is not a permission to collect GNSS.", if (apiLevel < 33) "NOT REQUIRED ON THIS API LEVEL" else if (notificationsGranted) "GRANTED" else "NOT GRANTED")
                if (apiLevel >= 33 && !notificationsGranted) Button(onClick = onRequestNotifications) { Text("REQUEST NOTIFICATION PERMISSION") }
                PermissionRow("FOREGROUND_SERVICE / FOREGROUND_SERVICE_LOCATION", "Manifest-declared normal permissions required for the location foreground service. Android 14+ checks the location service type, location runtime grant and enabled system Location services.", "DECLARED · NO RUNTIME PROMPT")
                Text("Start recording from the visible app UI. Android 12+ restricts starting foreground services from the background; Android 14+ applies while-in-use location checks. ACCESS_BACKGROUND_LOCATION is deliberately not requested, so Horizon does not promise silent background starts.")
            }
        }
        item {
            StableInfoCard("NETWORK ACCESS // OPTIONAL ORBIT CATALOG", collapsedHeight = 210) {
                PermissionRow("INTERNET", "Manifest-declared normal permission used by the optional orbit-catalog fetcher; no runtime prompt is shown.", "DECLARED · NO RUNTIME PROMPT")
                Text("The fetcher uses public HTTPS GET, sends no cookies, credentials, device or observation data, and rejects redirects. Live requests to the configured endpoint remain unverified in this build.")
                Text("Internet access is not required for local GNSS acquisition, local session persistence or the in-process Fusion Engine.")
            }
        }
        item {
            StableInfoCard("OVERLAY, PSDS & BATTERY POLICY", collapsedHeight = 250) {
                PermissionRow("SYSTEM_ALERT_WINDOW", "Special app access used only by the optional Navigation Companion overlay. Not required for GNSS capture or Fusion.", if (overlayGranted) "ALLOWED" else "NOT ALLOWED")
                if (!overlayGranted) OutlinedButton(onClick = onOpenOverlaySettings) { Text("OPEN OVERLAY SETTINGS") }
                PermissionRow("ACCESS_LOCATION_EXTRA_COMMANDS", "Manifest-declared normal permission for provider-specific location commands such as the best-effort PSDS request. It does not confirm data delivery.", "DECLARED · NO RUNTIME PROMPT")
                PermissionRow("READ_RESILIENT_LOCATION", "Signature-level custom permission protects the exported, read-only latest-location provider. Only apps signed with the same certificate can read its snapshot.", "SIGNATURE-RESTRICTED · NO RUNTIME PROMPT")
                PermissionRow("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "Not declared and not requested. A battery-optimization exemption is not a prerequisite for Fusion or a correctly configured user-started location foreground service.", "NOT REQUESTED BY DESIGN")
                PermissionRow("WAKE_LOCK", "No additional wake-lock permission is requested by the current manifest.", "NOT DECLARED")
                Text("Battery behavior: recording uses a user-started, visible location foreground service. Wi-Fi/BLE scans are bounded and opt-in; Android Doze can suspend Wi-Fi scans while the device is stationary, unplugged and screen-off, even when a foreground service is active. Fusion analysis runs only while its section is active and the engine is enabled; it does not run background polling.")
                OutlinedButton(onClick = onOpenBatterySettings) { Text("OPEN APP BATTERY SETTINGS") }
            }
        }
        item {
            StableInfoCard("FUSION ENGINE // PERMISSION SUMMARY", collapsedHeight = 190) {
                Text("The Fusion Engine has no separate Android runtime permission. It processes observations already acquired and persisted by the source adapters.")
                Text("Its data access depends on the source features enabled by the user: GNSS/location, cellular, BLE, Wi-Fi and optional motion sensors. Denying one source permission removes that source's evidence; it should not disable unrelated sources.")
                Text("Do not grant unrelated permissions or disable system battery optimization merely to make the Fusion screen appear active.")
            }
        }
    }
}

@Composable
private fun SystemScreen(session: SessionEntity?, capabilityJson: String) {
    // Device identity is available even before the first recording session. A missing
    // SessionEntity must not make the current device look UNKNOWN.
    val deviceDisplay = deviceIdentityDisplay(
        recordedManufacturer = session?.deviceManufacturer,
        recordedModel = session?.deviceModel,
        recordedAndroidRelease = session?.androidVersion,
        recordedApiLevel = session?.sdkVersion,
        runtimeManufacturer = Build.MANUFACTURER,
        runtimeModel = Build.MODEL,
        runtimeAndroidRelease = Build.VERSION.RELEASE,
        runtimeApiLevel = Build.VERSION.SDK_INT
    )
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            MetricCard(
                "Device",
                "${deviceDisplay.manufacturer} ${deviceDisplay.model}",
                "Android ${deviceDisplay.androidRelease} / API ${deviceDisplay.apiLevel}"
            )
        }
        item { MetricCard("Session", session?.sessionId ?: "NONE", session?.lifecycleState ?: "NO SESSION") }
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("CAPABILITY REPORT", style = MaterialTheme.typography.titleMedium)
                    Text(capabilityJson, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("PERMISSION STATE", style = MaterialTheme.typography.titleMedium)
                    Text(session?.permissionStateJson ?: "{}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun OverviewScreen(
    session: SessionEntity?,
    analysis: AnalysisSnapshot,
    healthReport: IntegrityReport?,
    cnoSamples: List<Double>,
    orientationSource: ControllableOrientationSource,
    declinationProvider: MagneticDeclinationProvider,
    isLive: Boolean,
    observed: ObservedSkyState,
    observerLat: Double?,
    observerLon: Double?,
    observerAlt: Double?,
    message: String?,
    sessionControls: @Composable () -> Unit,
    onOpenGnssHealth: () -> Unit,
    locationContinuity: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleMessage = if (message == "Observation stop requested.") sessionLifecycleSummary(session?.lifecycleState) else message
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { sessionControls() }
        if (visibleMessage?.isNotBlank() == true) {
            item {
                Text(
                    visibleMessage,
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = HorizonColors.warning
                )
            }
        }
        item {
            InstrumentObservationHeader(
                active = isLive,
                session = session,
                observedCount = observed.points.size
            )
        }
        item {
            LiveSkyObservatory(
                observed = observed,
                observerLat = observerLat,
                observerLon = observerLon,
                observerAlt = observerAlt,
                orientationSource = orientationSource,
                declinationProvider = declinationProvider,
                isLive = isLive,
                compact = true
            )
        }
        item { InstrumentTelemetry(observed) }
        item { locationContinuity() }
        item { MetricGrid(analysis) }
        item {
    SignalCard(
        title = "GNSS C/N0 · OVERVIEW MEAN",
        unit = "dB-Hz",
        value = cnoSamples.takeIf { it.isNotEmpty() }?.average(),
        samples = cnoSamples,
        fixedCn0Axis = true,
        scopeDescription = PanelScopePolicy.describe(
            population = "finite GNSS_RAW_MEASUREMENT C/N0 values",
            statistic = "ARITHMETIC MEAN",
            sampleCount = cnoSamples.size,
            sampleLimit = PanelScopePolicy.OVERVIEW_CN0_SAMPLE_LIMIT,
            windowCount = analysis.observationCount,
            windowLimit = PanelScopePolicy.OBSERVATION_WINDOW_LIMIT,
            unit = "dB-Hz",
            timeBasis = "newest sequence-ordered observation window; elapsed duration varies"
        )
    )
}
        item { SignalSummary(analysis) }
        item {
            GnssHealthSummary(
                analysis = analysis,
                report = healthReport,
                onOpenHealth = onOpenGnssHealth
            )
        }
        item { EvidenceCard(session) }
    }
}

@Composable
private fun InstrumentObservationHeader(active: Boolean, session: SessionEntity?, observedCount: Int) {
    Card3D(
        colors = CardDefaults.cardColors(containerColor = HorizonColors.instrument),
        border = androidx.compose.foundation.BorderStroke(2.dp, HorizonColors.border),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "OBSERVATION BUS",
                    style = MaterialTheme.typography.labelLarge,
                    color = HorizonColors.observed,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${if (active) "LIVE" else "IDLE"}  /  ${session?.lifecycleState ?: "NO SESSION"}",
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    color = HorizonColors.text
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (active) "OBSERVED NOW" else "LAST OBSERVED",
                    style = MaterialTheme.typography.labelSmall,
                    color = HorizonColors.muted,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    observedCount.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = HorizonColors.observed,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun InstrumentTelemetry(observed: ObservedSkyState) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.35f
        val best = observed.points.maxByOrNull { it.cn0DbHz ?: Double.NEGATIVE_INFINITY }
        Card3D(
            colors = CardDefaults.cardColors(containerColor = HorizonColors.instrument),
            border = androidx.compose.foundation.BorderStroke(2.dp, HorizonColors.border),
            shape = RoundedCornerShape(8.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    "TELEMETRY",
                    style = MaterialTheme.typography.titleSmall,
                    color = HorizonColors.observed,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                val cn0 = best?.cn0DbHz?.let { String.format(Locale.ROOT, "%.1f dB-Hz", it) } ?: "UNAVAILABLE"
                val elevation = best?.elevationDeg?.let { String.format(Locale.ROOT, "%.1f°", it) } ?: "UNAVAILABLE"
                val azimuth = best?.azimuthDeg?.let { String.format(Locale.ROOT, "%.1f°", it) } ?: "UNAVAILABLE"
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentValue("C/N0", cn0)
                        InstrumentValue("ELEVATION", elevation)
                        InstrumentValue("AZIMUTH", azimuth)
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentValue("C/N0", cn0, Modifier.weight(1f))
                        InstrumentValue("ELEVATION", elevation, Modifier.weight(1f))
                        InstrumentValue("AZIMUTH", azimuth, Modifier.weight(1f))
                    }
                }
                Text(
                    if (best != null) "SOURCE: OBSERVED SATELLITE FIELD" else "SOURCE: NO OBSERVED GEOMETRY",
                    style = MaterialTheme.typography.labelSmall,
                    color = HorizonColors.muted,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun InstrumentValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = HorizonColors.muted,
            fontFamily = FontFamily.Monospace,
            maxLines = 2
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = HorizonColors.text,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 2
        )
    }
}

@Composable
private fun WindowScopeNotice(windowCount: Int, detail: String) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("ANALYSIS SCOPE", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(
                "Newest $windowCount observations across types (maximum $RECENT_OBSERVATION_PER_TYPE_LIMIT per type). Counts, averages and diagnostics are window-local, not full-session totals. $detail",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun MetricGrid(a: AnalysisSnapshot) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = metricColumnsForWidth(maxWidth.value, LocalDensity.current.fontScale)
            val metrics = listOf(
                "RAW GNSS" to a.gnssRawCount.toString(),
                "GNSS STATUS" to a.gnssStatusCount.toString(),
                "FIX" to a.gnssFixCount.toString(),
                "CELLULAR" to a.cellularCount.toString(),
                "SENSORS" to a.sensorCount.toString(),
                "WINDOW ROWS" to a.observationCount.toString()
            )
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("OBSERVATION MATRIX · RECENT WINDOW", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Newest ${a.observationCount} observations across types (limit $RECENT_OBSERVATION_PER_TYPE_LIMIT per type). Counts below describe this window, not lifetime session totals.",
                    style = MaterialTheme.typography.bodySmall
                )
                metrics.chunked(columns).forEach { rowMetrics ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        rowMetrics.forEach { (label, value) ->
                            Metric(label, value, Modifier.weight(1f))
                        }
                        repeat(columns - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, softWrap = true)
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, maxLines = 2)
    }
}
@Composable
private fun MetricCard(title: String, value: String, state: String) {
    Card3D(
        modifier = Modifier.fillMaxWidth().height(120.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace, maxLines = 2)
            Text(state, style = MaterialTheme.typography.labelMedium)
        }
    }
}

internal object GnssCn0Axis {
    const val MIN_DB_HZ = 0.0
    const val MAX_DB_HZ = 70.0
    val TICKS_DB_HZ = listOf(0.0, 35.0, 70.0)

    fun normalize(value: Double): Double? {
        if (!value.isFinite()) return null
        return ((value - MIN_DB_HZ) / (MAX_DB_HZ - MIN_DB_HZ)).coerceIn(0.0, 1.0)
    }

    fun isOutOfRange(value: Double): Boolean =
        value.isFinite() && (value < MIN_DB_HZ || value > MAX_DB_HZ)

    fun outOfRangeCount(values: List<Double>): Int = values.count { isOutOfRange(it) }
}

@Composable
private fun SignalCard(title: String, unit: String, value: Double?, samples: List<Double> = emptyList(), scopeDescription: String? = null, fixedCn0Axis: Boolean = false) {
    Card3D(
        modifier = Modifier.fillMaxWidth().height(230.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "HISTORY SAMPLES: ${samples.size}",
                        style = MaterialTheme.typography.labelSmall
                    )
                                    scopeDescription?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
                Text(
                    value?.let { String.format(Locale.ROOT, "%.1f $unit", it) } ?: "UNAVAILABLE",
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(8.dp))
            if (fixedCn0Axis) Text("C/N0 axis: 0-70 dB-Hz; out-of-scale finite samples: ${GnssCn0Axis.outOfRangeCount(samples)} (shown at boundary)", style = MaterialTheme.typography.labelSmall)
            MiniLineChart(samples, fixedCn0Axis)
        }
    }
}

@Composable
private fun TimestampedSignalCard(title: String, unit: String, points: List<Pair<Double, Double>>) {
    val values = points.map { it.second }
    Card3D(
        modifier = Modifier.fillMaxWidth().height(250.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text("HISTORY SAMPLES: ${points.size} · X=ELAPSED SECONDS", style = MaterialTheme.typography.labelSmall)
                }
                Text(values.lastOrNull()?.let { String.format(Locale.ROOT, "%.2f $unit", it) } ?: "UNAVAILABLE", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            TimestampedLineChart(points)
            val first = points.firstOrNull()?.first
            val last = points.lastOrNull()?.first
            Text(
                if (first == null || last == null) "Elapsed time unavailable"
                else "Elapsed ${String.format(Locale.ROOT, "%.1f", first)}–${String.format(Locale.ROOT, "%.1f", last)} s from first retained event",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun SignalSummary(a: AnalysisSnapshot) {
    Card3D(
        modifier = Modifier.fillMaxWidth().height(250.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("DERIVED ANALYSIS · RECENT WINDOW", style = MaterialTheme.typography.titleMedium)
            Text("Scope: newest ${a.observationCount} observations across types (limit $RECENT_OBSERVATION_PER_TYPE_LIMIT per type); not a full-session aggregate.", style = MaterialTheme.typography.bodySmall)
            Text("Average C/N0: ${a.averageCn0DbHz?.let { String.format(Locale.ROOT, "%.2f dB-Hz", it) } ?: "UNAVAILABLE"}")
            Text("Average LTE/NR RSRP: ${a.averageRsrpDbm?.let { String.format(Locale.ROOT, "%.2f dBm", it) } ?: "UNAVAILABLE"}")
            Text("Average visible satellites: ${a.averageVisibleSatellites?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "UNAVAILABLE"}")
            Text("Navigation messages: ${a.navigationMessageCount}")
            Text("AGC: ${a.agcState} | source=${a.agcSource} | samples=${a.agcSampleCount} | spread=${a.agcSpreadDb?.let { String.format(Locale.ROOT, "%.4f dB", it) } ?: "UNAVAILABLE"}")
            Text("Sequence gaps: ${a.sequenceGapCount}")
            Text("Timestamp regressions (source + ingress): ${(a.sourceTimestampRegressions + a.ingestionTimestampRegressions)}")
        }
    }
}

@Composable
private fun EvidenceCard(session: SessionEntity?) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("EVIDENCE", style = MaterialTheme.typography.titleMedium)
            Text("Device: ${session?.deviceManufacturer ?: "UNKNOWN"} ${session?.deviceModel ?: "UNKNOWN"}")
            Text("Android: ${session?.androidVersion ?: "UNKNOWN"} / API ${session?.sdkVersion ?: 0}")
            Text("Schema: ${session?.schemaVersion ?: 0}")
            Text("Source measurement time and Horizon Observatory ingress time are preserved separately; derived values remain separate from raw observations.")
        }
    }
}

@Composable
private fun GpsPseudorangeCard(summary: horizon.observatory.analysis.gnss.GpsPseudorangeSummary) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("GPS L1 C/A PSEUDORANGE - DERIVED", style = MaterialTheme.typography.titleMedium)
            Text(
                "Raw rows=${summary.rawMeasurementCount} | exact clock matches=${summary.matchedClockCount} | " +
                    "derived=${summary.derivedCount} | abstained=${summary.abstainedCount}"
            )
            Text(
                "Full ISB corrected=${summary.fullInterSignalBiasCorrectedCount} | " +
                    "not reported / uncorrected=${summary.fullInterSignalBiasUnavailableCount}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Clock events=${summary.clockEventCount} | clock discontinuity abstentions=${summary.clockDiscontinuityCount}",
                style = MaterialTheme.typography.bodySmall
            )
            if (summary.latestDerived.isEmpty()) {
                Text("NO VALID GPS L1 C/A PSEUDORANGE IN THIS OBSERVATION WINDOW", style = MaterialTheme.typography.bodySmall)
            } else {
                summary.latestDerived.forEach { sample ->
                    val range = sample.pseudorangeMeters?.let {
                        String.format(Locale.ROOT, "%.6f Mm", it / 1_000_000.0)
                    } ?: "UNAVAILABLE"
                    val uncertainty = sample.uncertaintyMeters?.let {
                        String.format(Locale.ROOT, "tx-time-only +/- %.3f m", it)
                    } ?: "tx-time uncertainty unavailable"
                    val fullIsb = if (sample.fullInterSignalBiasApplied) {
                        sample.fullInterSignalBiasCorrectionMeters?.let {
                            String.format(Locale.ROOT, "FULL ISB applied: %.3f m", it)
                        } ?: "FULL ISB applied; correction value unavailable"
                    } else {
                        "FULL ISB not reported; range uncorrected"
                    }
                    val fullIsbUncertainty = sample.fullInterSignalBiasUncertaintyMeters?.let {
                        String.format(Locale.ROOT, "ISB uncertainty component %.3f m", it)
                    } ?: "ISB uncertainty unavailable"
                    Text(
                        "GPS SVID ${sample.svid ?: "?"} | $range | $uncertainty | $fullIsb | $fullIsbUncertainty | raw seq=${sample.rawSequenceNumber}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (summary.abstentionReasonCounts.isNotEmpty()) {
                Text(
                    "Abstentions: " + summary.abstentionReasonCounts.take(4).joinToString(" | ") {
                        "${it.reasonCode}=${it.count}"
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (summary.latestAbstentions.isNotEmpty()) {
                Text(
                    "Latest abstentions: " + summary.latestAbstentions.take(3).joinToString(" | ") { sample ->
                        val reason = sample.adapterAbstentionReason?.name ?: sample.deriverAbstentionReason?.name ?: "UNKNOWN"
                        "SVID ${sample.svid ?: "?"}: $reason"
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Text(
                "GPS L1 C/A diagnostic code-range only. Full ISB is subtracted only when Android reports it; the transmit-time and ISB uncertainty components are not combined. Broadcast ephemeris, satellite ECEF state, satellite-clock/propagation corrections and PVT are not computed or validated here.",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun GnssScreen(
    obs: List<ObservationEntity>,
    analysis: AnalysisSnapshot,
    healthReport: IntegrityReport?,
    orientationSource: ControllableOrientationSource,
    declinationProvider: MagneticDeclinationProvider,
    isLive: Boolean,
    observedSky: ObservedSkyState,
    onOpenHealth: () -> Unit
) {
    val domain = analysis.gnssDomain
    val rawRows = obs.filter { it.type == "GNSS_RAW_MEASUREMENT" }.takeLast(PanelScopePolicy.GNSS_RAW_HISTORY_ROW_LIMIT)
    val clockRows = obs.filter { it.type == "GNSS_CLOCK" }.takeLast(PanelScopePolicy.GNSS_CLOCK_HISTORY_ROW_LIMIT)
    val cnoHistory = rawRows.mapNotNull { numericFieldLocal(it, "cn0DbHz") }.filter { it.isFinite() }
    // Prefer event-level controls persisted in GNSS_CLOCK.eventExtras; use legacy values only as fallback.
    val eventAgcRows = clockRows.mapNotNull { row ->
        runCatching {
            val payload = org.json.JSONObject(row.rawPayloadJson)
            val extras = payload.optJSONObject("eventExtras")
            val controls = extras?.optJSONArray("agcEvents")
            val timestampNs = (payload.opt("eventElapsedRealtimeNanos") as? Number)?.toLong() ?: row.monotonicTimestampNs
            timestampNs?.let { Triple(it, controls, extras?.optString("agcApi", "NOT_EXPOSED") ?: "NOT_EXPOSED") }
        }.getOrNull()
    }
    val eventAgcControls = eventAgcRows.flatMap { (timestampNs, controls, _) ->
        (0 until (controls?.length() ?: 0)).mapNotNull { index ->
            val control = controls?.optJSONObject(index) ?: return@mapNotNull null
            val level = (control.opt("levelDb") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            val frequency = (control.opt("carrierFrequencyHz") as? Number)?.toDouble() ?: Double.NaN
            listOf(control.optInt("constellationType", -1).toDouble(), frequency, level, timestampNs.toDouble())
        }
    }
    val eventAgcHistoryByGroup = eventAgcControls.groupBy { sample ->
        val band = GnssCarrierBand.bucketMHz(sample[1])
        "C${sample[0].toInt()}/B${if (band > 0) band.toString() + "MHz" else "UNKNOWN"}"
    }.toSortedMap().mapValues { (_, samples) ->
        samples.sortedBy { it[3] }.takeLast(PanelScopePolicy.AGC_HISTORY_PER_GROUP_LIMIT).map { AgcPlotPoint(it[3].toLong(), it[2]) }
    }
    val latestEventAgcAvailability = eventAgcRows.lastOrNull()?.let { (_, controls, api) ->
        when {
            api != "EVENT_LEVEL" -> "API_UNAVAILABLE"
            controls != null && controls.length() > 0 -> "AVAILABLE"
            else -> "EMPTY_COLLECTION"
        }
    } ?: "NOT_OBSERVED"
    val legacyAgcValues = rawRows.mapNotNull { numericFieldLocal(it, "automaticGainControlLevelDb") }.filter { it.isFinite() }
    val agcValues = (if (eventAgcControls.isNotEmpty()) eventAgcControls.map { it[2] } else legacyAgcValues).takeLast(PanelScopePolicy.AGC_SELECTED_SAMPLE_LIMIT)
    val agcSource = when {
        eventAgcControls.isNotEmpty() -> "EVENT_LEVEL_REFLECTED"
        legacyAgcValues.isNotEmpty() -> "LEGACY_PER_MEASUREMENT_FALLBACK"
        else -> "UNAVAILABLE"
    }
    val agcState = when {
        agcValues.isEmpty() -> "UNAVAILABLE"
        agcValues.all { kotlin.math.abs(it - agcValues.first()) < 1e-9 } -> "CONSTANT_WITHIN_1E-9_DB"
        else -> "VARYING"
    }
    val navigationMessages = obs.filter { it.type == "GNSS_NAVIGATION_MESSAGE" }.takeLast(PanelScopePolicy.NAVIGATION_MESSAGE_HISTORY_ROW_LIMIT)
    val fixRow = obs.lastOrNull { it.type == "GNSS_FIX" }
    val observerLat = fixRow?.let { numericFieldLocal(it, "latitude") }
    val observerLon = fixRow?.let { numericFieldLocal(it, "longitude") }
    val observerAlt = fixRow?.let { numericFieldLocal(it, "altitude") }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            GnssHealthSummary(
                analysis = analysis,
                report = healthReport,
                onOpenHealth = onOpenHealth
            )
        }
        item { WindowScopeNotice(obs.size, "GNSS raw and clock history each retain up to " + PanelScopePolicy.GNSS_RAW_HISTORY_ROW_LIMIT + " / " + PanelScopePolicy.GNSS_CLOCK_HISTORY_ROW_LIMIT + " rows; selected AGC keeps up to " + PanelScopePolicy.AGC_SELECTED_SAMPLE_LIMIT + " samples and each constellation/carrier plot up to " + PanelScopePolicy.AGC_HISTORY_PER_GROUP_LIMIT + " points.") }
        item { GpsPseudorangeCard(analysis.gpsPseudorange) }
        item {
    SignalCard(
        title = "GNSS C/N0 · RAW HISTORY MEAN",
        unit = "dB-Hz",
        value = cnoHistory.takeIf { it.isNotEmpty() }?.average(),
        samples = cnoHistory,
        fixedCn0Axis = true,
        scopeDescription = PanelScopePolicy.describe(
            population = "GNSS_RAW_MEASUREMENT rows with finite C/N0",
            statistic = "ARITHMETIC MEAN",
            sampleCount = cnoHistory.size,
            sampleLimit = PanelScopePolicy.GNSS_RAW_HISTORY_ROW_LIMIT,
            windowCount = obs.size,
            windowLimit = PanelScopePolicy.OBSERVATION_WINDOW_LIMIT,
            unit = "dB-Hz",
            timeBasis = "newest raw rows by sequence; elapsed duration varies"
        )
    )
}
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("AGC TELEMETRY", style = MaterialTheme.typography.titleMedium)
                    Text("Source: $agcSource")
                    Text("State: $agcState; selected samples=${agcValues.size}")
                    Text("Event-level samples=" + eventAgcControls.size + "; legacy samples=" + legacyAgcValues.size + "; selected sample cap=" + PanelScopePolicy.AGC_SELECTED_SAMPLE_LIMIT)
                    Text("Distinct constellation/carrier groups=${eventAgcHistoryByGroup.size}; per-group history is ordered by monotonic event time.", style = MaterialTheme.typography.bodySmall)
                    eventAgcHistoryByGroup.forEach { (key, history) ->
                        val plotPoints = agcPlotPoints(history)
                        Text("$key · n=${history.size} · last=${history.lastOrNull()?.let { String.format(Locale.ROOT, "%.2f dB", it.levelDb) } ?: "n/a"}")
                        TimestampedSignalCard("$key AGC history", "dB", plotPoints)
                    }
                    Text("Last event availability: $latestEventAgcAvailability")
                    Text("Receiver/hardware-dependent telemetry; not a standalone interference classification.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            MetricCard(
                "GNSS DOMAIN",
                domain.latestSatelliteEvidence.size.toString(),
                "latest satellite evidence · correlated=${domain.correlatedMeasurementCount} · nav=${domain.navigationMessageCount}"
            )
        }
        item {
            MetricCard(
                "AGC DIAGNOSTIC",
                analysis.agcState,
                if (analysis.agcSampleCount == 0) "NO AGC MEASUREMENTS OBSERVED"
                else "samples=${analysis.agcSampleCount} distinct=${analysis.agcDistinctLevels} spread=${analysis.agcSpreadDb?.let { String.format(Locale.ROOT, "%.4f dB", it) } ?: "UNAVAILABLE"}"
            )
        }
        item { LiveSkyObservatory(observedSky, observerLat, observerLon, observerAlt, orientationSource, declinationProvider, isLive) }
        item { CnoElevationPlot(domain, obs.size) }
        item { ConstellationSummaryPanel(domain, obs.size) }
        item { SatelliteEvidenceMatrix(domain.latestSatelliteEvidence, isLive, obs.size) }
        item { AntennaEvidencePanel(domain) }
        item { NavigationMessagePanel(count = analysis.navigationMessageCount, latest = navigationMessages.lastOrNull()) }
        item { MetricCard("Raw measurements", analysis.gnssRawCount.toString(), if (rawRows.isEmpty()) "NOT OBSERVED IN THIS SESSION" else "MEASURED — RAW EVIDENCE PRESERVED") }
        if (rawRows.isEmpty()) {
            item {
                Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("GNSS RAW MEASUREMENTS", style = MaterialTheme.typography.titleMedium)
                        Text("No persisted GNSS_RAW_MEASUREMENT records are available for this session.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        items(rawRows.takeLast(PanelScopePolicy.OBSERVATION_DETAIL_ROW_LIMIT), key = { it.observationId }) { item -> ObservationRow(item) }
    }
}

/**
 * Owns the live-pose side effects for the OBSERVED sky plot so only this card recomposes at sensor
 * rate. The pose is a presentation input: it is read here, turned into an orientation decision, and
 * never written into any observation or evidence.
 */
private fun observedSkyStateForUi(domain: GnssDomainSnapshot): ObservedSkyState {
    val matrix = domain.latestSatelliteEvidence
        .filter { it.svid >= 0 && (it.elevationDegrees?.isFinite() != false) && (it.azimuthDegrees?.isFinite() != false) }
        .sortedWith(
            compareByDescending<SatelliteEvidence> { it.cn0DbHz ?: Double.NEGATIVE_INFINITY }
                .thenBy { it.constellationType }
                .thenBy { it.svid }
        )
    return ObservedSkyState.from(matrix)
}

@Composable
private fun LiveSkyObservatory(
    observed: ObservedSkyState,
    observerLat: Double?,
    observerLon: Double?,
    observerAlt: Double?,
    orientationSource: ControllableOrientationSource,
    declinationProvider: MagneticDeclinationProvider,
    isLive: Boolean,
    compact: Boolean = false
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, orientationSource, isLive) {
        if (!isLive) {
            return@DisposableEffect onDispose { }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> orientationSource.start()
                Lifecycle.Event.ON_PAUSE -> orientationSource.stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            orientationSource.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            orientationSource.stop()
        }
    }
    val pose by orientationSource.orientation.collectAsStateWithLifecycle()
    val declinationDeg = remember(observerLat, observerLon, observerAlt) {
        if (observerLat != null && observerLon != null) {
            declinationProvider.declinationDeg(observerLat, observerLon, observerAlt, System.currentTimeMillis())
        } else {
            null
        }
    }
    val decision = SkyProjection.decide(pose, declinationDeg, isLive)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CorrelatedSkyPlot(observed, decision, isLive, compact)
        if (!compact) {
            ObservedSignalQualityPanel(observed)
            ReceiverGeometryDiagnosticsPanel(observed, observerLat, observerLon, observerAlt)
        }
        StableInfoCard("GNSS IDENTIFICATION // LABELS & EVIDENCE STATES", collapsedHeight = 210) {
            Text("Satellite labels combine the Android constellation code with the source-reported SVID. SVID is only unique within its constellation; it is not a globally unique satellite identifier.")
            Text("UNMAPPED(n) means Android reported a constellation type code that this app does not map. The raw numeric code and SVID are retained; the app does not invent a constellation name.")
            Text("USED IN FIX / NOT MARKED USED / FIX USE UNKNOWN are distinct. UNKNOWN means the platform did not report the flag; it does not mean the satellite was rejected.")
            Text("No valid azimuth/elevation means the sky plot cannot place that object. It does not prove that the receiver did not observe or track it.")
            Text("A hidden label is a decluttering decision for dense plots, not missing telemetry. A retained last-known satellite keeps its original measurement timestamp; it must not be treated as a fresh observation.")
        }
        SatellitePanelField(observed, decision, isLive)
    }
}

@Composable
private fun ObservedSignalQualityPanel(observed: ObservedSkyState) {
    val stats = remember(observed) { horizon.observatory.live.ObservedSignalDiagnostics.from(observed) }
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("OBSERVED GNSS SIGNAL QUALITY", style = MaterialTheme.typography.titleMedium)
            Text("VISIBLE / TRACKED: ${stats.visibleCount} | USED IN FIX: ${stats.usedInFixCount}")
            Text("Median reported C/N0 (including zero reports): ${stats.medianCn0DbHz?.let { String.format(Locale.ROOT, "%.1f dB-Hz", it) } ?: "UNAVAILABLE"}")
            Text("Reported C/N0: zero=${stats.zeroCn0Count} | weak (<20 dB-Hz)=${stats.weakSignalCount} | strong (>=35 dB-Hz)=${stats.strongSignalCount} | known=${stats.knownCn0Count}")
            Text("Median elevation: ${stats.medianElevationDeg?.let { "%.1f°".format(Locale.ROOT, it) } ?: "UNAVAILABLE"}")
            Text("Satellites omitted for invalid geometry: ${stats.geometryExcludedCount}")
            Text("Measured receiver-reported telemetry only; C/N0 bands are descriptive thresholds, not spoofing/jamming detection or a probability of fix quality.", style = MaterialTheme.typography.labelSmall)
            if (stats.visibleCount == 0) Text("NO CURRENT OBSERVED SATELLITE GEOMETRY", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ReceiverGeometryDiagnosticsPanel(
    observed: ObservedSkyState,
    latitudeDeg: Double?,
    longitudeDeg: Double?,
    altitudeM: Double?
) {
    val visible = observed.points
    val aboveHorizon = visible.count { it.elevationDeg > 0.0 }
    val highElevation = visible.count { it.elevationDeg >= 45.0 }
    val usedInFixUnknown = visible.count { it.usedInFix == null }
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("RECEIVER GEOMETRY & CONTEXT", style = MaterialTheme.typography.titleMedium)
            Text("Receiver coordinates: ${if (latitudeDeg != null && longitudeDeg != null) "%.6f, %.6f".format(Locale.ROOT, latitudeDeg, longitudeDeg) else "UNAVAILABLE"}")
            Text("Altitude: ${altitudeM?.let { "%.1f m".format(Locale.ROOT, it) } ?: "UNAVAILABLE"}")
            Text("Observed elevation bands: above horizon=$aboveHorizon | ≥45°=$highElevation")
            Text("usedInFix state unavailable for: $usedInFixUnknown / ${visible.size}")
            Text("These are satellite elevation observations at the receiver, not future passes or propagated orbital positions. This display does not compute DOP or estimate a new location.", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun CorrelatedSkyPlot(observed: ObservedSkyState, orientation: SkyOrientationDecision, isLive: Boolean, compact: Boolean = false) {
    val mode = orientation.mode
    val labelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(99, 226, 222)
            textSize = 28f
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val ringLabelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.LTGRAY
            textSize = 20f
            textAlign = android.graphics.Paint.Align.LEFT
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    var dome3d by remember { mutableStateOf(true) }
    Card3D(
        enableTilt = false,
        colors = CardDefaults.cardColors(containerColor = HorizonColors.canvas),
        border = androidx.compose.foundation.BorderStroke(2.dp, HorizonColors.border),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (isLive) "LIVE SKY" else "RECORDED SKY",
                        style = MaterialTheme.typography.titleMedium,
                        color = HorizonColors.observed,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        "${observed.points.size} SATELLITES | OBSERVED AZ/EL" +
                            if (observed.excludedWithoutGeometry > 0) " | ${observed.excludedWithoutGeometry} EXCLUDED" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = HorizonColors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                androidx.compose.material3.TextButton(
                    onClick = { dome3d = !dome3d },
                    modifier = Modifier.heightIn(min = 36.dp)
                ) {
                    Text(if (dome3d) "3D DOME" else "2D PLOT", maxLines = 1, softWrap = false)
                }
            }
            Text(
                when {
                    !isLive -> "FRAME: NORTH-UP | RECORDED DATA | LIVE ORIENTATION OFF"
                    mode is SkyOrientationMode.HeadingUp -> "FRAME: DEVICE-TOP-UP | ${orientation.detail}"
                    else -> "FRAME: NORTH-UP | ${orientation.detail}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = HorizonColors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("C/N0", style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted)
                Text("WEAK", style = MaterialTheme.typography.labelSmall, color = Color(0xFFE5484D))
                Text("->", style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted)
                Text("STRONG", style = MaterialTheme.typography.labelSmall, color = HorizonColors.observed)
                Spacer(Modifier.weight(1f))
                Text("WHITE RING = FIX", style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
            Text("GRID = ELEVATION", style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted, maxLines = 1)
            Text(
                "GRAY = C/N0 UNAVAILABLE",
                style = MaterialTheme.typography.labelSmall,
                color = HorizonColors.muted,
                maxLines = 1
            )
            Box(
                Modifier.fillMaxWidth()
                    .height(if (compact) 210.dp else 250.dp)
                    .background(HorizonColors.canvas)
                    .semantics {
                        contentDescription = buildString {
                            append(if (dome3d) "3D observed sky dome." else "2D observed sky plot.")
                            append(" Satellite positions: ")
                            append(observed.points.size)
                            append(". Source is observed azimuth and elevation, not a prediction.")
                            append(" Orientation: ")
                            append(orientation.detail)
                            if (observed.excludedWithoutGeometry > 0) {
                                append(" Excluded without valid azimuth/elevation: ")
                                append(observed.excludedWithoutGeometry)
                                append(".")
                            }
                            if (observed.points.isEmpty()) append(" No valid satellite geometry is available.")
                            else append(" White ring denotes reported use in fix. Color represents reported C/N0.")
                        }
                    }
            ) {
                if (dome3d) SkyDome3D(observed.points, mode, HorizonColors.observed, HorizonColors.grid, Modifier.fillMaxSize()) else Canvas(Modifier.fillMaxSize().padding(12.dp)) {
                    val diameter = min(size.width, size.height) * 0.82f
                    val radius = diameter / 2f
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val ringFractions = floatArrayOf(1f, 2f / 3f, 1f / 3f)
                    ringFractions.forEach { fraction ->
                        drawCircle(HorizonColors.grid, radius * fraction, center, style = Stroke(width = 1f))
                    }
                    drawIntoCanvas { canvas ->
                        listOf("0deg" to 1f, "30deg" to (2f / 3f), "60deg" to (1f / 3f)).forEach { (label, fraction) ->
                            canvas.nativeCanvas.drawText(
                                label,
                                center.x - radius * fraction + 10f,
                                center.y - radius * fraction + 16f,
                                ringLabelPaint
                            )
                        }
                        canvas.nativeCanvas.drawText("90deg", center.x + 6f, center.y + 14f, ringLabelPaint)
                    }
                    fun signalColor(cn0DbHz: Double?): Color {
                        val fraction = horizon.observatory.live.SkyDomeStyle.cn0Fraction(cn0DbHz)
                        return when {
                            fraction == null -> Color(0xFF7C8A8C)
                            fraction < 0.5 -> androidx.compose.ui.graphics.lerp(
                                Color(0xFFE5484D),
                                HorizonColors.warning,
                                (fraction * 2).toFloat()
                            )
                            else -> androidx.compose.ui.graphics.lerp(
                                HorizonColors.warning,
                                HorizonColors.observed,
                                ((fraction - 0.5) * 2).toFloat()
                            )
                        }
                    }
                    observed.points.forEach { point ->
                        val p = SkyProjection.project(point.azimuthDeg, point.elevationDeg, mode) ?: return@forEach
                        val x = center.x + (p.x * radius).toFloat()
                        val y = center.y - (p.y * radius).toFloat()
                        val r = if (point.usedInFix == true) 5f else 4f
                        drawCircle(signalColor(point.cn0DbHz), r, Offset(x, y))
                        if (point.usedInFix == true) {
                            drawCircle(Color.White, r + 3f, Offset(x, y), style = Stroke(width = 1.5f))
                        }
                    }
                    if (mode is SkyOrientationMode.HeadingUp) {
                        drawIntoCanvas { canvas ->
                            listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (label, az) ->
                                val c = SkyProjection.cardinal(az, mode)
                                canvas.nativeCanvas.drawText(
                                    label,
                                    center.x + (c.x * (radius + 18f)).toFloat(),
                                    center.y - (c.y * (radius + 18f)).toFloat() + 10f,
                                    labelPaint
                                )
                            }
                        }
                    }
                }
                if (!dome3d && mode !is SkyOrientationMode.HeadingUp) {
                    Text("N", Modifier.align(Alignment.TopCenter).padding(top = 4.dp), style = MaterialTheme.typography.labelSmall)
                    Text("S", Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp), style = MaterialTheme.typography.labelSmall)
                    Text("W", Modifier.align(Alignment.CenterStart).padding(start = 5.dp), style = MaterialTheme.typography.labelSmall)
                    Text("E", Modifier.align(Alignment.CenterEnd).padding(end = 5.dp), style = MaterialTheme.typography.labelSmall)
                }
                if (observed.points.isEmpty()) {
                    Column(
                        Modifier.align(Alignment.Center).background(HorizonColors.instrument.copy(alpha = 0.97f), RoundedCornerShape(8.dp)).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "NO VALID GEOMETRY",
                            style = MaterialTheme.typography.labelLarge,
                            color = HorizonColors.muted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Text(
                            "Only observed azimuth/elevation is plotted. No synthetic satellite positions are shown.",
                            style = MaterialTheme.typography.labelSmall,
                            color = HorizonColors.muted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SatellitePanelField(
    observed: ObservedSkyState,
    orientation: SkyOrientationDecision,
    isLive: Boolean
) {
    Card3D(
        modifier = Modifier.fillMaxWidth().height(360.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.instrument),
        border = androidx.compose.foundation.BorderStroke(2.dp, HorizonColors.border),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("SATELLITES", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${observed.points.size} ${if (isLive) "LIVE" else "RECORDED"} / ${observed.points.size} SHOWN",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (observed.points.isEmpty()) {
                Text(
                    "NO OBSERVED SATELLITES WITH VALID AZIMUTH/ELEVATION",
                    style = MaterialTheme.typography.bodySmall
                )
                return@Column
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = satelliteColumnsForWidth(maxWidth.value, LocalDensity.current.fontScale)
                val sortedPoints = observed.points.sortedWith(
                    compareByDescending<ObservedSkyPoint> { it.usedInFix == true }
                        .thenByDescending { it.cn0DbHz ?: Double.NEGATIVE_INFINITY }
                        .thenBy { it.satelliteId.constellationType }
                        .thenBy { it.satelliteId.svid }
                )
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    sortedPoints.chunked(columns).forEach { rowPoints ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            rowPoints.forEach { point ->
                                SatellitePanelCard(point = point, modifier = Modifier.weight(1f))
                            }
                            repeat(columns - rowPoints.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun SatellitePanelCard(
    point: ObservedSkyPoint,
    modifier: Modifier = Modifier
) {
    val constellationCode = satelliteShortCode(point.satelliteId.constellationType)
    val satelliteCode = "$constellationCode${point.satelliteId.svid}"
    val observedAccent = HorizonColors.observed
    val neutral = HorizonColors.border
    Card3D(
        modifier = modifier.heightIn(min = 54.dp).semantics(mergeDescendants = true) {
            contentDescription = satelliteAccessibilityDescription(
                satelliteCode,
                point.cn0DbHz,
                point.elevationDeg,
                point.azimuthDeg,
                point.usedInFix
            )
        },
        colors = CardDefaults.cardColors(containerColor = HorizonColors.instrument),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (point.usedInFix == true) observedAccent else neutral
        )
    ) {
        Column(
            Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    satelliteCode,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    if (point.usedInFix == true) "FIX" else "TRACK",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (point.usedInFix == true) observedAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "C/N0 ${point.cn0DbHz?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "EL ${String.format(Locale.ROOT, "%.0f", point.elevationDeg)}°",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private fun satelliteShortCode(type: Int): String = when (type) {
    1 -> "G"
    2 -> "S"
    3 -> "R"
    4 -> "J"
    5 -> "C"
    6 -> "E"
    7 -> "I"
    else -> "U$type-"
}

@Composable
private fun CnoElevationPlot(domain: GnssDomainSnapshot, windowCount: Int) {
    val points = domain.historyPoints.filter {
        it.cn0DbHz?.isFinite() == true && it.elevationDegrees?.isFinite() == true
    }.takeLast(PanelScopePolicy.CNO_ELEVATION_PLOT_POINT_LIMIT)
    val outOfScaleCount = points.count { point ->
        point.cn0DbHz?.let { GnssCn0Axis.isOutOfRange(it) } == true
    }
    val outOfScaleElevationCount = points.count { point ->
        point.elevationDegrees?.let { it < 0.0 || it > 90.0 } == true
    }
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("C/N0 VS ELEVATION", style = MaterialTheme.typography.titleMedium)
            Text(
                "Observed correlated C/N0/elevation pairs n=${points.size}/${PanelScopePolicy.CNO_ELEVATION_PLOT_POINT_LIMIT}; source rows=$windowCount, max ${PanelScopePolicy.OBSERVATION_WINDOW_LIMIT} per type; elapsed duration varies.",
                style = MaterialTheme.typography.labelSmall
            )
            Box(Modifier.fillMaxWidth().height(210.dp).background(HorizonColors.canvas)) {
                Canvas(Modifier.fillMaxSize().padding(18.dp)) {
                    val left = 30.dp.toPx()
                    val top = 8.dp.toPx()
                    val right = size.width - 6.dp.toPx()
                    val bottom = size.height - 20.dp.toPx()
                    val plotWidth = (right - left).coerceAtLeast(1f)
                    val plotHeight = (bottom - top).coerceAtLeast(1f)
                    val yPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = 10.dp.toPx()
                        isAntiAlias = true
                    }
                    val xPaint = android.graphics.Paint(yPaint).apply {
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    GnssCn0Axis.TICKS_DB_HZ.forEach { tick ->
                        val fraction = GnssCn0Axis.normalize(tick) ?: return@forEach
                        val y = bottom - fraction.toFloat() * plotHeight
                        drawLine(HorizonColors.grid, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(tick.toInt().toString(), 0f, y + 3.dp.toPx(), yPaint)
                    }
                    listOf(0.0, 30.0, 60.0, 90.0).forEach { elevation ->
                        val x = left + (elevation / 90.0).toFloat() * plotWidth
                        drawLine(HorizonColors.grid.copy(alpha = 0.55f), Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(elevation.toInt().toString(), x, size.height - 2.dp.toPx(), xPaint)
                    }
                    points.forEach { point ->
                        val elevation = (point.elevationDegrees ?: return@forEach).coerceIn(0.0, 90.0)
                        val cn0 = point.cn0DbHz ?: return@forEach
                        val fraction = GnssCn0Axis.normalize(cn0) ?: return@forEach
                        val x = left + (elevation / 90.0).toFloat() * plotWidth
                        val y = bottom - fraction.toFloat() * plotHeight
                        drawCircle(HorizonColors.observed, 3.5.dp.toPx(), Offset(x, y))
                    }
                }
            }
            Text(
                "X: elevation (degrees, 0-90) | Y: C/N0 (fixed 0-70 dB-Hz) | out-of-scale C/N0: ${outOfScaleCount}; out-of-scale elevation: ${outOfScaleElevationCount} (shown at boundary)",
                style = MaterialTheme.typography.labelSmall
            )
            if (points.isEmpty()) Text("NO CORRELATED C/N0/ELEVATION PAIRS", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ConstellationSummaryPanel(domain: GnssDomainSnapshot, windowCount: Int) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("CONSTELLATION SUMMARY · WINDOW AGGREGATES", style = MaterialTheme.typography.titleMedium)
            Text("Means below summarize correlated evidence across $windowCount newest rows (maximum ${PanelScopePolicy.OBSERVATION_WINDOW_LIMIT} per observation type). They are not the latest satellite values shown in the evidence matrix; elapsed duration varies.", style = MaterialTheme.typography.bodySmall)
            if (domain.constellationSummaries.isEmpty()) {
                Text("NO CORRELATED CONSTELLATION DATA", style = MaterialTheme.typography.bodySmall)
            } else {
                domain.constellationSummaries.forEach { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(constellationLabel(s.constellationType), fontWeight = FontWeight.SemiBold)
                        Text("sat=${s.distinctSatelliteCount} match=${s.matchedCount} raw=${s.rawOnlyCount} status=${s.statusOnlyCount}", style = MaterialTheme.typography.labelSmall)
                    }
                    Text(
                        "C/N0=${s.averageCn0DbHz?.let { String.format(Locale.ROOT, "%.1f dB-Hz", it) } ?: "UNAVAILABLE"} · " +
                            "elev=${s.averageElevationDegrees?.let { String.format(Locale.ROOT, "%.1f°", it) } ?: "UNAVAILABLE"} · " +
                            "nav=${s.navigationMessageCount}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun SatelliteEvidenceMatrix(points: List<SatelliteEvidence>, isLive: Boolean, windowCount: Int) {
    var nowMonotonicTimestampNs by remember { mutableLongStateOf(SystemClock.elapsedRealtimeNanos()) }
    LaunchedEffect(isLive) {
        if (isLive) {
            while (true) {
                kotlinx.coroutines.delay(1_000L)
                nowMonotonicTimestampNs = SystemClock.elapsedRealtimeNanos()
            }
        }
    }
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                if (isLive) "LATEST SATELLITE EVIDENCE / RECORDING" else "LATEST SATELLITE EVIDENCE / RECORDED",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "${points.size} latest-per-satellite records; source rows=$windowCount, maximum ${PanelScopePolicy.OBSERVATION_WINDOW_LIMIT} per type. C/N0/elevation/azimuth are latest evidence, not averages; elapsed duration varies.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("SATELLITE / C/N0 / FIX USE", style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted)
            points.forEach { point ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${constellationLabel(point.constellationType)} ${point.svid}",
                            modifier = Modifier.weight(1.2f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            "C/N0 ${point.cn0DbHz?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "N/A"}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            when (point.usedInFix) {
                                true -> "USED"
                                false -> "NOT USED"
                                null -> "UNKNOWN"
                            },
                            modifier = Modifier.weight(0.9f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = if (point.usedInFix == true) HorizonColors.observed else HorizonColors.muted
                        )
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "EL ${point.elevationDegrees?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"}",
                            modifier = Modifier.weight(0.75f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                        Text(
                            "AZ ${point.azimuthDegrees?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"}",
                            modifier = Modifier.weight(0.75f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                        Text(
                            "MATCH ${when (point.match) {
                                SatelliteEvidenceMatch.STATUS_AND_RAW_MATCH -> "BOTH"
                                SatelliteEvidenceMatch.STATUS_ONLY -> "STATUS"
                                SatelliteEvidenceMatch.RAW_ONLY -> "RAW"
                            }}",
                            modifier = Modifier.weight(1.1f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            "AGE ${SatelliteEvidenceFreshness.displayLabel(isLive, point.observationMonotonicTimestampNs, point.statusMonotonicTimestampNs, nowMonotonicTimestampNs)}",
                            modifier = Modifier.weight(1.2f),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Text("MATCH: BOTH = STATUS + RAW; STATUS = status only; RAW = measurement only.", style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted)
            if (points.isEmpty()) Text("NO CORRELATED SATELLITE DATA", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AntennaEvidencePanel(domain: GnssDomainSnapshot) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("GNSS ANTENNA EVIDENCE", style = MaterialTheme.typography.titleMedium)
            if (domain.antennaEvidence.isEmpty()) {
                Text("NO GNSS_ANTENNA_INFO OBSERVATIONS", style = MaterialTheme.typography.bodySmall)
                Text("Antenna hardware properties remain unobserved; no gain or radiation model is inferred.", style = MaterialTheme.typography.labelSmall)
            } else {
                Text("Observed antenna records: ${domain.antennaEvidence.size}", style = MaterialTheme.typography.labelMedium)
                domain.antennaEvidence.takeLast(PanelScopePolicy.ANTENNA_OVERVIEW_RECORD_LIMIT).forEach { a ->
                    Text(
                        "freq=${a.carrierFrequencyMHz?.let { String.format(Locale.ROOT, "%.3f MHz", it) } ?: "UNAVAILABLE"} · capability=${a.capabilityState}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text("PCO=${a.phaseCenterOffset ?: "UNAVAILABLE"}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private fun constellationLabel(type: Int): String = when (type) {
    1 -> "GPS"
    2 -> "SBAS"
    3 -> "GLO"
    4 -> "QZSS"
    5 -> "BDS"
    6 -> "GAL"
    7 -> "IRNSS"
    else -> "UNMAPPED($type)"
}

@Composable
private fun NavigationMessagePanel(count: Int, latest: ObservationEntity?) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("NAVIGATION MESSAGE STREAM", style = MaterialTheme.typography.titleMedium)
            Text("Observed messages: $count", style = MaterialTheme.typography.labelMedium)
            if (latest == null) {
                Text("NOT OBSERVED IN THIS SESSION", style = MaterialTheme.typography.bodySmall)
            } else {
                val json = runCatching { JSONObject(latest.rawPayloadJson) }.getOrNull()
                Text("SVID ${json?.optInt("svid", -1)} · type ${json?.optInt("type", -1)} · status ${json?.optInt("status", -1)}", style = MaterialTheme.typography.bodySmall)
                Text("messageId=${json?.optInt("messageId", -1)} submessageId=${json?.optInt("submessageId", -1)} length=${json?.optInt("dataLength", -1)} bytes", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                Text("Raw navigation payload is preserved in the observation record.", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun cellularRsrpSamples(observations: List<ObservationEntity>): List<Double> {
    val serving = observations.filter { it.type == "CELLULAR_INFO" && isServingCellRow(it) }
    val source = if (serving.isNotEmpty()) serving else observations.filter { it.type == "CELLULAR_INFO" }
    return source.asSequence()
        .mapNotNull { numericFieldLocal(it, "rsrp", "ssRsrp") }
        .filter { it.isFinite() }
        .toList()
        .takeLast(PanelScopePolicy.CELLULAR_RSRP_SAMPLE_LIMIT)
}

private fun isServingCellRow(row: ObservationEntity): Boolean = runCatching {
    val json = JSONObject(row.rawPayloadJson)
    json.optBoolean("registered", false) || json.optInt("connectionStatus", 0) == 1 || json.optInt("connectionStatus", 0) == 2
}.getOrDefault(false)

private fun latestServingCellRow(observations: List<ObservationEntity>): ObservationEntity? =
    observations.filter { it.type == "CELLULAR_INFO" && isServingCellRow(it) }
        .maxByOrNull { it.timestampUtcMs }
        ?: observations.filter { it.type == "CELLULAR_INFO" }.maxByOrNull { it.timestampUtcMs }

@Composable
private fun CellularScreen(obs: List<ObservationEntity>, analysis: AnalysisSnapshot) {
    val rows = obs.filter { it.type == "CELLULAR_INFO" }.takeLast(PanelScopePolicy.CELLULAR_HISTORY_ROW_LIMIT)
    val samples = cellularRsrpSamples(obs)
    val latest = latestServingCellRow(obs)
    val latestJson = latest?.let { runCatching { JSONObject(it.rawPayloadJson) }.getOrNull() }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { WindowScopeNotice(obs.size, "Serving-cell preference is independent of history: at most " + PanelScopePolicy.CELLULAR_HISTORY_ROW_LIMIT + " recent cellular rows are retained and " + PanelScopePolicy.OBSERVATION_DETAIL_ROW_LIMIT + " are displayed; RSRP sample cap=" + PanelScopePolicy.CELLULAR_RSRP_SAMPLE_LIMIT + ".") }
        item {
            MetricCard(
                "LIVE SERVING CELL",
                analysis.latestServingTechnology ?: latest?.technology ?: "UNAVAILABLE",
                "RSRP=${analysis.latestServingRsrpDbm?.let { String.format(Locale.ROOT, "%.1f dBm", it) } ?: "UNAVAILABLE"} · age=${analysis.latestCellAgeMs?.let { "${it} ms" } ?: "UNAVAILABLE"}"
            )
        }
        item {
    SignalCard(
        title = "Cellular RSRP · HISTORY",
        unit = "dBm",
        value = analysis.latestServingRsrpDbm ?: analysis.averageRsrpDbm,
        samples = samples,
        scopeDescription = PanelScopePolicy.describe(
            population = "finite serving-cell CELLULAR_INFO RSRP values (all-cell fallback only if no serving row exists)",
            statistic = "DISPLAY: latest serving value or window-mean fallback; PLOT: history",
            sampleCount = samples.size,
            sampleLimit = PanelScopePolicy.CELLULAR_RSRP_SAMPLE_LIMIT,
            windowCount = obs.size,
            windowLimit = PanelScopePolicy.OBSERVATION_WINDOW_LIMIT,
            unit = "dBm",
            timeBasis = "newest sequence-ordered observation window; elapsed duration varies"
        )
    )
}
        item {
            MetricCard(
                "LIVE CELLULAR FEED",
                samples.size.toString(),
                "explicit refresh=${analysis.freshCellRequestSamples} · callbacks=${analysis.cellularCallbackSamples} · total observations=${analysis.cellularCount}"
            )
        }
        if (latestJson != null) {
            item {
                Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("SERVING CELL", style = MaterialTheme.typography.titleMedium)
                        Text("${latest?.technology ?: "UNKNOWN"}  MCC ${latestJson.optString("mcc", "—")}  MNC ${latestJson.optString("mnc", "—")}")
                        Text("PCI ${latestJson.opt("pci")}  TAC ${latestJson.opt("tac")}  EARFCN ${latestJson.opt("earfcn")}", style = MaterialTheme.typography.labelMedium)
                        Text("RSRP ${latestJson.opt("rsrp")} · RSRQ ${latestJson.opt("rsrq")} · RSSNR ${latestJson.opt("rssnr")}", style = MaterialTheme.typography.labelMedium)
                        Text("Trigger ${latestJson.optString("acquisitionTrigger", "UNKNOWN")} · freshness ${latestJson.optString("freshness", "UNKNOWN")}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        items(rows.takeLast(PanelScopePolicy.OBSERVATION_DETAIL_ROW_LIMIT), key = { it.observationId }) { ObservationRow(it) }
    }
}

private fun numericFieldLocal(row: ObservationEntity, vararg keys: String): Double? {
    fun read(jsonText: String): Double? = runCatching {
        val json = JSONObject(jsonText)
        keys.firstNotNullOfOrNull { key ->
            when (val value = json.opt(key)) {
                is Number -> value.toDouble()
                else -> null
            }
        }
    }.getOrNull()
    return read(row.rawPayloadJson) ?: read(row.normalizedPayloadJson)
}


@Composable
private fun SensorsScreen(obs: List<ObservationEntity>, analysis: AnalysisSnapshot) {
    val rows = obs.filter { it.source == "SENSOR" }.takeLast(PanelScopePolicy.SENSOR_DETAIL_ROW_LIMIT)
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { WindowScopeNotice(obs.size, "The sensor list displays at most " + PanelScopePolicy.SENSOR_DETAIL_ROW_LIMIT + " newest rows; the summary uses the shared window.") }
        item { MetricCard("Sensor observations", analysis.sensorCount.toString(), analysis.estimatedSensorMagnitude?.let { String.format(Locale.ROOT, "Mean vector magnitude %.3f", it) } ?: "UNAVAILABLE") }
        items(rows, key = { it.observationId }) { ObservationRow(it) }
    }
}

@Composable
private fun TimelineScreen(obs: List<ObservationEntity>, analysis: AnalysisSnapshot) {
    // The W8 observation list is an immutable snapshot; avoid sorting/remapping it on unrelated recompositions.
    val timeline = remember(obs) {
        SessionAnalysisEngine().timeline(obs).takeLast(PanelScopePolicy.TIMELINE_POINT_LIMIT)
    }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { WindowScopeNotice(obs.size, "Timeline rows are further capped to the newest " + PanelScopePolicy.TIMELINE_POINT_LIMIT + " entries.") }
        item { MetricCard("Unified timeline", timeline.size.toString(), "monotonic ordering preferred") }
        items(timeline, key = { it.sequence }) { p ->
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("#${p.sequence} ${p.type}", fontFamily = FontFamily.Monospace)
                    Text(p.technology)
                }
            }
        }
    }
}

internal fun sessionLifecycleSummary(state: String?): String = when (state) {
    "READY" -> "READY - waiting for acquisition to start"
    "RECORDING" -> "RECORDING - observations are being collected and persisted"
    "STOPPING" -> "STOPPING - waiting for writer drain and finalization"
    "COMPLETED" -> "COMPLETED - persisted session is finalized"
    "CRASH_CLOSED" -> "CRASH_CLOSED - closed after process interruption"
    null -> "NO SESSION - no persisted session selected"
    else -> "UNKNOWN - persisted lifecycle state: $state"
}

@Composable
private fun SessionScreen(
    sessions: List<SessionEntity>,
    selectedSession: SessionEntity?,
    selectedSessionObservationCount: Int,
    managementMessage: String?,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onExportSelectedSession: (String) -> Unit,
    onExportFusionPackage: (String) -> Unit
) {
    var pendingDeleteSession by remember { mutableStateOf<SessionEntity?>(null) }
    val canExportSelected = SessionExportEligibilityPolicy.canExportArchive(selectedSession?.lifecycleState)
    val canExportFusion = SessionExportEligibilityPolicy.canExportFusionPackage(
        selectedSession?.lifecycleState,
        selectedSessionObservationCount
    )
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        managementMessage?.let { status ->
            item(key = "session-management-status") {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        item(key = "selected-session-actions") {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SELECTED SESSION // EXPORT ACTIONS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (selectedSession == null) {
                        Text("No persisted session is available.")
                    } else {
                        Text(selectedSession.sessionId, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        Text("Persisted lifecycle: ${selectedSession.lifecycleState}", style = MaterialTheme.typography.labelMedium, color = HorizonColors.observed)
                        Text(sessionLifecycleSummary(selectedSession.lifecycleState), style = MaterialTheme.typography.bodySmall)
                        Text("Persisted observations: ${selectedSessionObservationCount}", style = MaterialTheme.typography.labelSmall)
                        Text(
                            if (canExportSelected) "Closed-session snapshot is eligible for export."
                            else "Only COMPLETED or CRASH_CLOSED sessions are exportable. Active, pending, unknown or non-terminal lifecycle states are blocked.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = { onExportSelectedSession(selectedSession.sessionId) },
                            enabled = canExportSelected,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("EXPORT SELECTED SESSION") }
                        OutlinedButton(
                            onClick = { onExportFusionPackage(selectedSession.sessionId) },
                            enabled = canExportFusion,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("EXPORT FUSION PACKAGE") }
                        val canDeleteSelected = selectedSession.lifecycleState == "COMPLETED" ||
                            selectedSession.lifecycleState == "CRASH_CLOSED"
                        OutlinedButton(
                            onClick = { pendingDeleteSession = selectedSession },
                            enabled = canDeleteSelected,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("DELETE SELECTED SESSION") }
                        if (!canDeleteSelected) {
                            Text("Active or non-terminal sessions cannot be deleted.", style = MaterialTheme.typography.labelSmall)
                        }
                        if (canExportSelected && selectedSessionObservationCount == 0) {
                            Text("This session contains no observations; a Fusion Package cannot be generated.", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        item(key = "session-history-title") {
            Text("SESSION HISTORY", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        items(sessions, key = { it.sessionId }) { session ->
            val isSelected = session.sessionId == selectedSession?.sessionId
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            session.sessionId,
                            modifier = Modifier.weight(1f),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedButton(onClick = { onSelectSession(session.sessionId) }) {
                            Text(if (isSelected) "SELECTED" else "SELECT")
                        }
                    }
                    Text("Persisted lifecycle: ${session.lifecycleState}")
                    Text(sessionLifecycleSummary(session.lifecycleState), style = MaterialTheme.typography.bodySmall)
                    Text("Started ${formatUtc(session.startTimeMs)}")
                    session.endTimeMs?.let { Text("Ended ${formatUtc(it)}") }
                    OutlinedButton(
                        onClick = { pendingDeleteSession = session },
                        enabled = session.lifecycleState == "COMPLETED" || session.lifecycleState == "CRASH_CLOSED"
                    ) { Text("DELETE SESSION") }
                }
            }
        }
    }
    pendingDeleteSession?.let { session ->
        Dialog(onDismissRequest = { pendingDeleteSession = null }) {
            Card(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("DELETE SAVED SESSION?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("This permanently deletes session ${session.sessionId} and its saved observations. This action cannot be undone.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pendingDeleteSession = null }) { Text("CANCEL") }
                        Button(
                            onClick = {
                                pendingDeleteSession = null
                                onDeleteSession(session.sessionId)
                            }
                        ) { Text("DELETE") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AntennaScreen(domain: GnssDomainSnapshot, analysisWindowCount: Int) {
    val stats = domain.signalStatistics
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { WindowScopeNotice(analysisWindowCount, "Antenna and satellite statistics are derived from the recent observation window; hardware calibration is not inferred.") }
        item {
            MetricCard(
                "GNSS ANTENNA CAPABILITY",
                if (domain.antennaEvidence.isEmpty()) "UNAVAILABLE / NOT OBSERVED" else "OBSERVED",
                if (domain.antennaEvidence.isEmpty()) "No GnssAntennaInfo observation was persisted in this session."
                else "${domain.antennaEvidence.size} raw antenna-info observations preserved."
            )
        }
        item {
            MetricCard(
                "OBSERVED RECEIVER CONTEXT",
                stats.sampleCount.toString(),
                "C/N0 samples · avg=${stats.averageCn0DbHz?.let { String.format(Locale.ROOT, "%.2f dB-Hz", it) } ?: "UNAVAILABLE"} · " +
                    "elevation avg=${stats.averageElevationDegrees?.let { String.format(Locale.ROOT, "%.1f°", it) } ?: "UNAVAILABLE"}"
            )
        }
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("OBSERVED FREQUENCIES", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (stats.distinctFrequenciesHz.isEmpty()) "UNAVAILABLE"
                        else stats.distinctFrequenciesHz.joinToString(" · ") { String.format(Locale.ROOT, "%.0f MHz", it / 1_000_000.0) },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("These are receiver-observed GNSS frequencies, not antenna gain measurements.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ANTENNA HARDWARE EVIDENCE", style = MaterialTheme.typography.titleMedium)
                    if (domain.antennaEvidence.isEmpty()) {
                        Text("Phase center / gain-correction hardware metadata is not observed in this session.", style = MaterialTheme.typography.bodySmall)
                        Text("No radiation pattern, gain, efficiency or phase-center calibration is inferred.", style = MaterialTheme.typography.labelSmall)
                    } else {
                        domain.antennaEvidence.takeLast(PanelScopePolicy.ANTENNA_DETAIL_RECORD_LIMIT).forEachIndexed { index, a ->
                            Text("#${index + 1} freq=${a.carrierFrequencyMHz?.let { String.format(Locale.ROOT, "%.3f MHz", it) } ?: "UNAVAILABLE"}", fontWeight = FontWeight.SemiBold)
                            Text("PCO: ${a.phaseCenterOffset ?: "UNAVAILABLE"}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            Text("PCV: ${a.phaseCenterVariationCorrections ?: "UNAVAILABLE"}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            Text("Gain corrections: ${a.signalGainCorrections ?: "UNAVAILABLE"}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogsScreen(obs: List<ObservationEntity>) {
    val entries = obs
        .filter { it.type == "SYSTEM_EVENT" || it.type == "ERROR_EVENT" }
        .takeLast(PanelScopePolicy.LOG_HISTORY_ROW_LIMIT)

    LazyColumn(
        Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { WindowScopeNotice(obs.size, "The internal log filters to system/error events and keeps at most " + PanelScopePolicy.LOG_HISTORY_ROW_LIMIT + " entries.") }
        item {
            MetricCard(
                "Internal Log",
                entries.size.toString(),
                if (entries.isEmpty()) {
                    "NO PERSISTED SYSTEM/ERROR EVENTS FOR THIS SESSION"
                } else {
                    "Persisted Horizon Observatory application events"
                }
            )
        }

        if (entries.isEmpty()) {
            item {
                Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                    Column(
                        Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("LOG STREAM EMPTY", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Start a session to create SESSION_STARTED and lifecycle events. " +
                                "Source failures are recorded as ERROR_EVENT records.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        } else {
            items(entries, key = { it.observationId }) { entry ->
                val payload = runCatching { JSONObject(entry.rawPayloadJson) }.getOrNull()
                val isError = entry.type == "ERROR_EVENT"
                val title = if (isError) {
                    "ERROR · ${payload?.optString("source", entry.provider) ?: entry.provider}"
                } else {
                    payload?.optString("event", "SYSTEM_EVENT") ?: "SYSTEM_EVENT"
                }
                val details = if (isError) {
                    payload?.optString("message", "")?.takeIf { it.isNotBlank() } ?: "No error message recorded"
                } else {
                    payload?.optJSONObject("details")?.toString() ?: payload?.optString("details", "") ?: ""
                }

                Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "#${entry.sequenceNumber}  $title",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            formatUtc(entry.timestampUtcMs),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        if (details.isNotBlank()) {
                            Text(
                                details,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (isError) FontFamily.Monospace else FontFamily.Default
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportScreen(
    session: SessionEntity?,
    observations: List<ObservationEntity>,
    exportPath: String?,
    exportStatus: String,
    onGenerate: () -> Unit,
    onSave: () -> Unit,
    onReport: (horizon.observatory.export.ReportSection?) -> Unit,
    identityEntries: Int,
    identityStatus: String,
    onImportIdentity: () -> Unit
) {
    val audit = remember(observations) {
        IntegrityAudit.audit(
            observations.map { row ->
                RawObservationView(
                    sequenceNumber = row.sequenceNumber,
                    sourceMonotonicTimestampNs = row.monotonicTimestampNs,
                    ingestionMonotonicTimestampNs = row.ingestionMonotonicTimestampNs,
                    provider = row.provider,
                    timestampDomain = TimestampDomain.fromStoredValue(row.timestampDomain)
                )
            }
        )
    }
    val eventCount = observations.count { it.type == "SYSTEM_EVENT" }
    val errorCount = observations.count { it.type == "ERROR_EVENT" }
    val scrollState = rememberScrollState()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MetricCard("Export", if (exportPath != null) "READY" else "NOT GENERATED", exportStatus)
        MetricCard("Session", session?.sessionId ?: "NONE", session?.lifecycleState ?: "NO SESSION")
        Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("OBSERVATION WINDOW DIAGNOSTICS", style = MaterialTheme.typography.titleMedium)
                Text("Window integrity clean: ${audit.isClean}")
                Text("Window sequence contiguous: ${audit.sequenceContiguous}")
                Text("Window ingress timestamp complete: ${audit.ingestionTimestampedObservationCount == audit.observationCount}")
                Text("Window ingress time monotonic: ${audit.ingestionTimestampsNonDecreasing}")
                Text("Window source-time regressions: ${audit.sourceTimestampRegressions} (diagnostic, not a failure by itself)")
                Text("Displayed window: ${observations.size} observations  |  System events: $eventCount  |  Errors: $errorCount")
                Text("These values describe observations currently loaded by the UI. During recording they may cover only a recent window and do not certify the selected session or ZIP. Use dataset_manifest.json and integrity_audit.json inside a verified export for package integrity.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onGenerate, modifier = Modifier.weight(1f)) { Text("GENERATE PACKAGE") }
            OutlinedButton(onClick = onSave, enabled = exportPath != null, modifier = Modifier.weight(1f)) { Text("CHOOSE FOLDER & SAVE ZIP") }
        }
        Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SATELLITE IDENTITY TABLE", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Operator-supplied GNSS → NORAD mapping (CSV with source, evidence, validity window). Without it every satellite stays UNMATCHED and the predicted globe/passes stay empty. Nothing is guessed. Need a starting point? Reports → IDENTITY HINTS suggests UNVERIFIED rows from sky geometry; you review and confirm them.",
                    style = MaterialTheme.typography.labelSmall
                )
                Text("Loaded entries: $identityEntries", style = MaterialTheme.typography.labelMedium)
                if (identityStatus.isNotEmpty()) Text(identityStatus, style = MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick = onImportIdentity, modifier = Modifier.fillMaxWidth()) { Text("IMPORT IDENTITY CSV") }
                Text("Header: ${horizon.observatory.astronomy.identity.IdentityTableCsv.HEADER}", style = MaterialTheme.typography.labelSmall)
            }
        }
        Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SECTION REPORTS", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Markdown + CSV + SHA-256 per section, as a ZIP. Missing data is written NOT AVAILABLE; predicted values only in the separate, labelled PREDICTED reports.",
                    style = MaterialTheme.typography.labelSmall
                )
                Button(onClick = { onReport(null) }, modifier = Modifier.fillMaxWidth()) { Text("ALL REPORTS (ZIP)") }
                horizon.observatory.export.ReportSection.values().toList().chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { sec ->
                            OutlinedButton(onClick = { onReport(sec) }, modifier = Modifier.weight(1f)) { Text(sec.title.uppercase()) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.canvas)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("PACKAGE CONTENTS", style = MaterialTheme.typography.titleMedium)
                Text("dataset_manifest.json")
                Text("observations.json")
                Text("observations.csv")
                Text("horizon_session.sqlite")
                Text("session_events.json")
                Text("session_events.csv")
                Text("session_log.txt")
                Text("capabilities.json")
                Text("permissions.json")
                Text("integrity_audit.json")
                Text("checksums.sha256")
                Text("Choose a folder, then Horizon Observatory writes the verified ZIP there. Package data comes from persisted Room data and Horizon Observatory session logs; Android logcat is not silently represented as application data.", style = MaterialTheme.typography.labelSmall)
            }
        }
        exportPath?.let { path ->
            Text("Local package: $path", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DiagnosticsScreen(session: SessionEntity?, capabilityJson: String, analysis: AnalysisSnapshot) {
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { WindowScopeNotice(analysis.observationCount, "Sequence gaps and timestamp regressions here are measured inside this window only.") }
        item { MetricCard("Diagnostics", session?.lifecycleState ?: "NONE", "Sequence gaps ${analysis.sequenceGapCount}; timestamp violations ${(analysis.sourceTimestampRegressions + analysis.ingestionTimestampRegressions)}") }
        item {
            Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.canvas)) {
                Text(capabilityJson, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ObservationRow(item: ObservationEntity) {
    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("#${item.sequenceNumber}  ${item.type}", fontWeight = FontWeight.SemiBold)
            Text("${item.technology} / ${item.provider}", style = MaterialTheme.typography.labelSmall)
            Text("${item.capabilityState} / ${item.evidenceStatus} / ${item.timestampDomain}", style = MaterialTheme.typography.labelSmall)
            Text("sourceT=${item.monotonicTimestampNs ?: "UNAVAILABLE"}  ingressT=${item.ingestionMonotonicTimestampNs ?: "UNAVAILABLE"}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun MiniLineChart(samples: List<Double>, fixedCn0Axis: Boolean = false) {
    val finiteSamples = samples.filter { it.isFinite() }
    Box(
        Modifier.fillMaxWidth().height(104.dp).background(HorizonColors.canvas),
        contentAlignment = Alignment.Center
    ) {
        if (finiteSamples.isEmpty()) {
            Text("NO HISTORY DATA", style = MaterialTheme.typography.labelSmall)
        } else {
            Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                val plotLeft = if (fixedCn0Axis) 28.dp.toPx() else 0f
                val plotTop = if (fixedCn0Axis) 5.dp.toPx() else 0f
                val plotRight = if (fixedCn0Axis) size.width - 4.dp.toPx() else size.width
                val plotBottom = if (fixedCn0Axis) size.height - 4.dp.toPx() else size.height
                val plotWidth = (plotRight - plotLeft).coerceAtLeast(1f)
                val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)
                val dynamicMin = finiteSamples.minOrNull() ?: return@Canvas
                val dynamicMax = finiteSamples.maxOrNull() ?: return@Canvas
                val dynamicRange = (dynamicMax - dynamicMin).takeIf { it > 0.0001 } ?: 1.0

                if (fixedCn0Axis) {
                    val axisPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = 10.dp.toPx()
                        isAntiAlias = true
                    }
                    GnssCn0Axis.TICKS_DB_HZ.forEach { tick ->
                        val fraction = GnssCn0Axis.normalize(tick) ?: return@forEach
                        val y = plotBottom - fraction.toFloat() * plotHeight
                        drawLine(HorizonColors.grid, Offset(plotLeft, y), Offset(plotRight, y), strokeWidth = 1.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(tick.toInt().toString(), 0f, y + 3.dp.toPx(), axisPaint)
                    }
                }

                val path = Path()
                val coordinates = finiteSamples.mapIndexed { index, value ->
                    val fraction = if (fixedCn0Axis) {
                        GnssCn0Axis.normalize(value) ?: 0.0
                    } else {
                        ((value - dynamicMin) / dynamicRange).coerceIn(0.0, 1.0)
                    }
                    val x = if (finiteSamples.size == 1) {
                        plotLeft + plotWidth * 0.5f
                    } else {
                        plotLeft + plotWidth * index / (finiteSamples.size - 1).toFloat()
                    }
                    val y = plotBottom - fraction.toFloat() * plotHeight
                    Offset(x, y)
                }
                coordinates.forEachIndexed { index, point ->
                    if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                if (coordinates.size == 1) {
                    val center = if (fixedCn0Axis) coordinates.single() else Offset(size.width * 0.5f, size.height * 0.5f)
                    val radius = if (fixedCn0Axis) 4.dp.toPx() else 5.5f
                    drawCircle(color = HorizonColors.observed, radius = radius, center = center)
                } else {
                    val strokeWidth = if (fixedCn0Axis) 2.dp.toPx() else 3f
                    drawPath(path, color = HorizonColors.observed, style = Stroke(width = strokeWidth))
                }
            }
        }
    }
}

@Composable
private fun TimestampedLineChart(points: List<Pair<Double, Double>>) {
    Box(
        Modifier.fillMaxWidth().height(132.dp).background(HorizonColors.canvas),
        contentAlignment = Alignment.Center
    ) {
        if (points.isEmpty()) {
            Text("NO TIMESTAMPED AGC HISTORY", style = MaterialTheme.typography.labelSmall)
        } else {
            Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                val minX = points.minOf { it.first }
                val maxX = points.maxOf { it.first }
                val minY = points.minOf { it.second }
                val maxY = points.maxOf { it.second }
                val xSpan = (maxX - minX).takeIf { it > 0.0 } ?: 1.0
                val ySpan = (maxY - minY).takeIf { it > 0.0001 } ?: 1.0
                val left = 22f
                val right = size.width - 4f
                val top = 6f
                val bottom = size.height - 20f
                val plotWidth = (right - left).coerceAtLeast(1f)
                val plotHeight = (bottom - top).coerceAtLeast(1f)
                val path = Path()
                points.forEachIndexed { index, point ->
                    val x = left + plotWidth * ((point.first - minX) / xSpan).toFloat()
                    val y = top + plotHeight * (1f - ((point.second - minY) / ySpan).toFloat())
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = HorizonColors.observed, style = Stroke(width = 3f))
                val ticks = if (maxX > minX) listOf(minX, (minX + maxX) / 2.0, maxX) else listOf(minX)
                ticks.forEach { tick ->
                    val x = left + plotWidth * ((tick - minX) / xSpan).toFloat()
                    drawLine(HorizonColors.grid, Offset(x, top), Offset(x, bottom), strokeWidth = 1f)
                    drawContext.canvas.nativeCanvas.drawText(String.format(Locale.ROOT, "%.1f", tick), x - 12f, size.height - 3f, android.graphics.Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = 10f
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                    })
                }
                val labelPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.LTGRAY
                    textSize = 10f
                    isAntiAlias = true
                }
                drawContext.canvas.nativeCanvas.drawText(String.format(Locale.ROOT, "%.1f", maxY), 1f, top + 8f, labelPaint)
                drawContext.canvas.nativeCanvas.drawText(String.format(Locale.ROOT, "%.1f", minY), 1f, bottom, labelPaint)
            }
        }
    }
}

private fun formatUtc(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

internal object HorizonColors {
    val background = Color(0xFF050B0D)
    val canvas = Color(0xFF071316)
    val surface = Color(0xFF0B1B1F)
    val instrument = Color(0xFF091417)
    val border = Color(0xFF2D6864)
    val grid = Color(0xFF245B58)
    val observed = Color(0xFF63E2DE)
    val signal = Color(0xFF4FC3B8)
    val derived = Color(0xFF7FD6B0)
    val propagated = Color(0xFF59C9A7)
    val warning = Color(0xFFE4B25D)
    val critical = Color(0xFFE16D69)
    val text = Color(0xFFD9E8EA)
    val muted = Color(0xFF789B98)
}

@Composable
private fun InstrumentTopBar(
    title: String,
    showBrand: Boolean,
    active: Boolean,
    analysisUpdating: Boolean,
    onOpenMore: () -> Unit,
) {
    var moreMenuExpanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.statusBarsPadding(),
        color = HorizonColors.instrument,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    if (showBrand) BrandMark()
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = HorizonColors.text,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (analysisUpdating) {
                        Text(
                            "ANALYSIS UPDATING · LAST RESULT RETAINED",
                            style = MaterialTheme.typography.labelSmall,
                            color = HorizonColors.warning,
                            maxLines = 1,
                            softWrap = false,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { moreMenuExpanded = true },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Open More menu" },
                    ) {
                        Text(
                            "⋮",
                            style = MaterialTheme.typography.headlineSmall,
                            color = HorizonColors.text,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    DropdownMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("More") },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenMore()
                            },
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .background(
                                if (active) HorizonColors.observed else HorizonColors.muted,
                                RoundedCornerShape(50)
                            )
                    )
                    Text(
                        if (active) "LIVE" else "IDLE",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) HorizonColors.observed else HorizonColors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(HorizonColors.border)
            )
        }
    }
}

@Composable
private fun HorizonTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = HorizonColors.observed,
        onPrimary = HorizonColors.background,
        secondary = HorizonColors.signal,
        onSecondary = HorizonColors.background,
        tertiary = HorizonColors.derived,
        background = HorizonColors.background,
        onBackground = HorizonColors.text,
        surface = HorizonColors.surface,
        onSurface = HorizonColors.text,
        surfaceVariant = HorizonColors.instrument,
        onSurfaceVariant = HorizonColors.muted,
        outline = HorizonColors.border,
        error = HorizonColors.critical,
        onError = HorizonColors.background
    )
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(7.dp),
            large = RoundedCornerShape(9.dp)
        ),
        content = content
    )
}

@Preview(name = "Horizon dark", showBackground = true)
@Composable
private fun BrandMarkDarkPreview() {
    HorizonTheme {
        Surface(color = HorizonColors.instrument) {
            BrandMark(Modifier.padding(16.dp))
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun BrandMarkLightPreview() {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF006D68),
            onSurfaceVariant = Color(0xFF455A58)
        )
    ) {
        Surface(color = Color.White) {
            BrandMark(Modifier.padding(16.dp), size = BrandMarkSize.Regular, emphasis = BrandMarkEmphasis.Accent)
        }
    }
}

@Preview(name = "Night vision red palette (preview only)", showBackground = true)
@Composable
private fun BrandMarkNightVisionPreview() {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFFF6B6B),
            onPrimary = Color(0xFF250000),
            background = Color(0xFF100000),
            onBackground = Color(0xFFFFBBBB),
            surface = Color(0xFF1A0303),
            onSurface = Color(0xFFFFDCDC),
            surfaceVariant = Color(0xFF220707),
            onSurfaceVariant = Color(0xFFFFAAAA),
            outline = Color(0xFF7A3030)
        )
    ) {
        Surface(color = Color(0xFF100000)) {
            BrandMark(Modifier.padding(16.dp), size = BrandMarkSize.Regular, emphasis = BrandMarkEmphasis.Accent)
        }
    }
}

@Preview(name = "Persian RTL", locale = "fa", showBackground = true)
@Composable
private fun BrandMarkPersianRtlPreview() {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = lightColorScheme(
                primary = Color(0xFF006D68),
                onSurfaceVariant = Color(0xFF455A58)
            )
        ) {
            Surface(color = Color.White) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.about_title), color = Color(0xFF182321))
                    BrandMark()
                }
            }
        }
    }
}


/**
 * Location Continuity: keeps Horizon's foreground GNSS acquisition running (existing ObservatoryService).
 * State comes from the service via ContinuityStatusHub and the pure ContinuityUiReducer; nothing here is
 * placeholder data. It does NOT claim to defeat interference or to feed other apps.
 */
@Composable
private fun LocationContinuityCard(onRequestPermissions: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val controller = remember { horizon.observatory.resilience.EmergencyNavigationController(ctx) }
    val service by horizon.observatory.resilience.ContinuityStatusHub.state.collectAsStateWithLifecycle()
    val debouncer = remember { horizon.observatory.resilience.ContinuityUiDebouncer() }
    var requestedAtMs by remember { mutableStateOf<Long?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1_000L); tick++ } }
    @Suppress("UNUSED_VARIABLE") val tickRead = tick // 1 Hz refresh of permission/location/pref and the debouncer

    val nowMs = android.os.SystemClock.elapsedRealtime()
    val requested = controller.enabled
    val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val locationManager = ctx.getSystemService(LocationManager::class.java)
    val locationOn = locationManager != null && androidx.core.location.LocationManagerCompat.isLocationEnabled(locationManager)
    val notificationsOn = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    val target = horizon.observatory.resilience.ContinuityUiReducer.reduce(
        horizon.observatory.resilience.ContinuityInputs(requested, service, hasFine, locationOn, requestedAtMs?.let { nowMs - it })
    )
    val shown = debouncer.update(target, nowMs)
    val headlineColor = when (shown) {
        horizon.observatory.resilience.ContinuityUiState.ACTIVE -> HorizonColors.observed
        horizon.observatory.resilience.ContinuityUiState.OFF, horizon.observatory.resilience.ContinuityUiState.STOPPING -> HorizonColors.muted
        else -> HorizonColors.warning
    }
    val stopping = shown == horizon.observatory.resilience.ContinuityUiState.STOPPING
    // Primary button only when there is something to start or fix; a healthy running mode offers just "TURN OFF".
    val showPrimary = !requested || shown == horizon.observatory.resilience.ContinuityUiState.PERMISSION_REQUIRED ||
        shown == horizon.observatory.resilience.ContinuityUiState.LOCATION_OFF ||
        shown == horizon.observatory.resilience.ContinuityUiState.FAILED

    Card3D(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("LOCATION CONTINUITY", style = MaterialTheme.typography.labelSmall)
            Text(horizon.observatory.resilience.ContinuityCopy.headline(shown), color = headlineColor, fontWeight = FontWeight.Bold)
            if (shown == horizon.observatory.resilience.ContinuityUiState.DEGRADED) {
                Text(
                    "State: ${service.navigationState?.name ?: "UNKNOWN"}. Any position shown by Horizon is labelled observed or estimated.",
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (requested && !notificationsOn) {
                Text("Notifications are off: the foreground notification and its Turn off button may be hidden.", style = MaterialTheme.typography.labelSmall, color = HorizonColors.warning)
            }
            Text(horizon.observatory.resilience.ContinuityCopy.LIMITS, style = MaterialTheme.typography.labelSmall, color = HorizonColors.muted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showPrimary) {
                    Button(
                        onClick = {
                            if (!hasFine) {
                                onRequestPermissions()
                            } else if (!locationOn) {
                                ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                            } else {
                                controller.updateEnabled(true)
                                requestedAtMs = android.os.SystemClock.elapsedRealtime()
                                ContextCompat.startForegroundService(
                                    ctx,
                                    Intent(ctx, ObservatoryService::class.java)
                                        .setAction(ObservatoryService.ACTION_SET_EMERGENCY_NAVIGATION)
                                        .putExtra(ObservatoryService.EXTRA_ENABLED, true)
                                )
                            }
                        },
                        enabled = !stopping,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            when {
                                !hasFine -> "GRANT LOCATION PERMISSION"
                                !locationOn -> "OPEN LOCATION SETTINGS"
                                shown == horizon.observatory.resilience.ContinuityUiState.FAILED -> "RETRY"
                                else -> "KEEP GNSS ACTIVE"
                            }
                        )
                    }
                }
                if (requested && !stopping) {
                    OutlinedButton(
                        onClick = {
                            controller.updateEnabled(false)
                            requestedAtMs = null
                            ctx.startService(
                                Intent(ctx, ObservatoryService::class.java)
                                    .setAction(ObservatoryService.ACTION_SET_EMERGENCY_NAVIGATION)
                                    .putExtra(ObservatoryService.EXTRA_ENABLED, false)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("TURN OFF") }
                }
            }
        }
    }
}

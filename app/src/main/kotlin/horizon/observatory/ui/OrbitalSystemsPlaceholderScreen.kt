package horizon.observatory.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import horizon.observatory.astronomy.CatalogedOrbit
import horizon.observatory.astronomy.catalog.OrbitCatalogIngestReport
import horizon.observatory.astronomy.catalog.OrbitCatalogSources
import horizon.observatory.astronomy.catalog.OrbitFetchRequest
import horizon.observatory.astronomy.propagation.PropagationResult
import horizon.observatory.astronomy.time.PropagationTime
import horizon.observatory.core.di.HorizonContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Source-backed orbital catalog and SGP4/SDP4 workbench.
 * Screen entry reads only the local cache; public catalog refresh is always operator-initiated.
 * Propagation results remain in TEME and are never merged into receiver-observed GNSS evidence.
 */
@Composable
fun OrbitalSystemsPlaceholderScreen(
    container: HorizonContainer,
    onBackToScience: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var orbits by remember { mutableStateOf<List<CatalogedOrbit>>(emptyList()) }
    var selectedNoradId by remember { mutableStateOf<Long?>(null) }
    var search by remember { mutableStateOf("") }
    var loadingCache by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var propagating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var ingestReport by remember { mutableStateOf<OrbitCatalogIngestReport?>(null) }
    var propagation by remember { mutableStateOf<PropagationResult?>(null) }
    var propagationNoradId by remember { mutableStateOf<Long?>(null) }

    suspend fun loadLocalCatalog() {
        loadingCache = true
        try {
            orbits = container.orbitDataSource.getAllOrbits().sortedBy { it.record.displayName.lowercase() }
            if (selectedNoradId == null || orbits.none { it.record.noradCatId == selectedNoradId }) {
                selectedNoradId = orbits.firstOrNull()?.record?.noradCatId
            }
            message = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Local catalog read failed: ${e.javaClass.simpleName}: ${e.message}"
        } finally {
            loadingCache = false
        }
    }

    LaunchedEffect(container) { loadLocalCatalog() }

    val selected = orbits.firstOrNull { it.record.noradCatId == selectedNoradId }
    val filtered = remember(orbits, search) {
        orbits.filter {
            it.record.displayName.contains(search, ignoreCase = true) ||
                it.record.noradCatId.toString().contains(search)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("ORBITAL SYSTEMS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "OFFLINE-FIRST CATALOG • SGP4 / SDP4 PROPAGATION",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CATALOG CACHE", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (loadingCache) "Reading local catalog…" else "${orbits.size} stored orbital element sets")
                Text(
                    "Entering this screen does not access the network. Refresh is a separate public HTTPS request and sends no device or observation data.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = {
                        scope.launch {
                            refreshing = true
                            propagation = null
                            try {
                                val report = withContext(Dispatchers.IO) {
                                    container.orbitCatalogIngestor.ingest(
                                        OrbitFetchRequest(OrbitCatalogSources.CELESTRAK_GPS_OPS)
                                    )
                                }
                                ingestReport = report
                                loadLocalCatalog()
                                message = if (report.failureReason != null) {
                                    "Catalog refresh ${report.outcome}: ${report.failureReason}"
                                } else {
                                    "Refresh ${report.outcome}: ${report.stored} stored; ${report.keptExistingNewerEpoch} newer local records retained."
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = "Catalog refresh failed: ${e.javaClass.simpleName}: ${e.message}"
                            } finally {
                                refreshing = false
                            }
                        }
                    },
                    enabled = !refreshing && !loadingCache && !propagating,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (refreshing) "REFRESHING PUBLIC CATALOG…" else "REFRESH GPS OPERATIONAL CATALOG") }
                ingestReport?.let { report ->
                    Text(
                        "${report.source} • HTTP ${report.httpStatus ?: "—"} • parsed ${report.parsedAccepted} • skipped ${report.parsedSkipped} • stored ${report.stored}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (report.warnings.isNotEmpty()) {
                        Text("Parser warnings: ${report.warnings.size}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ORBITAL ELEMENT SETS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Filter by name or NORAD ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text(
                        if (loadingCache) "Loading local records…" else "No cached records. Use the explicit refresh action above.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    filtered.take(40).forEach { orbit ->
                        val record = orbit.record
                        OutlinedButton(
                            onClick = {
                                selectedNoradId = record.noradCatId
                                propagation = null
                                propagationNoradId = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${record.displayName}  •  NORAD ${record.noradCatId}", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "SOURCE ${orbit.provenance.source} • ID ${orbit.provenance.sourceIdentifier ?: "not supplied"}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    "Epoch ${record.epochRaw} • retrieved ${formatUtc(orbit.provenance.retrievedAt.value)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                    if (filtered.size > 40) Text("Showing first 40 of ${filtered.size} matches.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        selected?.let { orbit ->
            val record = orbit.record
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("SELECTED ELEMENT SET", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("${record.displayName} • NORAD ${record.noradCatId}")
                    Text("SOURCE: ${orbit.provenance.source} • FORMAT: ${orbit.provenance.format}", style = MaterialTheme.typography.labelSmall)
                    Text("SOURCE IDENTIFIER: ${orbit.provenance.sourceIdentifier ?: "not supplied"}", style = MaterialTheme.typography.labelSmall)
                    Text("CATALOG EPOCH (UTC): ${record.epochRaw}", style = MaterialTheme.typography.bodySmall)
                    Text("RETRIEVED (DEVICE-CLOCK UTC): ${formatUtc(orbit.provenance.retrievedAt.value)}", style = MaterialTheme.typography.bodySmall)
                    Text("MEAN MOTION: ${formatNumber(record.meanMotionRevPerDay)} rev/day • ECCENTRICITY: ${formatNumber(record.eccentricity)}", style = MaterialTheme.typography.bodySmall)
                    Text("TWO-BODY SEMI-MAJOR AXIS DISPLAY ESTIMATE: ${formatNumber(record.derivedSemiMajorAxisKmTwoBody)} km", style = MaterialTheme.typography.bodySmall)
                    Text("This two-body value is a display convenience only; it is not used by SGP4/SDP4.", style = MaterialTheme.typography.labelSmall)
                    val now = container.deviceClock.nowUtcMillis()
                    val dataAge = orbit.dataAgeMs(now)
                    val epochAge = orbit.epochAgeMs(now)
                    Text("DATA AGE: ${formatAge(dataAge)} • ELEMENT EPOCH AGE: ${formatAge(epochAge)}", style = MaterialTheme.typography.bodySmall)
                    Text("Ages use the device wall clock; this clock is not independently verified against GNSS time.", style = MaterialTheme.typography.labelSmall)
                    Button(
                        onClick = {
                            scope.launch {
                                propagating = true
                                propagation = null
                                propagationNoradId = record.noradCatId
                                try {
                                    val at = PropagationTime.fromDeviceClock(container.deviceClock)
                                    propagation = withContext(Dispatchers.Default) {
                                        container.orbitPropagationEngine.propagate(record, at)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    message = "Propagation request failed: ${e.javaClass.simpleName}: ${e.message}"
                                } finally {
                                    propagating = false
                                }
                            }
                        },
                        enabled = !propagating && !refreshing && !loadingCache,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (propagating) "PROPAGATING…" else "PROPAGATE NOW (DEVICE-CLOCK UTC)") }
                }
            }
        }

        if (propagation != null && propagationNoradId == selectedNoradId) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("DERIVED PROPAGATION RESULT", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    when (val result = propagation) {
                        is PropagationResult.Success -> {
                            val state = result.state
                            Text("FRAME: TEME (True Equator, Mean Equinox)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text("POSITION (km): x ${formatNumber(state.xKm)} • y ${formatNumber(state.yKm)} • z ${formatNumber(state.zKm)}", style = MaterialTheme.typography.bodySmall)
                            Text("VELOCITY (km/s): vx ${formatNumber(state.vxKmS)} • vy ${formatNumber(state.vyKmS)} • vz ${formatNumber(state.vzKmS)}", style = MaterialTheme.typography.bodySmall)
                            Text("MODEL: ${result.modelUsed.name} • ΔT FROM EPOCH: ${formatNumber(result.minutesFromEpoch)} min", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "ENGINE: ${result.engine.engineName} • BACKEND: ${result.engine.backendName ?: "unavailable"} ${result.engine.backendVersion ?: ""}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("REFERENCE- VECTOR STATUS: ${result.engine.verification.name}", style = MaterialTheme.typography.labelSmall)
                            Text(
                                "This is a derived TEME state, not an observed GNSS measurement. No ECEF/ITRF conversion, observer geometry, covariance, or accuracy guarantee is provided here.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        is PropagationResult.Failure -> {
                            Text("PROPAGATION NOT AVAILABLE: ${result.reason}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                            Text(result.detail, style = MaterialTheme.typography.bodySmall)
                            Text("No alternate two-body result is substituted.", style = MaterialTheme.typography.bodySmall)
                        }
                        null -> Unit
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        OutlinedButton(onClick = onBackToScience, modifier = Modifier.fillMaxWidth()) { Text("BACK TO SCIENCE") }
    }
}

private val orbitWorkbenchUtcFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)

private fun formatUtc(epochMillis: Long): String = orbitWorkbenchUtcFormatter.format(Instant.ofEpochMilli(epochMillis))

private fun formatNumber(value: Double): String = if (value.isFinite()) "%.6f".format(java.util.Locale.US, value) else "non-finite"

private fun formatAge(ageMs: Long): String = when {
    ageMs < 0L -> "CLOCK INCONSISTENCY (${ageMs} ms)"
    ageMs < 60L * 60L * 1000L -> "${ageMs / 60_000L} min"
    ageMs < 24L * 60L * 60L * 1000L -> "${ageMs / 3_600_000L} h"
    else -> "${ageMs / 86_400_000L} d"
}
package horizon.neurallab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import horizon.neurallab.contracts.GnssLoggerImportSummary
import java.util.Locale

/**
 * Reusable local GNSSLogger intake surface embedded in the Fusion observatory.
 */
@Composable
fun NeuralLabImportPanel(
    isImporting: Boolean,
    summary: GnssLoggerImportSummary?,
    errorMessage: String?,
    onImport: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("LOCAL, READ-ONLY CSV IMPORT", style = MaterialTheme.typography.titleSmall)
        Text("Only aggregate Raw-row metrics are retained in UI state. The file, URI and raw rows are not sent to Fusion.")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = onImport, enabled = !isImporting) {
                Text(if (isImporting) "READING CSV…" else "CHOOSE GNSSLOGGER CSV")
            }
            if (isImporting) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
        Text(
            "Limits: 10 MiB file · 200,000 Raw rows · 64 KiB per line",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (errorMessage != null) {
            Text(
                "Import failed: $errorMessage",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        summary?.let { result ->
            MetricRow("File bytes read", formatBytes(result.bytesRead))
            MetricRow("Valid / rejected rows", "${result.validRows} / ${result.invalidRows}")
            MetricRow("Unique satellites", result.uniqueSatellites.toString())
            result.cn0Summary?.let { cn0 ->
                MetricRow("C/N0 min / mean / max", "${formatCn0(cn0.minimumDbHz)} / ${formatCn0(cn0.meanDbHz)} / ${formatCn0(cn0.maximumDbHz)} dB-Hz")
            }
            if (result.issues.isNotEmpty()) {
                Text("Row issues (${result.invalidRows}; showing ${result.issues.size})", style = MaterialTheme.typography.labelMedium)
                result.issues.forEach { issue ->
                    Text("Line ${issue.lineNumber}: ${issue.reason}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/**
 * Legacy module preview, not routed as a separate application destination.
 */
@Composable
fun NeuralLabScreen(
    isImporting: Boolean,
    summary: GnssLoggerImportSummary?,
    errorMessage: String?,
    onImport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("NEURAL LAB", style = MaterialTheme.typography.headlineSmall)
        Text(
            "GNSSLOGGER RAW CSV INTAKE",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Local, read-only import", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Select a GNSSLogger CSV document. Only Raw measurement rows are summarized; the source file and URI are not retained."
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(onClick = onImport, enabled = !isImporting) {
                        Text(if (isImporting) "READING CSV…" else "CHOOSE GNSSLOGGER CSV")
                    }
                    if (isImporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                Text(
                    "Limits: 10 MiB file · 200,000 Raw rows · 64 KiB per line",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (errorMessage != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Import not completed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                    Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        summary?.let { result ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("IMPORT SUMMARY", style = MaterialTheme.typography.titleMedium)
                    MetricRow("File bytes read", formatBytes(result.bytesRead))
                    MetricRow("Raw rows", result.rawRows.toString())
                    MetricRow("Valid / rejected rows", "${result.validRows} / ${result.invalidRows}")
                    MetricRow("Unique satellites", result.uniqueSatellites.toString())

                    result.cn0Summary?.let { cn0 ->
                        Spacer(Modifier.height(4.dp))
                        Text("C/N0 (dB-Hz)", style = MaterialTheme.typography.titleSmall)
                        MetricRow("Minimum", formatCn0(cn0.minimumDbHz))
                        MetricRow("Mean", formatCn0(cn0.meanDbHz))
                        MetricRow("Maximum", formatCn0(cn0.maximumDbHz))
                    } ?: Text(
                        "No valid C/N0 observations were accepted.",
                        style = MaterialTheme.typography.bodySmall
                    )

                    if (result.signalRowsByConstellation.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("CONSTELLATIONS", style = MaterialTheme.typography.titleSmall)
                        result.signalRowsByConstellation.entries
                            .sortedBy { it.key.displayName }
                            .forEach { (constellation, signalRows) ->
                                MetricRow(
                                    constellation.displayName,
                                    "$signalRows signal rows / ${result.satellitesByConstellation[constellation] ?: 0} satellites"
                                )
                            }
                    }

                    if (result.issues.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "ROW ISSUES (${result.invalidRows}; up to 20 samples)",
                            style = MaterialTheme.typography.titleSmall
                        )
                        result.issues.forEach { issue ->
                            Text(
                                "Line ${issue.lineNumber}: ${issue.reason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("SCOPE BOUNDARY", style = MaterialTheme.typography.labelLarge)
                Text(
                    "This increment performs import and validation only. It does not calculate pseudorange or PVT, classify NLOS or multipath, run a neural model, train, persist measurements, or write to Fusion.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatCn0(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun formatBytes(value: Long): String = String.format(Locale.ROOT, "%.1f KiB", value / 1024.0)

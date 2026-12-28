package horizon.observatory.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import horizon.observatory.export.NavigationMessageDocument
import horizon.observatory.export.NavigationMessageDocumentActions as DocumentActions
import java.io.IOException

@Composable
internal fun NavigationMessageDocumentActions(document: NavigationMessageDocument) {
    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri == null) {
            status = "Document export canceled."
        } else {
            try {
                DocumentActions.saveTo(context, uri, document)
                status = "Decoder report saved."
            } catch (failure: IOException) {
                status = "Could not save decoder report: ${failure.message ?: "document write failed"}"
            } catch (failure: SecurityException) {
                status = "Could not save decoder report: access to the selected document was denied."
            } catch (failure: IllegalStateException) {
                status = "Could not save decoder report: ${failure.message ?: "document is unavailable"}"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    saveLauncher.launch("horizon_navigation_decoder_${document.generatedAtUtcMs}.md")
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("EXPORT DOCUMENT")
            }
            OutlinedButton(
                onClick = {
                    try {
                        DocumentActions.share(context, document)
                        status = "Choose an app to share the decoder report."
                    } catch (failure: IOException) {
                        status = "Could not prepare decoder report for sharing: ${failure.message ?: "file write failed"}"
                    } catch (failure: SecurityException) {
                        status = "Could not share decoder report: access was denied."
                    } catch (failure: IllegalStateException) {
                        status = "Could not share decoder report: ${failure.message ?: "share file is unavailable"}"
                    } catch (failure: IllegalArgumentException) {
                        status = "Could not share decoder report: the share document is not configured correctly."
                    } catch (failure: ActivityNotFoundException) {
                        status = "No app is available to share the decoder report."
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("SHARE")
            }
        }
        status?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.labelSmall) }
    }
}

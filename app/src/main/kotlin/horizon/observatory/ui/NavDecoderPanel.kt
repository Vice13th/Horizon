package horizon.observatory.ui

import android.location.GnssNavigationMessage
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import horizon.observatory.export.NavigationMessageDocument
import horizon.observatory.export.NavigationMessageDocumentEntry
import horizon.observatory.resilience.ConstellationNavDecoder

@Composable
internal fun NavDecoderPanel() {
    val context = LocalContext.current
    val retained = remember { mutableStateListOf<NavigationMessageDocumentEntry>() }
    var count by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val manager = context.getSystemService(LocationManager::class.java)
        if (manager == null) {
            failed = true
            return@DisposableEffect onDispose { }
        }
        val callback = object : GnssNavigationMessage.Callback() {
            override fun onGnssNavigationMessageReceived(event: GnssNavigationMessage) {
                count++
                retained.add(
                    ConstellationNavDecoder.toDocumentEntry(
                        type = event.type,
                        svid = event.svid,
                        messageId = event.messageId,
                        submessageId = event.submessageId,
                        status = event.status,
                        data = event.data,
                        callbackReceivedAtUtcMs = System.currentTimeMillis()
                    )
                )
                if (retained.size > MAX_RETAINED_MESSAGES) retained.removeAt(0)
            }
        }
        failed = try {
            !manager.registerGnssNavigationMessageCallback(callback, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            true
        }
        onDispose { manager.unregisterGnssNavigationMessageCallback(callback) }
    }

    val document = remember(retained.toList()) {
        ConstellationNavDecoder.reportDocument(retained, System.currentTimeMillis())
    }

    Card3D(colors = CardDefaults.cardColors(containerColor = HorizonColors.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("NAV DECODERS · $count MESSAGES", style = MaterialTheme.typography.titleMedium, color = HorizonColors.observed)
            Text(
                when {
                    failed -> "Unavailable: location permission or phone support is missing."
                    retained.isEmpty() -> "Waiting. Start collection outdoors. Many phones never provide these messages."
                    else -> "Header fields only; no orbit data decoded. Reports include all ${retained.size} retained messages."
                },
                style = MaterialTheme.typography.labelSmall,
                color = HorizonColors.muted
            )
            if (retained.isNotEmpty()) NavigationMessageDocumentActions(document)
            retained.asReversed().forEach { entry ->
                Text(
                    "${entry.messageType.substringBefore(" (Android type=")} · SVID ${entry.svid}: " +
                        "${entry.decodedFields.joinToString(" · ") { (name, value) -> "$name $value" }.ifEmpty { entry.decodeStatus }} · " +
                        "${entry.receiverParityStatus}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private const val MAX_RETAINED_MESSAGES = 500
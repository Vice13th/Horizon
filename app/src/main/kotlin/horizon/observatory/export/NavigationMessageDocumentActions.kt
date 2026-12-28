package horizon.observatory.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object NavigationMessageDocumentActions {
    fun saveTo(context: Context, uri: Uri, document: NavigationMessageDocument) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Unable to open the selected document for writing.")
        output.bufferedWriter(Charsets.UTF_8).use {
            it.write(NavigationMessageDocumentExporter.markdown(document))
        }
    }

    fun share(context: Context, document: NavigationMessageDocument) {
        val sharedDirectory = File(context.cacheDir, "shared").apply {
            if (!exists() && !mkdirs()) throw IllegalStateException("Unable to create the temporary share directory.")
        }
        val file = File(sharedDirectory, "horizon_navigation_decoder_${document.generatedAtUtcMs}.md")
        file.writeText(NavigationMessageDocumentExporter.markdown(document), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, "Horizon GNSS navigation decoder report")
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share navigation decoder report"))
    }
}

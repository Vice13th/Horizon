package horizon.observatory.acquisition.microcontroller

import android.content.Context
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Owns a USB link independently of the screen, for the lifetime of one activity instance. */
class MicrocontrollerSession(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = MicrocontrollerController(
        UsbSerialTransport(appContext),
        scope,
        diagnosticsRecorder = MicrocontrollerDiagnosticsRecorder(
            File(appContext.filesDir, "microcontroller-diagnostics")
        )
    )

    override fun close() {
        controller.close()
        scope.cancel()
    }
}

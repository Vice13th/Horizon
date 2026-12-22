package horizon.observatory.acquisition.microcontroller

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.ui.fusion.trainingSnapshot
import horizon.observatory.ui.fusion.xorSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit opt-in; USB carries test orchestration only. */
class BoardLinkHilTest {
    @Suppress("DEPRECATION")
    private fun exercise(ble: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("boardHil") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            suspend fun read(q: ByteArray): ByteArray {
                if (ble) return boardBleExchange(context, q)
                val cm = context.getSystemService(ConnectivityManager::class.java)!!
                val network = cm.allNetworks.single {
                    cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                        cm.getLinkProperties(it)?.routes?.any { r -> r.gateway?.hostAddress == "192.168.4.1" } == true
                }
                return BoardTcpProbe(network).readBoard(q)
            }
            val status = trainingSnapshot(read("TRN1".encodeToByteArray()))
            check(status.contains("Finished") && status.contains("20 passed")) { status }
            val q = "HNN8".encodeToByteArray() + byteArrayOf(0,127)
            val res = xorSnapshot(q,read(q))
            check(res.contains("Pass") && res.contains("15689")) { res }
        }
    }

    @Test fun wifi() = exercise(false)
    @Test fun bluetooth() = exercise(true)
}

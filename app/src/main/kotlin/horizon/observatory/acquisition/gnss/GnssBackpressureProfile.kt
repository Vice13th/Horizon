package horizon.observatory.acquisition.gnss

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** Experimental aggregate measurements for the isolated handset build. */
internal class GnssBackpressureProfile(val nowNanos: () -> Long) {
    enum class Stage(val key: String) {
        OFFER_TO_RECEIPT("offerToReceiptNs"),
        INGRESS_LOCK_WAIT("ingressLockWaitNs"),
        DURABLE_ENQUEUE("durableEnqueueNs"),
        ROOM_DRAIN("roomDrainNs")
    }

    private val pending = AtomicLong()
    private val highWater = AtomicLong()
    private val measurementBurst = Histogram(longArrayOf(8, 16, 24, 32, 48, 64, 96, 128))
    private val byStage = Stage.entries.associateWith {
        Histogram(longArrayOf(100_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000,
            20_000_000, 50_000_000, 100_000_000, 250_000_000, 500_000_000, 1_000_000_000))
    }

    fun recordMeasurementBurst(rows: Int) = measurementBurst.record(rows.toLong())

    fun offerStarted() {
        highWater.accumulateAndGet(pending.incrementAndGet(), ::maxOf)
    }

    fun offerRejected() {
        pending.decrementAndGet()
    }

    fun recordReceipt(offeredAtNs: Long) {
        pending.decrementAndGet()
        recordElapsed(Stage.OFFER_TO_RECEIPT, offeredAtNs)
    }

    fun recordElapsed(stage: Stage, startedAtNs: Long) {
        byStage.getValue(stage).record((nowNanos() - startedAtNs).coerceAtLeast(0))
    }

    fun snapshot(): JSONObject = JSONObject()
        .put("offersInProgressOrUnreceived", pending.get())
        .put("offersInProgressOrUnreceivedHighWater", highWater.get())
        .put("measurementRowsPerCallback", measurementBurst.snapshot())
        .apply { byStage.forEach { (stage, histogram) -> put(stage.key, histogram.snapshot()) } }

    private class Histogram(private val upperBounds: LongArray) {
        private val buckets = AtomicLongArray(upperBounds.size + 1)
        private val maximum = AtomicLong()
        private val sum = AtomicLong()

        fun record(value: Long) {
            val search = upperBounds.binarySearch(value)
            buckets.incrementAndGet(if (search < 0) -search - 1 else search)
            maximum.accumulateAndGet(value, ::maxOf)
            sum.addAndGet(value)
        }

        fun snapshot(): JSONObject {
            val counts = List(buckets.length(), buckets::get)
            return JSONObject()
                .put("samples", counts.sum())
                .put("sum", sum.get())
                .put("maximum", maximum.get())
                .put("upperBounds", JSONArray(upperBounds.toList()))
                .put("bucketCounts", JSONArray(counts))
        }
    }
}

internal suspend fun <T> GnssBackpressureProfile?.measureGnssStage(
    stage: GnssBackpressureProfile.Stage,
    operation: suspend () -> T
): T {
    if (this == null) return operation()
    val startedAtNs = nowNanos()
    return try {
        operation()
    } finally {
        recordElapsed(stage, startedAtNs)
    }
}

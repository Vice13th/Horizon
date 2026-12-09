package horizon.observatory.storage.queue

import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import horizon.observatory.acquisition.gnss.GNSS_CALLBACK_CAPACITY
import horizon.observatory.acquisition.gnss.collectGnssBatches
import horizon.observatory.domain.model.ObservationType
import horizon.observatory.domain.model.RawObservation
import horizon.observatory.storage.entity.SessionEntity
import horizon.observatory.storage.room.AppDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled synthetic callback workload on real device SQLite; not a HAL or full-service test. */
@RunWith(AndroidJUnit4::class)
class GnssDurableStressInstrumentedTest {
    @Test fun pacedBurstsWithCompetingWriterPreserveEveryAcceptedRow() = runBlocking {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="gnss-stress-${System.nanoTime()}.db"
        val db=Room.databaseBuilder(ctx,AppDatabase::class.java,name).build()
        try {
            withTimeout(120000) {
                val sid="stress"
                db.sessionDao().insertSession(SessionEntity(sessionId=sid,startTimeMs=1L,
                    lifecycleState="RECORDING",deviceManufacturer="TEST",deviceModel="TEST",
                    androidVersion="TEST",sdkVersion=36,applicationVersion="TEST"))
                val queue=RoomObservationPersistenceQueue(db)
                val gate=Mutex()
                val ch=Channel<Int>(GNSS_CALLBACK_CAPACITY)
                var seq=0L
                var accepted=0
                var rejected=0
                val received=mutableListOf<Int>()
                val start=SystemClock.elapsedRealtime()
                suspend fun persist(type:ObservationType, ids:List<Int>)=gate.withLock {
                    for(id in ids) queue.enqueue(sid,RawObservation(type=type,utcTimestampMs=id.toLong(),
                        provider="TEST",payloadJson="{\"id\":$id}",sequenceNumber=++seq,technology="GNSS"))
                    queue.drain(sid)
                }
                val collector=launch(Dispatchers.IO) {
                    ch.receiveAsFlow().collectGnssBatches { ids ->
                        received.addAll(ids)
                        persist(ObservationType.GNSS_RAW_MEASUREMENT,ids)
                    }
                }
                val competing=launch(Dispatchers.IO) {
                    repeat(40) { epoch ->
                        repeat(20) { i -> persist(ObservationType.GNSS_STATUS,listOf(epoch*20+i)) }
                        delay((start+(epoch+1)*500-SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    }
                }
                val producer=launch(Dispatchers.Default) {
                    repeat(40) { epoch ->
                        repeat(40) { i ->
                            if(ch.trySend(epoch*40+i).isSuccess) accepted++ else rejected++
                        }
                        delay((start+(epoch+1)*500-SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    }
                    ch.close()
                }
                producer.join();collector.join();competing.join()
                val rows=db.observationDao().getObservationsSnapshot(sid)
                val elapsed=SystemClock.elapsedRealtime()-start
                val raw=rows.filter{it.type=="GNSS_RAW_MEASUREMENT"}
                Log.i("HorizonStress","attempted=1600 accepted=$accepted rejected=$rejected received=${received.size} persisted=${raw.size} all=${rows.size} pending=${queue.pendingCount(sid)} elapsedMs=$elapsed")
                assertEquals(1600,accepted+rejected)
                assertEquals(0,rejected)
                assertEquals((0 until 1600).toList(),received)
                assertEquals((0 until 1600).map{"{\"id\":$it}"},raw.map{it.rawPayloadJson})
                assertEquals((1L..2400L).toList(),rows.map{it.sequenceNumber})
                assertEquals(0,queue.pendingCount(sid))
            }
        } finally { db.close();ctx.deleteDatabase(name) }
    }
}

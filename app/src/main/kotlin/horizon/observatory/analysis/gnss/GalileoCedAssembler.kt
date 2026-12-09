package horizon.observatory.analysis.gnss

import org.json.JSONObject
import java.util.Base64
import kotlin.math.PI

/** Galileo OS SIS ICD 2.2 tables 42?45, 67, 70. This is diagnostic CED, not authenticated PVT. */
internal sealed interface GalileoCedWord {
    val iod: Int
    data class W1(override val iod: Int, val toeSeconds: Int, val m0Rad: Double,
                  val eccentricity: Double, val sqrtASqrtMeters: Double) : GalileoCedWord
    data class W2(override val iod: Int, val omega0Rad: Double, val i0Rad: Double,
                  val omegaRad: Double, val iDotRadPerSec: Double) : GalileoCedWord
    data class W3(override val iod: Int, val omegaDotRadPerSec: Double, val deltaNRadPerSec: Double,
                  val cucRad: Double, val cusRad: Double, val crcMeters: Double,
                  val crsMeters: Double, val sisaIndex: Int) : GalileoCedWord
    data class W4(override val iod: Int, val svid: Int, val cicRad: Double, val cisRad: Double,
                  val tocSeconds: Int, val af0Seconds: Double, val af1SecPerSec: Double,
                  val af2SecPerSec2: Double) : GalileoCedWord
}

internal enum class GalileoCrc { UNAVAILABLE, MATCH, MISMATCH }
internal data class GalileoCedInspection(val crc: GalileoCrc, val word: GalileoCedWord? = null)

internal object GalileoCedDecoder {
    fun inspect(payload: String): GalileoCedInspection {
        val inspection = GnssNavigationMessageDecoder.inspect(payload)
        val nominal = inspection.word as? NavigationWordResult.GalileoNominalWord
            ?: return GalileoCedInspection(GalileoCrc.UNAVAILABLE)
        val bytes = Base64.getDecoder().decode(JSONObject(payload).getString("dataBase64"))
        if (!crcMatches(bytes)) return GalileoCedInspection(GalileoCrc.MISMATCH)
        val iod = nominal.iodNav ?: return GalileoCedInspection(GalileoCrc.MATCH)
        fun u(o: Int, n: Int): Long {
            var v = 0L
            for (i in o until o+n) v = (v shl 1) or bit(bytes, if (i < 112) i+2 else i+4).toLong()
            return v
        }
        fun s(o: Int, n: Int): Long {
            val v = u(o,n)
            return if ((v and (1L shl (n-1))) != 0L) v-(1L shl n) else v
        }
        fun scale(o: Int, n: Int, exp: Int, signed: Boolean = true): Double =
            Math.scalb((if(signed) s(o,n) else u(o,n)).toDouble(), exp)
        fun angle(o: Int,n: Int,exp: Int) = PI * scale(o,n,exp)
        val word = when(nominal.wordType) {
            1 -> GalileoCedWord.W1(iod, u(16,14).toInt()*60, angle(30,32,-31),
                scale(62,32,-33,false), scale(94,32,-19,false))
            2 -> GalileoCedWord.W2(iod, angle(16,32,-31), angle(48,32,-31),
                angle(80,32,-31), angle(112,14,-43))
            3 -> GalileoCedWord.W3(iod, angle(16,24,-43), angle(40,16,-43),
                scale(56,16,-29), scale(72,16,-29), scale(88,16,-5), scale(104,16,-5), u(120,8).toInt())
            4 -> GalileoCedWord.W4(iod, u(16,6).toInt(), scale(22,16,-29), scale(38,16,-29),
                u(54,14).toInt()*60, scale(68,31,-34), scale(99,21,-46), scale(120,6,-59))
            else -> null
        }
        return GalileoCedInspection(GalileoCrc.MATCH, word)
    }

    /** Nominal page pair: 196 protected bits followed by 24 CRC bits. No padding included. */
    fun crcMatches(bytes: ByteArray): Boolean {
        if (bytes.size != 29) return false
        var remainder = 0
        for (i in 0 until 220) {
            remainder = (remainder shl 1) or bit(bytes,i)
            if ((remainder and 0x1000000) != 0) remainder = remainder xor 0x1864CFB
        }
        return remainder == 0
    }

    private fun bit(bytes: ByteArray, i: Int) = (bytes[i/8].toInt() ushr (7-i%8)) and 1
}

internal data class GalileoCedRecord(val sessionId: String, val monotonicNs: Long?, val payload: String)
internal data class GalileoCedCandidate(val sessionId: String, val svid: Int, val iod: Int,
    val firstNs: Long, val lastNs: Long, val w1: GalileoCedWord.W1, val w2: GalileoCedWord.W2,
    val w3: GalileoCedWord.W3, val w4: GalileoCedWord.W4)
internal data class GalileoCedSummary(val rows: Int, val crcMatches: Int, val crcMismatches: Int,
    val conflicts: Int, val candidates: List<GalileoCedCandidate>)

/** Bounded historical screening. 120 s is a collection policy, not orbit validity.
 * A conflict invalidates the entire bucket; no carry-over between sessions or IODs.
 * No satellite health, absolute GST, authentication or orbit truth is inferred. */
internal object GalileoCedAssembler {
    const val WINDOW_NS = 120_000_000_000L
    const val MAX_ROWS = 4096
    private data class Key(val session: String, val svid: Int, val iod: Int)
    private data class Bucket(val start: Long, var last: Long, val words: MutableMap<Int,GalileoCedWord> = mutableMapOf(),
        var conflict: Boolean = false)
    fun screen(records: List<GalileoCedRecord>): GalileoCedSummary {
        require(records.size <= MAX_ROWS)
        val buckets = mutableMapOf<Key,Bucket>()
        val candidates = mutableListOf<GalileoCedCandidate>()
        var matches = 0; var mismatches = 0; var conflicts = 0
        fun finish(key: Key, b: Bucket) {
            if (b.conflict) { conflicts++; return }
            val w1 = b.words[1] as? GalileoCedWord.W1 ?: return
            val w2 = b.words[2] as? GalileoCedWord.W2 ?: return
            val w3 = b.words[3] as? GalileoCedWord.W3 ?: return
            val w4 = b.words[4] as? GalileoCedWord.W4 ?: return
            if (w1.toeSeconds !in 0 until 604800 || w4.tocSeconds !in 0 until 604800 ||
                w1.sqrtASqrtMeters <= 0.0 || w1.eccentricity !in 0.0..<1.0) return
            candidates.add(GalileoCedCandidate(key.session,key.svid,key.iod,b.start,b.last,w1,w2,w3,w4))
        }
        for (r in records.sortedWith(compareBy<GalileoCedRecord> { it.sessionId }.thenBy { it.monotonicNs })) {
            val decoded = GalileoCedDecoder.inspect(r.payload)
            when(decoded.crc) {
                GalileoCrc.MATCH -> matches++
                GalileoCrc.MISMATCH -> mismatches++
                else -> Unit
            }
            val w = decoded.word ?: continue
            val t = r.monotonicNs?.takeIf { it >= 0 } ?: continue
            val id = GnssNavigationMessageDecoder.inspect(r.payload).svid?.takeIf { it in 1..36 } ?: continue
            if (r.sessionId.isBlank() || (w is GalileoCedWord.W4 && w.svid != id)) continue
            val key = Key(r.sessionId,id,w.iod)
            val previous = buckets[key]
            if (previous != null && t-previous.start > WINDOW_NS) {
                finish(key,previous); buckets.remove(key)
            }
            val b = buckets.getOrPut(key) { Bucket(t,t) }
            val type = when(w) { is GalileoCedWord.W1 -> 1; is GalileoCedWord.W2 -> 2; is GalileoCedWord.W3 -> 3; is GalileoCedWord.W4 -> 4 }
            val old = b.words[type]
            if (old != null && old != w) b.conflict = true
            b.words[type] = w
            b.last = t
        }
        buckets.forEach { (k,b) -> finish(k,b) }
        return GalileoCedSummary(records.size,matches,mismatches,conflicts,candidates)
    }
}

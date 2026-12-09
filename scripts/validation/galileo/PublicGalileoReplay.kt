package horizon.observatory.analysis.gnss
import java.io.File
fun main(args:Array<String>) {
    File(args[1]).bufferedWriter().use { out ->
        File(args[0]).forEachLine { line ->
            val x=line.split(",").map(String::toDouble)
            val id=x[1].toInt(); val iod=x[2].toInt()
            val e=GalileoCedCandidate("public-rinex",id,iod,0,1,
                GalileoCedWord.W1(iod,x[3].toInt(),x[4],x[5],x[6]),
                GalileoCedWord.W2(iod,x[7],x[8],x[9],x[10]),
                GalileoCedWord.W3(iod,x[11],x[12],x[13],x[14],x[15],x[16],0),
                GalileoCedWord.W4(iod,id,x[17],x[18],x[19].toInt(),x[20],x[21],x[22]))
            val s=GalileoSatellitePropagator.propagate(e,x[23])
            if(s!=null) out.appendLine(listOf(x[0].toInt(),s.xMeters,s.yMeters,s.zMeters,s.clockBiasSeconds).joinToString(","))
        }
    }
}

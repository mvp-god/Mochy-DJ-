package com.mochyy.mochymusic.crossmix
import kotlin.math.*
import baseline.StreamingTrackAnalyzer as BaselineAnalyzer
import kotlin.random.Random
fun main() {
    val bpmList = listOf(60,70,75,80,85,90,95,100,105,110,115,120,125,128,130,135,140,145,150,155,160,165,170,175,180,185,190,195,200,120,128,0)
    println("case,reference,old_bpm,old_conf,old_f1,old_phase,old_ms,new_bpm,new_conf,new_f1,new_phase,new_ms")
    for ((index,bpm) in bpmList.withIndex()) {
        val rate=22050; val secs=20; val pcm=FloatArray(rate*secs); val ref=mutableListOf<Long>()
        val random=Random(index+7)
        if (bpm>0) {
            var t=.25+index%3*.07; var beat=0
            while(t<secs-.1) {
                ref.add((t*1000).roundToLong())
                val start=(t*rate).toInt()
                for (i in 0 until min((rate*.10).toInt(),pcm.size-start)) {
                    val env=exp(-i/(rate*.023))
                    val accent=if(beat%4==0) .9 else .65
                    pcm[start+i]+=(accent*env*sin(2*PI*(65+55*exp(-i/(rate*.008)))*i/rate)).toFloat()
                }
                val period=60.0/bpm * (if (index==30 && beat>20) 1.04 else 1.0)
                if (index%3!=0) {
                    val hat=((t+period*(if(index%3==1) .5 else .66))*rate).toInt()
                    for(i in 0 until min((rate*.02).toInt(),pcm.size-hat).coerceAtLeast(0))
                        pcm[hat+i]+=(.06*exp(-i/(rate*.004))*(random.nextFloat()*2-1)).toFloat()
                }
                t+=period; beat++
            }
            if(index%2==0) for(i in pcm.indices) pcm[i]+=(.045*sin(2*PI*220*i/rate)).toFloat()
            if(index==29) for(i in pcm.indices) pcm[i]+=(.06*sin(2*PI*175*i/rate)*sin(2*PI*2.7*i/rate)).toFloat()
        }
        fun run(new:Boolean):String {
            val now=System.nanoTime()
            val bpmResult:Float?
            val confidence:Float
            val beats:LongArray
            if(new) {
                val a=StreamingTrackAnalyzer(true); a.feed(pcm,pcm.size); val out=a.finish(true)!!
                bpmResult=out.bpm; confidence=out.bpmConfidence; beats=if(out.isBeatReliable) out.beatsMs else LongArray(0)
            } else {
                val a=BaselineAnalyzer(); a.feed(pcm,pcm.size); val out=a.finish(true)!!
                bpmResult=out.bpm; confidence=out.bpmConfidence; beats=if(out.isBeatReliable) out.beatsMs else LongArray(0)
            }
            val ms=(System.nanoTime()-now)/1_000_000
            val err=beats.toList().mapNotNull { b->ref.minOfOrNull { abs(b-it) } }.sorted()
            val hit=err.count{it<=70}; val recall=ref.count {r->beats.any{abs(r-it)<=70}}
            val f1=if(beats.isEmpty()||ref.isEmpty()) (if(beats.isEmpty()&&ref.isEmpty()) 1.0 else 0.0) else {val p=hit.toDouble()/beats.size; val r=recall.toDouble()/ref.size;if(p+r==0.0)0.0 else 2*p*r/(p+r)}
            return "${bpmResult ?: 0f},$confidence,${"%.3f".format(java.util.Locale.US,f1)},${err.getOrNull(err.size/2)?:-1},$ms"
        }
        println("$index,$bpm,${run(false)},${run(true)}")
    }
}

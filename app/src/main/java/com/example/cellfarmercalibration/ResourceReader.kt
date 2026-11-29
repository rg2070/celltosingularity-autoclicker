package com.example.cellfarmercalibration
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.math.BigDecimal
import java.math.MathContext

class ResourceReader {
    private val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var busy=false
    private var last=0L
    private val number=Regex("""(?<![\d.])(\d{1,3}(?:[.,]\d{1,5})?)\s*[Ee]\s*([+-]?\d{1,5})(?!\d)""")
    data class Reading(val kind:String,val value:BigDecimal)
    fun scan(frame:Bitmap,overlay:Rect?,callback:(List<Reading>)->Unit) {
        val now=android.os.SystemClock.elapsedRealtime()
        if(busy || now-last<1400L) return
        last=now
        val copy=frame.copy(Bitmap.Config.ARGB_8888,true) ?: return
        busy=true
        if(overlay!=null) android.graphics.Canvas(copy).drawRect(overlay,android.graphics.Paint().apply { color=android.graphics.Color.BLACK })
        try {
            recognizer.process(InputImage.fromBitmap(copy,0))
                .addOnSuccessListener { result ->
                    val readings=mutableListOf<Reading>()
                    for(block in result.textBlocks) for(line in block.lines) {
                        val rect=line.boundingBox ?: continue
                        val y=rect.exactCenterY()/copy.height
                        val x=rect.exactCenterX()/copy.width
                        val raw=line.text
                        val rate=Regex("""/\s*[sS]""").containsMatchIn(raw)
                        val kind=when {
                            y in .095f.. .125f && rate && x in .28f.. .56f -> "E:passive"
                            y in .095f.. .125f && rate && x in .57f.. .85f -> "I:passive"
                            y in .075f.. .098f && !rate && x in .28f.. .56f -> "E:balance"
                            y in .075f.. .098f && !rate && x in .57f.. .85f -> "I:balance"
                            y in .28f.. .72f && x in .20f.. .78f && !rate -> "tap"
                            else -> continue
                        }
                        val matches=number.findAll(raw).toList()
                        if(matches.size!=1) continue
                        val m=matches[0]
                        val exp=m.groupValues[2].toIntOrNull() ?: continue
                        if(exp !in -1000..10000) continue
                        val value=try { BigDecimal(m.groupValues[1].replace(',','.')).scaleByPowerOfTen(exp) } catch(_:Exception) { continue }
                        if(value.signum()>0) readings.add(Reading(kind,value))
                    }
                    callback(readings)
                }
                .addOnFailureListener { callback(emptyList()) }
                .addOnCompleteListener { copy.recycle(); busy=false }
        } catch(_:Exception) { copy.recycle(); busy=false }
    }
    fun close() { recognizer.close() }
}
class ResourceLedger {
    data class Sample(val value:BigDecimal,val at:Long)
    private val samples=mutableMapOf<String,Sample>()
    private val candidates=mutableMapOf<String,Sample>()
    private val totals=mutableMapOf<String,BigDecimal>()
    private val missing=mutableMapOf<String,Long>()
    private val mc=MathContext.DECIMAL128
    fun reset() { samples.clear(); candidates.clear(); totals.clear(); missing.clear() }
    fun invalidate() { samples.clear(); candidates.clear() }
    fun accept(mode:String,readings:List<ResourceReader.Reading>,now:Long):List<String> {
        val accepted=mutableListOf<String>()
        for((kind,group) in readings.groupBy { it.kind }) {
            val values=group.map { it.value }.distinctBy { it.stripTrailingZeros() }
            if(values.size!=1) continue
            val v=values[0]
            val key=if(kind.contains(":")) kind else mode+":"+kind
            val old=candidates[key]
            candidates[key]=Sample(v,now)
            if(old!=null && now-old.at<=6000 && old.value.compareTo(v)==0) {
                samples[key]=Sample(v,now)
                accepted.add(key+"="+v.toEngineeringString())
            }
        }
        return accepted
    }
    fun get(mode:String,kind:String,now:Long):BigDecimal? =
        samples[mode+":"+kind]?.takeIf { now-it.at<=12000 }?.value
    fun taps(mode:String,count:Int,now:Long) {
        val value=get(mode,"tap",now)
        if(value==null) { missing[mode]=(missing[mode]?:0L)+count; return }
        val gain=value.multiply(BigDecimal.valueOf(count.toLong()),mc)
        totals[mode]=(totals[mode]?:BigDecimal.ZERO).add(gain,mc)
    }
    fun summary(mode:String,now:Long):String {
        fun fmt(v:BigDecimal?)=v?.round(MathContext(4))?.toEngineeringString() ?: "?"
        return mode+" tap "+fmt(get(mode,"tap",now))+"\nIdle E "+fmt(get("E","passive",now))+"/s | I "+fmt(get("I","passive",now))+"/s\nEst. extra "+fmt(totals[mode])+" | unpriced "+(missing[mode]?:0L)
    }
}

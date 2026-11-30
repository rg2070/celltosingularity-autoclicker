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
    fun scan(frame:Bitmap,overlay:Rect?,mode:String,callback:(List<Reading>)->Unit) {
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
                            mode=="O" && y in .095f.. .125f && rate && x in .28f.. .60f -> "O:passive"
                            mode=="O" && y in .075f.. .098f && !rate && x in .28f.. .60f -> "O:balance"
                            mode=="O" && y in .28f.. .72f && x in .20f.. .90f && !rate -> "tap"
                            mode=="O" -> continue
                            y in .095f.. .125f && rate && x in .28f.. .56f -> "E:passive"
                            y in .095f.. .125f && rate && x in .57f.. .85f -> "I:passive"
                            y in .075f.. .098f && !rate && x in .28f.. .56f -> "E:balance"
                            y in .075f.. .098f && !rate && x in .57f.. .85f -> "I:balance"
                            y in .28f.. .72f && x in .20f.. .78f && !rate -> "tap"
                            else -> continue
                        }
                        val matches=number.findAll(raw).toList()
                        if(matches.isEmpty() && mode=="O") {
                            val plain=raw.trim().replace(Regex("""/\s*[sS].*$"""),"").trim().replace(Regex("""^[↑+\s]+"""),"")
                            if(!Regex("""(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?""").matches(plain)) continue
                            val value=plain.replace(",","").toBigDecimalOrNull() ?: continue
                            if(value.signum()>0 || kind=="O:passive" || kind=="O:balance") readings.add(Reading(kind,value))
                            continue
                        }
                        if(matches.size!=1) continue
                        val m=matches[0]
                        val mantissa=m.groupValues[1].replace(',','.').toBigDecimalOrNull() ?: continue
                        if(mantissa<BigDecimal.ONE || mantissa>=BigDecimal.TEN) continue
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
    private val doubleChance=mutableMapOf("E" to BigDecimal("0.30"),"I" to BigDecimal("0.30"))
    fun setDoubleChance(mode:String,chance:BigDecimal) { if(chance>=BigDecimal.ZERO && chance<=BigDecimal.ONE) doubleChance[mode]=chance }
    fun reset() { samples.clear(); candidates.clear(); totals.clear(); missing.clear() }
    fun invalidate() { samples.clear(); candidates.clear() }
    fun accept(mode:String,readings:List<ResourceReader.Reading>,now:Long):List<String> {
        val accepted=mutableListOf<String>()
        for((kind,group) in readings.groupBy { it.kind }) {
            val values=group.map { it.value }.distinctBy { it.stripTrailingZeros() }.sorted()
            if(values.isEmpty()) continue
            val v=values[0]
            if(values.size>1 && (kind!="tap" || values.any { it.subtract(v.multiply(BigDecimal("2"))).abs()>v.multiply(BigDecimal("0.04")) && it.compareTo(v)!=0 })) continue
            // A single doubled notification is ambiguous; retain a recently confirmed base.
            if(kind=="tap") {
                val base=get(mode,"tap",now)
                if(base!=null && v.subtract(base.multiply(BigDecimal("2"))).abs()<=base.multiply(BigDecimal("0.04"))) continue
            }
            val key=if(kind.contains(":")) kind else mode+":"+kind
            val previous=samples[key]
            if(previous!=null && previous.value.signum()>0 && kind.endsWith(":balance") && mode!="O") {
                val ratio=v.divide(previous.value,mc)
                if(ratio<BigDecimal("0.95") || ratio>BigDecimal("2")) continue
            }
            val old=candidates[key]
            candidates[key]=Sample(v,now)
            if((mode=="O" && kind=="O:balance") || (old!=null && now-old.at<=6000 && old.value.compareTo(v)==0)) {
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
        val gain=value.multiply(BigDecimal.ONE.add(doubleChance[mode]?:BigDecimal.ZERO),mc).multiply(BigDecimal.valueOf(count.toLong()),mc)
        totals[mode]=(totals[mode]?:BigDecimal.ZERO).add(gain,mc)
    }
    fun summary(mode:String,now:Long):String {
        fun fmt(v:BigDecimal?)=v?.round(MathContext(4))?.toEngineeringString() ?: "?"
        if(mode=="O") return "Other tap "+fmt(get(mode,"tap",now))+"\nProduction "+fmt(get(mode,"passive",now))+"/s\nBalance "+fmt(get(mode,"balance",now))
        return mode+" tap "+fmt(get(mode,"tap",now))+"\nIdle E "+fmt(get("E","passive",now))+"/s | I "+fmt(get("I","passive",now))+"/s\nExpected extra (touch-based) "+fmt(totals[mode])+" | unpriced "+(missing[mode]?:0L)
    }
}

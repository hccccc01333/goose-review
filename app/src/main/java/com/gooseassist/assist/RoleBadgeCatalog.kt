package com.gooseassist.assist

import kotlin.math.sqrt

/** Scores the artwork and the complete printed label independently. The six
 * shared icons identify a family, never whether its member is awakened. */
internal class RoleBadgeCatalog(
    val names:Map<String,String>, icons:Map<String,IntArray>, words:Map<String,IntArray>
) {
    companion object {
        // These assets are portraits, not verified in-game skill icons.
        val portraits=setOf("jinji","grandpa","lover","cupid")
        private val aliases=mapOf("肉汁鹅" to "gravy","爆炸王" to "bomber","觉醒爆炸王" to "awaken_bomber","鸭" to "duck")
        private val trim=Regex("""[\s　·•,，。.:：;；!！?？|/\\()（）\[\]【】<>《》"'“”‘’_—-]+""")
        private fun family(id:String)=id.removePrefix("awaken_")
        private fun vector(image:IntArray,stride:Int,x:Int,y:Int,width:Int,height:Int,cols:Int,rows:Int):FloatArray? {
            if(x<0 || x+width>stride || y<0 || (y+height)*stride>image.size)return null
            val out=FloatArray(cols*rows)
            var sum=0f
            for(r in 0 until rows)for(c in 0 until cols) {
                val px=x+(2*c+1)*width/(2*cols)
                val py=y+(2*r+1)*height/(2*rows)
                val i=py*stride+px
                val value=(image[i]+image[i-1]+image[i-stride]+image[i-stride-1])*.25f
                out[r*cols+c]=value
                sum+=value
            }
            val mean=sum/out.size
            var energy=0f
            for(i in out.indices){out[i]-=mean;energy+=out[i]*out[i]}
            if(energy<out.size*16f)return null
            val length=sqrt(energy)
            for(i in out.indices)out[i]/=length
            return out
        }
    }
    private val byName=names.entries.associate {it.value to it.key}
    private val shared=names.keys.groupBy {family(it)}.filterValues {it.size>1}.keys
    private val art=icons.mapValues {checkNotNull(vector(it.value,46,2,2,42,42,14,14))}
    private val text=words.mapValues {checkNotNull(vector(it.value,120,0,0,120,32,48,14))}
    init {require(names.keys.containsAll(art.keys) && names.keys==text.keys && byName.size==names.size)}

    data class Match(val id:String,val score:Float,val margin:Float)
    private fun best(samples:List<FloatArray>,models:Map<String,FloatArray>,group:Boolean):Match? {
        if(samples.isEmpty())return null
        val ranks=mutableMapOf<String,Float>()
        for((id,ref) in models) {
            val key=if(group)family(id) else id
            var high=ranks[key] ?: -1f
            for(row in samples) {
                var dot=0f
                for(i in ref.indices)dot+=row[i]*ref[i]
                if(dot>high)high=dot
            }
            ranks[key]=high
        }
        val top=ranks.maxBy {it.value}
        return Match(top.key,top.value,top.value-(ranks.filterKeys {it!=top.key}.values.maxOrNull() ?: 0f))
    }
    data class Reading(val icon:Match?,val word:Match?)
    fun inspect(gray:IntArray,x:Int,y:Int):Reading {
        val icons=buildList {
            for(size in 38..50 step 2)for(dx in -2..2 step 2)for(dy in -2..2 step 2)
                vector(gray,2560,x+26-size/2+dx,y+22-size/2+dy,size,size,14,14)?.let {add(it)}
        }
        val words=buildList {
            for(dx in -4..4 step 2)for(dy in intArrayOf(-3,-1,0,1,3))
                vector(gray,2560,x+44+dx,y+5+dy,120,32,48,14)?.let {add(it)}
        }
        return Reading(if(art.size==names.size) best(icons,art,true) else null,best(words,text,false))
    }

    fun decide(reading:Reading,labels:List<String>):String? {
        val word=reading.word ?: return null
        val clearWord=word.score>=.68f && word.margin>=.075f
        val votes=labels.mapNotNull {label->
            val clean=label.replace(trim,"")
            byName[clean] ?: aliases[clean]?.takeIf {it in names}
        }
        if(votes.distinct().size>1)return null
        val id=votes.firstOrNull() ?: word.id.takeIf {clearWord} ?: return null
        if(clearWord && word.id!=id)return null
        // A partial catalog cannot be used as an exhaustive ranking. Require independent text agreement.
        val icon=reading.icon ?: return id.takeIf { clearWord && word.id==id && votes.isNotEmpty() }
        val clearIcon=icon.score>=.57f && icon.margin>=.065f
        if(clearIcon && icon.id!=family(id))return null
        val printed=clearWord && word.id==id
        // Faded art may lose contrast. Only accept a weaker icon when the full
        // name independently wins by a wide margin and both pick the same family.
        val faded=printed && word.score>=.82f && word.margin>=.11f &&
            icon.score>=.50f && icon.margin>=.10f
        val paired=(clearIcon || faded) && icon.id==family(id)
        if(family(id) in shared && !printed && votes.size<2)return null
        if(paired && (printed || votes.isNotEmpty()))return id
        // A portrait can differ from the small icon. Two independent crops
        // must agree, or one exact OCR line and the printed glyphs must agree.
        if(votes.isNotEmpty() && printed || votes.size>=2 && (id in portraits || icon.id==family(id) && icon.score>=.38f))return id
        return null
    }
}

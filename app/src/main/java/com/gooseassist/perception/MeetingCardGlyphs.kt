package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import org.json.JSONObject
import kotlin.math.roundToInt

/** Actual meeting-font shapes; no card-grid index or colour-to-number inference. */
class MeetingCardGlyphs(context: Context) {
    private val data = context.assets.open("vision/meeting_marks.json").bufferedReader().use { JSONObject(it.readText()) }
    private fun array(j: org.json.JSONArray) = FloatArray(j.length()) { j.getDouble(it).toFloat() }
    private data class Glyph(val digit: Int,val values: FloatArray,val holes: Int)
    private val templates = data.getJSONObject("glyphs").let { j -> j.keys().asSequence().flatMap { key ->
        val variants=j.getJSONArray(key)
        (0 until variants.length()).map { array(variants.getJSONArray(it)).let { pixels -> Glyph(key.toInt(),pixels,holes(pixels)) } }
    }.toList() }
    private val labels = data.getJSONObject("labels").let { j -> j.keys().asSequence().associateWith { k ->
        j.getJSONObject(k).let { it.getDouble("aspect") to array(it.getJSONArray("pixels")) } } }

    fun number(b: Bitmap, r: Rect): Int? {
        val w = r.width(); val h = r.height()
        val light = IntArray(w*h) { i -> val c=b.getPixel(r.left+i%w,r.top+i/w); minOf(Color.red(c),Color.green(c),Color.blue(c)) }
        val threshold = (light.maxOrNull() ?: 0) * .75f
        if (threshold < 55) return null
        val mask = BooleanArray(w*h) { light[it] > threshold }; val seen=BooleanArray(w*h)
        val boxes=mutableListOf<Rect>()
        for (i in mask.indices) if(mask[i] && !seen[i]) {
            val queue=java.util.ArrayDeque<Int>();queue.add(i);seen[i]=true
            var x0=w;var y0=h;var x1=0;var y1=0;var count=0
            while(queue.isNotEmpty()) {
                val p=queue.removeFirst();val x=p%w;val y=p/w;count++
                x0=minOf(x0,x);y0=minOf(y0,y);x1=maxOf(x1,x);y1=maxOf(y1,y)
                for(dy in -1..1)for(dx in -1..1)if(x+dx in 0 until w && y+dy in 0 until h) {
                    val n=(y+dy)*w+x+dx
                    if(mask[n] && !seen[n]) {seen[n]=true;queue.add(n)}
                }
            }
            if(x0>0 && y0>0 && x1<w-1 && y1<h-1 && y1-y0+1>h*.40 && count>8) boxes+=Rect(x0,y0,x1+1,y1+1)
        }
        if(boxes.size!=2)return null
        val digits=boxes.sortedBy { it.left }.map { box ->
            val rw=(box.width().toFloat()/box.height()*28).roundToInt().coerceIn(1,20)
            val values=FloatArray(768)
            for(y in 0 until 28)for(x in 0 until rw) if(mask[(box.top+y*box.height()/28)*w+box.left+x*box.width()/rw])
                values[(y+2)*24+(24-rw)/2+x]=1f
            val count=holes(values)
            val scores=templates.groupBy { it.digit }.map { (digit,refs)->digit to (refs.filter { it.holes==count }
                .maxOfOrNull { dice(values,it.values) } ?: 0.0) }.sortedByDescending { it.second }
            if(scores[0].second < .78 || scores[0].second-scores[1].second < .09)return null
            scores[0].first
        }
        return (digits[0]*10+digits[1]).takeIf { it in 1..15 }
    }

    fun label(b: Bitmap,r: Rect): String? {
        val w=r.width();val h=r.height();val mask=BooleanArray(w*h) { i ->
            val c=b.getPixel(r.left+i%w,r.top+i/w);minOf(Color.red(c),Color.green(c),Color.blue(c))>190 }
        val used=mask.indices.filter { mask[it] };if(used.isEmpty())return null
        val x0=used.minOf { it%w };val x1=used.maxOf { it%w };val y0=used.minOf { it/w };val y1=used.maxOf { it/w }
        val width=x1-x0+1;val height=y1-y0+1;val aspect=width.toDouble()/height
        val values=FloatArray(2048) { i -> if(mask[(y0+i/64*height/32)*w+x0+i%64*width/64])1f else 0f }
        return labels.map { (name,ref)-> name to if(kotlin.math.abs(aspect/ref.first-1)<.16) dice(values,ref.second) else 0.0 }
            .sortedByDescending { it.second }.let { scores -> scores.firstOrNull()?.takeIf { it.second>.90 && it.second-(scores.getOrNull(1)?.second ?: 0.0)>.08 }?.first }
    }
    private fun dice(a: FloatArray,b: FloatArray): Double {
        var dot=0.0;var sum=0.0
        a.indices.forEach { dot+=a[it]*b[it];sum+=a[it]+b[it] }
        return if(sum>0)2*dot/sum else 0.0
    }
    private fun holes(values: FloatArray): Int {
        val seen=BooleanArray(values.size);var holes=0
        for(i in values.indices)if(values[i]==0f && !seen[i]) {
            val queue=java.util.ArrayDeque<Int>();queue.add(i);seen[i]=true;var border=false;var size=0
            while(queue.isNotEmpty()) {
                val p=queue.removeFirst();val x=p%24;val y=p/24;size++
                if(x==0 || x==23 || y==0 || y==31)border=true
                for(n in intArrayOf(if(x>0)p-1 else -1,if(x<23)p+1 else -1,if(y>0)p-24 else -1,if(y<31)p+24 else -1))
                    if(n>=0 && values[n]==0f && !seen[n]){seen[n]=true;queue.add(n)}
            }
            if(!border && size>=3)holes++
        }
        return holes
    }
}

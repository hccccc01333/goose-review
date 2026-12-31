package com.gooseassist.perception

/** Text ink is separate from badge/skin color. Dark background and black outlines do not count as ink. */
object NameInk {
    fun isRed(pixels: IntArray): Boolean {
        var red=0;var bright=0
        for(pixel in pixels) {
            val r=pixel shr 16 and 255;val g=pixel shr 8 and 255;val b=pixel and 255
            if(maxOf(r,g,b)<150)continue
            bright++
            if(r>170 && r>g*1.8 && r>b*1.8)red++
        }
        return red>=5 && bright>0 && red.toDouble()/bright>=.55
    }
    fun sameName(a: String,b: String): Boolean {
        fun normalize(s: String)=s.filter { it.isLetterOrDigit() }.lowercase()
        val x=normalize(a);val y=normalize(b)
        if(x==y)return x.length>=2
        if(x.length<5 || y.length<5 || kotlin.math.abs(x.length-y.length)>1)return false
        var prev=IntArray(y.length+1) { it }
        for(i in x.indices) {
            val row=IntArray(y.length+1);row[0]=i+1
            for(j in y.indices)row[j+1]=minOf(row[j]+1,prev[j+1]+1,prev[j]+if(x[i]==y[j])0 else 1)
            prev=row
        }
        return prev.last()<=1
    }
}

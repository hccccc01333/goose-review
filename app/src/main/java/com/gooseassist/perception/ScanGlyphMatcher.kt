package com.gooseassist.perception

import org.opencv.core.*
import kotlin.math.*

internal data class ScanGlyphTemplate(val number: Int,val face: FloatArray,val alpha: FloatArray,
    val ff: Double,val fa: Double,val aa: Double,val rightFf: Double,val rightFa: Double,val rightAa: Double)

/** The same double-precision correlations as the scalar reference, evaluated in native batches.
 * No class, template, threshold, position or color policy changes with the execution engine. */
internal class ScanGlyphMatcher(templates: List<ScanGlyphTemplate>,private val rightIndices: List<Int>,
    private val native: Boolean): AutoCloseable {
    private data class Norm(val number: Int,val ff: Double,val fa: Double,val aa: Double,
        val rightFf: Double,val rightFa: Double,val rightAa: Double)
    private val norms=templates.map {Norm(it.number,it.ff,it.fa,it.aa,it.rightFf,it.rightFa,it.rightAa)}
    private val scalar=if(native)emptyList() else templates
    private val count=templates.size
    private val size=templates.first().face.size
    private val right=BooleanArray(size).also {flags->rightIndices.forEach {flags[it]=true}}
    private val basis=Mat();private val input=Mat();private val output=Mat();private val empty=Mat()
    private val values=DoubleArray(size)
    private val products=DoubleArray(count*2)
    init {
        require(templates.isNotEmpty() && templates.all {it.face.size==size && it.alpha.size==size && it.number in 0..19})
        if(native) {
            basis.create(count*2,size,CvType.CV_64FC1);input.create(size,1,CvType.CV_64FC1)
            val row=DoubleArray(size)
            templates.forEachIndexed {index,glyph->
                for(i in row.indices)row[i]=glyph.face[i].toDouble()
                basis.put(index,0,*row)
                for(i in row.indices)row[i]=glyph.alpha[i].toDouble()
                basis.put(index+count,0,*row)
            }
        }
    }
    fun scores(observed: DoubleArray,background: Double,rightOnly: Boolean=false): DoubleArray {
        require(observed.size==size)
        val normObserved=if(rightOnly)rightIndices.sumOf {observed[it]*observed[it]} else observed.sumOf {it*it}
        val scores=DoubleArray(20) {-1.0}
        if(normObserved<=0)return scores
        if(native) {
            for(i in values.indices)values[i]=if(!rightOnly || right[i])observed[i] else 0.0
            input.put(0,0,*values)
            Core.gemm(basis,input,1.0,empty,0.0,output)
            output.get(0,0,products)
            norms.forEachIndexed {index,glyph->
                if(!rightOnly || glyph.number>=10) {
                    val ff=if(rightOnly)glyph.rightFf else glyph.ff
                    val fa=if(rightOnly)glyph.rightFa else glyph.fa
                    val aa=if(rightOnly)glyph.rightAa else glyph.aa
                    val norm=ff-2*background*fa+background*background*aa
                    if(norm>0)scores[glyph.number]=max(scores[glyph.number],
                        (products[index]-background*products[index+count])/sqrt(norm*normObserved))
                }
            }
        } else {
            // Retained for paired device verification, not selected by the live pipeline.
            for(glyph in scalar)if(!rightOnly || glyph.number>=10) {
                var face=0.0;var alpha=0.0
                if(rightOnly)for(i in rightIndices) {face+=observed[i]*glyph.face[i];alpha+=observed[i]*glyph.alpha[i]}
                else for(i in observed.indices) {face+=observed[i]*glyph.face[i];alpha+=observed[i]*glyph.alpha[i]}
                val ff=if(rightOnly)glyph.rightFf else glyph.ff
                val fa=if(rightOnly)glyph.rightFa else glyph.fa
                val aa=if(rightOnly)glyph.rightAa else glyph.aa
                val norm=ff-2*background*fa+background*background*aa
                if(norm>0)scores[glyph.number]=max(scores[glyph.number],(face-background*alpha)/sqrt(norm*normObserved))
            }
        }
        return scores
    }
    override fun close() {listOf(basis,input,output,empty).forEach {it.release()}}
}

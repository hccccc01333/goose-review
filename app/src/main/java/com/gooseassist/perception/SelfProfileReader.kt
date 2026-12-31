package com.gooseassist.perception

import com.gooseassist.capture.OcrLine
import com.gooseassist.assist.EncounterVision

/** Two separate profile-name frames plus a fresh verified lobby chrome anchor. Never uses player colour. */
class SelfProfileReader {
    /** The scene classifier can call the actual lobby LOADING. Independent, spatial UI anchors
     * allow the own profile to be read without treating every idle/menu title as a nickname. */
    fun hasProfileChrome(lines: List<OcrLine>, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        fun inSlot(line: OcrLine, from: Float, to: Float): Boolean {
            val x = (line.left + line.right) / 2f / width
            val y = (line.top + line.bottom) / 2f / height
            return x in from..to && y in .02f.. .12f
        }
        val bag = lines.any { it.text.trim() == "背包" && inSlot(it, .58f, .70f) }
        val pass = lines.any {
            val x = (it.left + it.right) / 2f / width; val y = (it.top + it.bottom) / 2f / height
            it.text.trim() in setOf("通行证", "通行征", "通征", "通征证") && x in .50f.. .62f && y in .10f.. .20f
        }
        val shopProfile = (bag || pass) && lines.any { it.text.trim() in setOf("商坊", "商坂", "商城", "商店") && inSlot(it, .50f, .62f) }
        // The live social lobby covers the shop tabs. Its own left navigation and right matchmaking
        // control independently anchor the same top-left profile slot (recorded in game 200).
        val socialNavigation = lines.any {
            val x = (it.left + it.right) / 2f / width
            x in .04f.. .105f && it.bottom - it.top > height * .12f &&
                listOf("圈子", "小队", "乐园").count { word -> word in it.text } >= 2
        }
        val matchText = lines.filter {
            val x = (it.left + it.right) / 2f / width; val y = (it.top + it.bottom) / 2f / height
            x in .82f.. .94f && y in .015f.. .16f
        }.joinToString("") { it.text }
        return shopProfile || socialNavigation && "快速" in matchText && "匹配" in matchText
    }
    private var candidate: String?=null
    private var lastAt=Long.MIN_VALUE
    private var count=0
    private var anchoredName: String?=null
    private var anchoredAt=Long.MIN_VALUE
    fun update(lines: List<OcrLine>,width: Int,height: Int,at: Long): String? {
        if(width<=0 || height<=0 || at<=lastAt)return null
        val previousAt=lastAt
        lastAt=at
        val names=lines.filter {
            val x=(it.left+it.right)/2f/width;val y=(it.top+it.bottom)/2f/height
            x in 0.12f..0.24f && y in 0.015f..0.065f && EncounterVision.isLikelyNameText(it.text)
        }.map {it.text.trim()}.distinct()
        if(names.size!=1) {candidate=null;count=0;return null}
        val name=names.single()
        if(candidate!=null && NameInk.sameName(candidate!!,name) && previousAt!=Long.MIN_VALUE && at-previousAt<10000)count=(count+1).coerceAtMost(2)
        else {candidate=name;count=1}
        if(hasProfileChrome(lines,width,height)) {anchoredName=name;anchoredAt=at}
        // Chrome can be missed by OCR on one frame. Name evidence and chrome evidence
        // remain separate, but a nickname never becomes trusted without both.
        return candidate?.takeIf {count>=2 && anchoredName?.let {anchor->NameInk.sameName(anchor,it)}==true &&
            anchoredAt!=Long.MIN_VALUE && at-anchoredAt in 0 until 10000}
    }
}

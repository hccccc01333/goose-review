package com.gooseassist.assist

/**
 * 旧局没有实战比例尺时的近似兜底：按同镜头“世界单位/屏幕像素”从飞船已校准比例推算，
 * 再按各图世界尺寸换算成该图的地图比例。所有点必须显示 ≈，并且需要同地图实战校准替换。
 */
object MapProjectionDefaults {
    fun get(mapId: String): ProjectionScale? = when(mapId) {
        "basement_v1" -> scale(mapId,.324f)
        "goosechapel_v1" -> scale(mapId,.304f)
        "jungle_v1" -> scale(mapId,.290f)
        else -> null
    }
    private fun scale(mapId: String,x: Float)=ProjectionScale(x,.256f,3,3,.24f,mapId,estimated=true)
}

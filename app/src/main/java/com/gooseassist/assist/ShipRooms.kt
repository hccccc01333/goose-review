package com.gooseassist.assist

/** Rooms in the same real-map pixel coordinates as the tracker, never nickname OCR. */
object ShipRooms {
    private val rooms=listOf(
        "发动机" to intArrayOf(55,695,80,648,150,648,184,588,279,588,279,631,246,675,279,723,279,813,181,813,151,755,80,755),
        "反应器" to intArrayOf(347,533,451,533,451,814,349,814,349,764,279,764,279,723,246,675,279,631,347,631),
        "保安室" to intArrayOf(451,533,560,533,560,679,451,679),
        "监狱" to intArrayOf(451,679,560,679,560,760,534,785,451,785),
        "孵化室" to intArrayOf(349,814,451,814,482,855,550,885,575,923,575,983,470,983,470,1038,350,1038,350,882,282,882,282,813,349,813),
        "食堂" to intArrayOf(560,710,752,710,752,758,810,783,764,857,788,923,575,923,550,885,482,855,508,805,534,785,560,760),
        "电机室" to intArrayOf(488,305,578,305,578,253,654,253,693,300,693,398,560,398,560,533,451,533,451,473,488,402),
        "船员宿舍" to intArrayOf(693,300,668,254,668,220,701,195,760,184,764,136,882,136,885,399,835,399,835,305,693,305),
        "池塘淋浴间" to intArrayOf(764,136,761,92,774,50,802,25,835,18,871,28,885,60,882,133,882,160,764,160),
        "医疗室" to intArrayOf(640,470,835,470,835,587,752,587,752,710,693,710,693,587,640,587),
        "娱乐室" to intArrayOf(752,587,835,587,835,639,875,639,875,710,978,710,978,760,930,785,875,758,810,783,752,758),
        "武器房" to intArrayOf(885,399,928,400,964,418,980,448,980,639,835,639,835,587,885,587),
        "储物间" to intArrayOf(875,758,930,785,978,760,1030,760,1030,814,1000,814,980,845,980,900,860,900,860,923,788,923,764,857,810,783),
        "货舱" to intArrayOf(860,900,980,900,980,997,860,997),
        "通讯间" to intArrayOf(1155,587,1265,587,1265,630,1302,660,1260,758,1247,814,1155,814),
        "舰桥" to intArrayOf(1265,587,1275,555,1303,529,1337,525,1370,536,1389,562,1393,591,1439,602,1468,626,1488,660,1490,768,1484,798,1464,825,1434,840,1401,844,1385,870,1357,885,1311,884,1273,867,1255,830,1247,814,1260,758,1302,660,1265,630)
    )
    val names: List<String> get()=rooms.map {it.first}
    fun area(x: Float,y: Float): String? {
        if(x !in 0f..1f || y !in 0f..1f)return null
        val px=x*1540;val py=y*1090
        return rooms.firstOrNull {inside(px,py,it.second)}?.first ?: "走廊"
    }
    /**
     * A named room polygon only. The corridor fallback above is a display label, not evidence
     * that a pose is somewhere meaningful: `area` is never null inside the reference image, so
     * "some area" must not be used to accept a weak pose.
     */
    fun namedArea(x: Float,y: Float): String? {
        if(x !in 0f..1f || y !in 0f..1f)return null
        val px=x*1540;val py=y*1090
        return rooms.firstOrNull {inside(px,py,it.second)}?.first
    }
    private fun inside(x: Float,y: Float,p: IntArray): Boolean {
        var result=false;var j=p.size-2
        for(i in p.indices step 2) {
            val xi=p[i];val yi=p[i+1];val xj=p[j];val yj=p[j+1]
            if((yi>y)!=(yj>y) && x<(xj-xi)*(y-yi)/(yj-yi)+xi)result=!result
            j=i
        }
        return result
    }
}

/** A small source-time join: a delayed OCR room must not label a newer encounter. */
class RouteLocationTimeline {
    private val points=ArrayDeque<RoutePoint>()
    fun add(point: RoutePoint) {points.addLast(point);while(points.size>128)points.removeFirst()}
    fun near(atMs: Long,round: Int,maxAgeMs: Long=350): RoutePoint?=points.filter {it.round==round && kotlin.math.abs(it.capturedAt-atMs)<=maxAgeMs && it.confidence>=.65f}
        .minByOrNull {kotlin.math.abs(it.capturedAt-atMs)}
    fun clear()=points.clear()
}

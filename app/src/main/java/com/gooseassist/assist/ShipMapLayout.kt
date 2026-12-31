package com.gooseassist.assist

import android.graphics.*

/**
 * Review map traced from the full Mother Goose ship map in recorded frame 400.
 * Source screen coordinates are retained, offset by (500,250), exactly matching
 * the tracker's 1540 x 1090 reference. This is display geometry only: no captured
 * self marker, task icon, alarm, camera, or voting UI is drawn as map furniture.
 * Keep the recognition reference independent of this display drawing.
 */
object ShipMapLayout {
    const val WIDTH=1540
    const val HEIGHT=1090
    private fun path(vararg xy: Int): Path=Path().apply {
        moveTo(xy[0]-500f,xy[1]-250f)
        for(i in 2 until xy.size step 2)lineTo(xy[i]-500f,xy[i+1]-250f)
        close()
    }
    private val outline=path(555,945,580,898,650,898,684,838,779,838,779,723,952,723,988,652,
        988,555,1078,555,1078,503,1154,503,1168,470,1201,445,1260,434,1264,386,
        1261,342,1274,300,1302,275,1335,268,1371,278,1385,310,1382,383,1385,649,
        1428,650,1464,668,1480,698,1480,837,1765,837,1775,805,1803,779,1837,775,
        1870,786,1889,812,1893,841,1939,852,1968,876,1988,910,1990,1018,1984,1048,
        1964,1075,1934,1090,1901,1094,1885,1120,1857,1135,1811,1134,1773,1117,
        1755,1080,1747,1064,1500,1064,1480,1095,1480,1247,1360,1247,1360,1173,
        1075,1173,1075,1233,970,1233,970,1288,850,1288,850,1132,782,1132,782,1063,
        681,1063,651,1005,580,1005)
    private data class Room(val label: String,val x: Float,val y: Float,val color: Int,val floor: Path)
    private fun room(label: String,x: Int,y: Int,color: Long,vararg xy: Int)=
        Room(label,x-500f,y-250f,color.toInt(),path(*xy))
    private val rooms=listOf(
        room("发动机",680,954,0xFF358B98,555,945,580,898,650,898,684,838,779,838,779,881,
            746,925,779,973,779,1063,681,1063,651,1005,580,1005),
        room("反应器",873,954,0xFF7B4552,847,783,951,783,951,1064,849,1064,849,1014,
            779,1014,779,973,746,925,779,881,847,881),
        room("保安室",1010,870,0xFF893783,951,783,1060,783,1060,929,951,929),
        room("监狱",1007,978,0xFF874895,951,929,1060,929,1060,1010,1034,1035,951,1035),
        room("孵化室",949,1190,0xFF60458A,849,1064,951,1064,982,1105,1050,1135,1075,1173,
            1075,1233,970,1233,970,1288,850,1288,850,1132,782,1132,782,1063,849,1063),
        room("食堂",1142,1078,0xFF498784,1060,960,1252,960,1252,1008,1310,1033,
            1264,1107,1288,1173,1075,1173,1050,1135,982,1105,1008,1055,1034,1035,1060,1010),
        room("电机室",1086,602,0xFF9D8C41,988,555,1078,555,1078,503,1154,503,1193,550,
            1193,648,1060,648,1060,783,951,783,951,723,988,652),
        room("船员宿舍",1285,508,0xFF8C6769,1193,550,1168,504,1168,470,1201,445,
            1260,434,1264,386,1382,386,1385,649,1335,649,1335,555,1193,555),
        room("池塘\n淋浴间",1322,326,0xFF5C906E,1264,386,1261,342,1274,300,1302,275,
            1335,268,1371,278,1385,310,1382,383,1382,410,1264,410),
        room("医疗室",1217,785,0xFF79589B,1140,720,1335,720,1335,837,1252,837,
            1252,960,1193,960,1193,837,1140,837),
        room("娱乐室",1320,887,0xFF96783F,1252,837,1335,837,1335,889,1375,889,
            1375,960,1478,960,1478,1010,1430,1035,1375,1008,1310,1033,1252,1008),
        room("武器房",1417,776,0xFFA36560,1385,649,1428,650,1464,668,1480,698,
            1480,889,1335,889,1335,837,1385,837),
        room("储物间",1416,1076,0xFF8E4966,1375,1008,1430,1035,1478,1010,1530,1010,
            1530,1064,1500,1064,1480,1095,1480,1150,1360,1150,1360,1173,1288,1173,1264,1107,1310,1033),
        room("货舱",1424,1201,0xFF48759B,1360,1150,1480,1150,1480,1247,1360,1247),
        room("通讯间",1703,963,0xFF5D826E,1655,837,1765,837,1765,880,1802,910,
            1760,1008,1747,1064,1655,1064),
        room("舰桥",1874,951,0xFF496B9C,1765,837,1775,805,1803,779,1837,775,
            1870,786,1889,812,1893,841,1939,852,1968,876,1988,910,1990,1018,
            1984,1048,1964,1075,1934,1090,1901,1094,1885,1120,1857,1135,
            1811,1134,1773,1117,1755,1080,1747,1064,1760,1008,1802,910,1765,880)
    )
    fun draw(canvas: Canvas,paint: Paint) {
        paint.style=Paint.Style.FILL;paint.color=0xFF465063.toInt();canvas.drawPath(outline,paint)
        for(room in rooms) {
            paint.style=Paint.Style.FILL;paint.color=room.color;canvas.drawPath(room.floor,paint)
            paint.style=Paint.Style.STROKE;paint.color=0xFFE6ECE8.toInt();paint.strokeWidth=3f
            paint.strokeJoin=Paint.Join.ROUND;canvas.drawPath(room.floor,paint)
        }
        paint.color=0xFFF3F6F4.toInt();paint.style=Paint.Style.STROKE;paint.strokeWidth=5f;canvas.drawPath(outline,paint)
        paint.textAlign=Paint.Align.CENTER;paint.typeface=Typeface.DEFAULT;paint.textSize=24f
        for(room in rooms) {
            val lines=room.label.split('\n')
            for((i,line) in lines.withIndex()) {
                val y=room.y+(i-(lines.size-1)/2f)*27f+8f
                paint.style=Paint.Style.STROKE;paint.strokeWidth=4f;paint.color=0xCC18231E.toInt()
                canvas.drawText(line,room.x,y,paint)
                paint.style=Paint.Style.FILL;paint.color=Color.WHITE;canvas.drawText(line,room.x,y,paint)
            }
        }
        paint.textAlign=Paint.Align.LEFT;paint.style=Paint.Style.FILL
    }
}

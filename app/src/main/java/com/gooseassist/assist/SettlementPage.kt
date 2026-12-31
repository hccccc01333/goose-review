package com.gooseassist.assist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File

internal object SettlementPage {
    // During the slide-in the third column is clipped; do not save that frame
    // or apply fixed column crops until the mode caption reaches the left grid edge.
    fun aligned(boxes:List<com.gooseassist.capture.OcrLine>,width:Int):Boolean {
        if(width<=0)return false
        val caption=boxes.firstOrNull {it.text.contains("经典") && it.text.contains("人")} ?: return true
        // Older archives may carry title text with no position at all.
        if(caption.left==0 && caption.top==0)return true
        return caption.left*1280f/width in 425f..490f
    }

    fun matches(lines:List<String>):Boolean {
        if(!SettlementWinner.confirmedPage(lines))return false
        val rewards=lines.any {"对局奖励" in it}
        val best=lines.any {"全场最佳" in it}
        if(rewards && (best || lines.any {"复盘" in it}))return true
        return best && lines.any {"再来一局" in it.replace(" ","")} &&
            lines.any {"退出" in it} && lines.any {"经典" in it && "人" in it}
    }

    /**
     * 结算名单的版式锚点可以独立于获胜横幅存在：对局奖励或全场最佳/再来一局/复盘，
     * 加上“经典-N人”场次行即可尝试读取三列网格；真正采用时 SettlementRoster 仍要求
     * 多数帧一致和至少两个昵称与局内号码吻合，因此横幅漏读不会拖累身份名单。
     */
    fun hasRoster(lines:List<String>):Boolean {
        if(matches(lines))return true
        if(SettlementWinner.confirmedPage(lines) && lines.any {"对局奖励" in it})return true
        if(!lines.any {"对局奖励" in it})return false
        val mode=lines.any {Regex("经典[-·—一]?(\\d{1,2})人").containsMatchIn(it.replace(" ",""))}
        return mode
    }

    fun unobstructed(lines:List<String>)=hasRoster(lines) && lines.none {
        val text=it.replace(" ","")
        "点击任意处关闭" in text || "周经验值" in text || "角色经验" in text
    }

    private fun file(context:Context,id:Long)=AtomicFile(File(context.noBackupFilesDir,"settlement-$id.jpg"))

    fun isShowcase(context:Context,id:Long)=context.getSharedPreferences("settlement_frames",Context.MODE_PRIVATE)
        .getBoolean(id.toString(),false)
    @Synchronized fun save(context:Context,id:Long,frame:Bitmap,showcase:Boolean=false) {
        val target=file(context,id)
        if(showcase && target.baseFile.isFile && !isShowcase(context,id))return
        val out=target.startWrite()
        try {
            check(frame.compress(Bitmap.CompressFormat.JPEG,100,out))
            target.finishWrite(out)
            context.getSharedPreferences("settlement_frames",Context.MODE_PRIVATE).edit().putBoolean(id.toString(),showcase).apply()
            LocalRoster.revision.value+=1
        } catch(t:Throwable) {
            target.failWrite(out)
            throw t
        }
    }
    @Synchronized fun read(context:Context,id:Long):Bitmap? =
        runCatching {file(context,id).openRead().use {BitmapFactory.decodeStream(it)}}.getOrNull()

    @Synchronized fun forget(context:Context,id:Long)=file(context,id).delete()
}

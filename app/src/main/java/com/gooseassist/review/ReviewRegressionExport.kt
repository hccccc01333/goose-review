package com.gooseassist.review

import com.gooseassist.data.UserDataFiles

import com.gooseassist.assist.EvidenceImage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Explicit local export only. This never trains a model or uploads evidence. */
object ReviewRegressionExport {
    fun write(output: OutputStream,ledger: ReviewLedger,filesRoot: File,build: String): JSONObject {
        require(ledger.writable) {"账本校验未通过，不能导出成可信样本"}
        val ids=ledger.revisions.map {it.source.gameId}.distinct();require(ids.size<=1)
        val images=mutableMapOf<String,Pair<File,String>>();val evidence=mutableMapOf<String,JSONObject>();var reservedBytes=0L
        for(source in ledger.revisions.map {it.source}.distinctBy {it.sourceKey}) {
            val image=source.image
            val file=runCatching {
                image ?: return@runCatching null
                require(EvidenceImage.safePath(image.path))
                val file=UserDataFiles(filesRoot).image(image.path) ?: return@runCatching null
                require(file.isFile && file.length() in 1..10_000_000)
                file
            }.getOrNull()
            if(file==null) {
                evidence[source.sourceKey]=JSONObject().put("available",false).put("reason",if(image==null)"NO_FRAME_REFERENCE" else "FRAME_UNAVAILABLE")
            }else {
                val hash=hash(file)
                val name="evidence/$hash.${image!!.path.substringAfterLast('.')}"
                if(name !in images && reservedBytes+file.length()>200_000_000) {
                    evidence[source.sourceKey]=JSONObject().put("available",false).put("reason","EXPORT_IMAGE_LIMIT");continue
                }
                if(name !in images)reservedBytes+=file.length()
                images[name]=file to hash
                evidence[source.sourceKey]=JSONObject().put("available",true).put("entry",name).put("sha256",hash).put("round",image.round)
                    .put("offsetMs",image.offsetMs).put("sourceAt",image.sourceAt)
            }
        }
        val manifest=JSONObject().put("format","goose.review-regression.v1").put("gameId",ids.firstOrNull() ?: JSONObject.NULL)
            .put("build",build).put("exportedAt",System.currentTimeMillis())
            .put("history",JSONArray(ledger.revisions.map {it.json()}))
            .put("samples",JSONArray(ledger.active.map {c->
                val frame=evidence.getValue(c.source.sourceKey)
                JSONObject().put("review",c.json()).put("evidence",frame)
                    .put("evaluationEligibility",if(c.basis==ReviewBasis.EVIDENCE_CHECKED && frame.getBoolean("available"))"REVIEWED_FRAME" else "LABEL_REQUIRES_EVIDENCE")
                    .put("trainingReady",false)
            }))
            .put("limits",JSONArray(listOf("人工修正保留PLAYER_CLAIM来源，证据已核对也不是自动真值认证。",
                "只有当前有效修正进入samples；history保留撤销和旧版本。", "地图坐标是指定参考图归一化坐标，不是屏幕检测框。",
                "未提供目标框、独立复核和场次划分，不能直接当作训练集。", "本包不证明重跑后的算法准确率；回归需对同一sourceDigest生成新的预测。")))
        ZipOutputStream(output).use {zip->
            zip.putNextEntry(ZipEntry("manifest.json"));zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8));zip.closeEntry()
            images.forEach {(name,entry)->
                val (file,expectedHash)=entry
                // A changed/disappeared evidence file invalidates this export instead of silently relabelling it.
                require(file.isFile && file.length() in 1..10_000_000 && hash(file)==expectedHash) {"证据文件在导出时发生变化，请重新核对"}
                zip.putNextEntry(ZipEntry(name));file.inputStream().use {it.copyTo(zip)};zip.closeEntry()
            }
        }
        return JSONObject().put("activeSamples",ledger.active.size).put("revisions",ledger.revisions.size).put("evidenceFiles",images.size)
    }
    private fun hash(file: File): String {
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use {input->val buffer=ByteArray(32768);while(true) {val size=input.read(buffer);if(size<0)break;digest.update(buffer,0,size)}}
        return digest.digest().joinToString("") {"%02x".format(it.toInt() and 255)}
    }
}

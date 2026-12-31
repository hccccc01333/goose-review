package com.gooseassist.review

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** One append-only, integrity-linked ledger per game; raw Room/route files are never modified. */
class ReviewCorrectionStore(private val directory: File) {
    val changes=MutableStateFlow(0L)
    // Equal-length edits can share a filesystem timestamp. Only reuse a verified snapshot.
    private data class CachedLedger(val digest: ByteArray, val ledger: ReviewLedger, val lastHash: String?)
    private val cache=mutableMapOf<Long, CachedLedger>()
    private fun file(gameId: Long): File {require(gameId>0);return File(directory,"game_$gameId.jsonl")}
    @Synchronized fun read(gameId: Long): ReviewLedger {
        val f=file(gameId);if(!f.exists()) {cache.remove(gameId);return ReviewLedger(emptyList())}
        return runCatching {RandomAccessFile(f,"r").use {decode(it,gameId, allowCache=true).first}}
            .getOrElse {ReviewLedger(emptyList(),listOf("纠错账本无法读取：${it.message}"))}
    }
    @Synchronized fun append(c: ReviewCorrection,expectedHeadId: String?): ReviewLedger {
        directory.mkdirs()
        RandomAccessFile(file(c.source.gameId),"rw").use {f->f.channel.lock().use {
            val (ledger,previousHash)=decode(f,c.source.gameId)
            check(ledger.writable) {ledger.errors.joinToString("；")}
            check(ledger.revisions.size<10000) {"本局纠错账本已达上限，请先导出"}
            val head=ledger.heads[c.source.sourceKey]
            check(head?.id==expectedHeadId && c.revisionOf==expectedHeadId) {"记录已被更新，请重新打开后核对"}
            check(ledger.revisions.none {it.id==c.id}) {"纠错ID已存在"}
            check(c.action!=ReviewAction.RETRACT || head?.action==ReviewAction.CORRECT) {"没有可撤销的修正"}
            val payload=JSONObject().put("previousHash",previousHash ?: JSONObject.NULL).put("revision",c.json())
            val hash=ReviewJson.digest(payload);val row=payload.put("entryHash",hash).toString()+"\n"
            check(f.length()+row.toByteArray(Charsets.UTF_8).size<=64_000_000) {"本局纠错账本已达存储上限"}
            f.seek(f.length());f.write(row.toByteArray(Charsets.UTF_8));f.fd.sync()
        }}
        cache.remove(c.source.gameId)
        changes.value+=1
        return read(c.source.gameId)
    }
    private fun decode(f: RandomAccessFile,gameId: Long,allowCache: Boolean=false): Pair<ReviewLedger,String?> {
        val size=f.length()
        if(size>64_000_000)return ReviewLedger(emptyList(),listOf("纠错账本超过读取上限，未修改文件")) to null
        val bytes=ByteArray(size.toInt());f.seek(0);f.readFully(bytes)
        val digest=if(allowCache) MessageDigest.getInstance("SHA-256").digest(bytes) else null
        if(digest!=null) {
            cache[gameId]?.takeIf { it.digest.contentEquals(digest) }?.let { return it.ledger to it.lastHash }
        }
        val rows=bytes.toString(Charsets.UTF_8).split('\n');val revisions=mutableListOf<ReviewCorrection>();var hash: String?=null
        if(bytes.isNotEmpty() && bytes.last()!=10.toByte())return ReviewLedger(emptyList(),listOf("纠错账本末尾不完整，暂停写入；原文件保留")) to null
        for((i,line) in rows.withIndex()) {
            if(i==rows.lastIndex && line.isEmpty())break
            try {
                require(line.length<=262144)
                val j=JSONObject(line);val storedHash=j.getString("entryHash");j.remove("entryHash")
                require(ReviewJson.digest(j)==storedHash && (if(j.isNull("previousHash"))null else j.getString("previousHash"))==hash)
                val c=ReviewCorrection.read(j.getJSONObject("revision"));require(c.source.gameId==gameId)
                require(revisions.none {it.id==c.id});val head=revisions.lastOrNull {it.source.sourceKey==c.source.sourceKey}
                require(head?.id==c.revisionOf && (c.action!=ReviewAction.RETRACT || head?.action==ReviewAction.CORRECT))
                revisions+=c;hash=storedHash
            }catch(e: Exception) {return ReviewLedger(revisions,listOf("纠错账本第${i+1}行校验失败，暂停写入；原文件保留")) to hash}
        }
        val ledger=ReviewLedger(revisions)
        if(digest!=null && ledger.writable)cache[gameId]=CachedLedger(digest,ledger,hash)
        return ledger to hash
    }
}

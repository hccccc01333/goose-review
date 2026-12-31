package com.gooseassist.debug

import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Phone-owned evidence: bounded queue and disk budget; never depends on a connected USB reader. */
class DiagnosticArchive(val directory: File, private val maxBytes: Long=2L*1024*1024*1024,
    private val onThreadStart: ()->Unit={}) : AutoCloseable {
    private data class Write(val stream: String,val line: ByteArray,val image: ByteArray?,val id: Long) {
        val size: Long get()=line.size.toLong()+(image?.size ?: 0)
    }
    private val queue=ArrayBlockingQueue<Write>(2048)
    private val queuedBytes=AtomicLong()
    private val gate=Any()
    val dropped=AtomicLong()
    @Volatile var bytesWritten=0L;private set
    @Volatile var finished=false;private set
    @Volatile private var closing=false
    @Volatile var storageLimit=false;private set
    @Volatile var failure: String?=null;private set
    private val worker=Thread({runWriter()},"goose-debug-archive").apply {isDaemon=true;start()}

    fun append(stream: String,line: String,id: Long=0,image: ByteArray?=null): Boolean {
        require(stream in setOf("fast","frames","images","badges","combat"))
        val entry=Write(stream,(line+"\n").toByteArray(Charsets.UTF_8),image,id)
        synchronized(gate) {
            if(closing || storageLimit || failure!=null || queuedBytes.get()+entry.size>8*1024*1024 || !queue.offer(entry)) {
                dropped.incrementAndGet();return false
            }
            queuedBytes.addAndGet(entry.size)
        }
        return true
    }
    private fun runWriter() {
        val writers=mutableMapOf<String,BufferedWriter>()
        try {
            onThreadStart();directory.mkdirs()
            var flushed=System.nanoTime()
            while(!closing || queue.isNotEmpty()) {
                val entry=queue.poll(200,TimeUnit.MILLISECONDS)
                if(entry!=null) {
                    queuedBytes.addAndGet(-entry.size)
                    if(bytesWritten+entry.size>maxBytes) {storageLimit=true;dropped.incrementAndGet()}
                    else {
                        entry.image?.let { data ->
                            val folder=File(directory,entry.stream).apply {mkdirs()}
                            File(folder,"${entry.id}.jpg").outputStream().use {it.write(data)}
                        }
                        writers.getOrPut(entry.stream) {File(directory,"${entry.stream}.jsonl").bufferedWriter()}
                            .write(entry.line.toString(Charsets.UTF_8))
                        bytesWritten+=entry.size
                    }
                }
                if(System.nanoTime()-flushed>=1_000_000_000L) {
                    writers.values.forEach {it.flush()};writeState(false);flushed=System.nanoTime()
                }
            }
        } catch(error: Exception) {failure=error.javaClass.simpleName}
        finally {
            writers.values.forEach {runCatching {it.close()}}
            runCatching {writeState(true)};finished=true
        }
    }
    private fun writeState(closed: Boolean) {
        File(directory,"archive-state.json").writeText("""{"closed":$closed,"bytesWritten":$bytesWritten,"dropped":${dropped.get()},"storageLimit":$storageLimit,"failed":${failure!=null}}""")
    }
    override fun close() {synchronized(gate) {closing=true}}
    fun awaitClosed(timeoutMs: Long): Boolean {worker.join(timeoutMs);return finished}
}

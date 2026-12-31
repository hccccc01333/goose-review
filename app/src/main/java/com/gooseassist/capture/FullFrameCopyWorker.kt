package com.gooseassist.capture

import android.media.Image
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One owned Image at a time. Heavy full-screen copies never block fast capture delivery. */
class FullFrameCopyWorker(private val onError: (Exception)->Unit): AutoCloseable {
    private val busy=AtomicBoolean();private val lock=Any();private var closed=false
    private val executor=Executors.newSingleThreadExecutor {job->Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);job.run()
    },"goose-full-copy")}
    fun isBusy()=busy.get()
    /** True transfers image ownership; false leaves ownership with the caller. */
    fun offer(image: Image,copy: (Image)->Unit): Boolean {
        synchronized(lock) {
            if(closed || !busy.compareAndSet(false,true))return false
            try {executor.execute {
                try {synchronized(lock) {if(!closed)copy(image)}}
                catch(e: Exception) {onError(e)}
                finally {runCatching {image.close()};busy.set(false)}
            }}catch(e: Exception) {busy.set(false);onError(e);return false}
            return true
        }
    }
    fun retire(reader:android.media.ImageReader) {
        try { executor.execute {reader.close()} }
        catch (_:java.util.concurrent.RejectedExecutionException) {reader.close()}
    }
    override fun close() {synchronized(lock) {closed=true};executor.shutdown()}
}

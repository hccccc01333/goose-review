package com.gooseassist.perception

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A slow consumer requests a new capture instead of reusing a periodically cached screenshot. */
class FreshFrameMailbox<T:Any>(private val sequence: (T)->Long) {
    private val latest=MutableStateFlow<T?>(null)
    private val requested=AtomicBoolean()
    fun consumeRequest(): Boolean=requested.getAndSet(false)
    fun publish(frame: T) {latest.value=frame}
    suspend fun awaitNew(timeoutMs: Long=1000): T? {
        val previous=latest.value?.let(sequence) ?: Long.MIN_VALUE
        requested.set(true)
        return withTimeoutOrNull(timeoutMs) {latest.filterNotNull().first {sequence(it)>previous}}
    }
}

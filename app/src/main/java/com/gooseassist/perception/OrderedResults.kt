package com.gooseassist.perception

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Completed observations are evidence, not UI state. Keep every result in source order.
 * The bounded buffer absorbs short main-thread stalls; a full buffer suspends its
 * worker instead of silently erasing turns, badge confirmations or phase evidence.
 * Input image mailboxes remain latest-only so camera buffers never accumulate.
 */
class OrderedResults<T>(capacity: Int = 64) {
    private val channel = Channel<T>(capacity)
    val flow = channel.receiveAsFlow()
    suspend fun publish(value: T) = channel.send(value)
    fun close() = channel.cancel()
}

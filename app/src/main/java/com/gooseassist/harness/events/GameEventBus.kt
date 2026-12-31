package com.gooseassist.harness.events

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 进程内事件总线。同步分发，保证 World State 在事件产生后立刻更新；
 * 单个订阅者异常不会影响其他订阅者或事件生产者。
 */
class GameEventBus {
    private val listeners = CopyOnWriteArrayList<(GameEvent) -> Unit>()

    fun subscribe(listener: (GameEvent) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    fun publish(event: GameEvent) {
        listeners.forEach { listener -> runCatching { listener(event) } }
    }

    fun listenerCount(): Int = listeners.size
}

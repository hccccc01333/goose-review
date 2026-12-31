package com.gooseassist.game

import com.gooseassist.harness.events.GameEvent

/** 游戏适配器：把各游戏的原生事件翻译成统一 GameEvent。 */
interface GameAdapter<E> {
    val gameKey: String

    fun toGameEvent(event: E, gameId: Long?): GameEvent
}

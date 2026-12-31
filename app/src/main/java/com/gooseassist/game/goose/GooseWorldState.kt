package com.gooseassist.game.goose

import com.gooseassist.assist.RoundEvent
import com.gooseassist.harness.context.GameWorldState
import com.gooseassist.harness.context.GameWorldStateStore
import com.gooseassist.harness.context.WorldStateSource
import com.gooseassist.harness.events.GameEvent

/** 鹅鸭杀的世界状态回放/装配入口。 */
object GooseWorldState {

    fun toGameEvents(events: List<RoundEvent>, gameId: Long?): List<GameEvent> =
        events.map { event -> GooseAdapter.toGameEvent(event, gameId) }

    fun hydrate(
        store: GameWorldStateStore,
        events: List<RoundEvent>,
        gameId: Long?,
        source: WorldStateSource,
    ): GameWorldState = store.hydrate(toGameEvents(events, gameId), gameId, source)
}

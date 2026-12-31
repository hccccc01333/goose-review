package com.gooseassist.harness.context

import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventBus
import com.gooseassist.harness.events.GameEventKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * World State 的唯一写入口。
 * LIVE：订阅事件总线，实时更新；ARCHIVE：从历史事件回放，用于赛后面问。
 */
class GameWorldStateStore(
    bus: GameEventBus? = null,
    private val maxEvents: Int = 2000,
) {
    init { require(maxEvents > 0) { "maxEvents must be positive" } }
    private val _state = MutableStateFlow(GameWorldState.EMPTY)
    val state: StateFlow<GameWorldState> = _state.asStateFlow()

    private val subscription = bus?.subscribe { event -> apply(event) }

    @Synchronized
    fun apply(event: GameEvent): GameWorldState {
        // A historical world cannot acquire live observations, even for the same game ID.
        if (_state.value.source == WorldStateSource.ARCHIVE &&
            (event.kind != GameEventKind.GAME_START || event.gameId == _state.value.gameId)) return _state.value
        val next = GameWorldStateReducer.apply(_state.value, event, maxEvents)
        _state.value = next
        return next
    }

    /**
     * 从历史事件回放。已有实时事件时不覆盖，避免把刚发生的对局冲掉。
     */
    @Synchronized
    fun hydrate(
        events: List<GameEvent>,
        gameId: Long?,
        source: WorldStateSource,
    ): GameWorldState {
        if (_state.value.gameId != null || _state.value.sessionEventCount > 0) return _state.value
        var result = _state.value.copy(gameId = gameId, source = source)
        events
            .filter { it.gameId == gameId }
            .sortedWith(GameWorldStateReducer.eventOrder)
            .forEach { event -> result = GameWorldStateReducer.apply(result, event, maxEvents) }
        result = result.copy(gameId = result.gameId ?: gameId, source = source)
        _state.value = result
        return result
    }

    @Synchronized
    fun setRole(roleId: String?) {
        val current = _state.value
        if (current.source == WorldStateSource.ARCHIVE || current.roleId == roleId) return
        _state.value = current.copy(roleId = roleId, revision = current.revision + 1,
            updatedAt = System.currentTimeMillis())
    }

    @Synchronized
    fun reset() {
        _state.value = GameWorldState.EMPTY
    }

    fun close() {
        subscription?.close()
    }
}

package com.gooseassist.assist

/**
 * Assigns route evidence by its source capture time, including results delivered after
 * a meeting starts. Lifecycle calls and lookups belong to the same result-consumer thread.
 *
 * The sample epoch in [locate] must come from the captured frame/pipeline result. Reading
 * the consumer's current game epoch when a result arrives would relabel old-game frames.
 * This policy does not replace death, vision-mode, map-quality or recording-opt-in gates.
 */
class RouteRecordingWindow {
    data class RoundWindow(
        val gameEpoch: Long,
        val round: Int,
        val anchor: Long,
        val endExclusive: Long? = null,
    ) {
        fun contains(at: Long): Boolean = at >= anchor && (endExclusive == null || at < endExclusive)
    }

    private var gameEpoch: Long? = null
    private val rounds = mutableListOf<RoundWindow>()

    /** Use a fresh source epoch for every game; no round is open until [beginRound]. */
    @Synchronized fun beginGame(epoch: Long) {
        gameEpoch = epoch
        rounds.clear()
    }

    /** Anchors and boundaries use elapsed capture time, never result-delivery time. */
    @Synchronized fun beginRound(round: Int, anchor: Long) {
        val epoch = checkNotNull(gameEpoch) { "A game must begin before a route round" }
        require(round > 0 && anchor >= 0) { "Invalid route round or capture anchor" }
        rounds.lastOrNull()?.let { previous ->
            val end = checkNotNull(previous.endExclusive) { "Close the preceding route round first" }
            require(round > previous.round && anchor >= end) { "Route rounds cannot overlap the meeting boundary" }
        }
        rounds += RoundWindow(epoch, round, anchor)
    }

    /** This round excludes the meeting/game-end boundary; repeated closes are harmless. */
    @Synchronized fun endRound(boundary: Long) {
        val active = rounds.lastOrNull()?.takeIf { it.endExclusive == null } ?: return
        require(boundary >= active.anchor) { "A route boundary cannot precede its anchor" }
        rounds[rounds.lastIndex] = active.copy(endExclusive = boundary)
    }

    /** A closed round remains available for delayed evidence throughout this game. */
    @Synchronized fun locate(sampleEpoch: Long, at: Long): RoundWindow? {
        if (gameEpoch == null || sampleEpoch != gameEpoch) return null
        return rounds.lastOrNull { it.contains(at) }
    }

    @Synchronized fun reset() {
        gameEpoch = null
        rounds.clear()
    }
}

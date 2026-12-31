package com.gooseassist.detect

/** Only a fresh assignment card may cross the game-start boundary. Browsing a role never assigns it. */
class OwnRoleSession {
    private var pendingCard: Pair<RoleDetection, Long>? = null
    private var boundary = Long.MIN_VALUE

    @Synchronized fun assignmentCard(detection: RoleDetection, at: Long) {
        if (at >= boundary && at >= (pendingCard?.second ?: Long.MIN_VALUE)) pendingCard = detection to at
    }

    @Synchronized fun begin(at: Long): RoleDetection? {
        val fresh = pendingCard?.takeIf { it.second in maxOf(boundary, at - 10000)..at }?.first
        boundary = at; pendingCard = null
        return fresh
    }

    @Synchronized fun reset(at: Long) { boundary = at; pendingCard = null }
}

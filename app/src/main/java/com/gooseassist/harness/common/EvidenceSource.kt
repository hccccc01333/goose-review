package com.gooseassist.harness.common

/**
 * 证据来源：Agent 只能把 OBSERVED 当事实，其他来源必须显式标注。
 * 事件协议、工具结果与长期记忆共用这一套枚举。
 */
enum class EvidenceSource(val label: String) {
    OBSERVED("观察"),
    INFERRED("推断"),
    PLAYER_CLAIM("玩家陈述"),
    RULE("规则"),
    UNKNOWN("未知"),
}

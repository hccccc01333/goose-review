package com.gooseassist.ui

/**
 * 鹅鸭杀档案视觉令牌：午夜蓝紫底、奶油纸、金色徽章与鹅嘴橙。
 * Compose 页面与 Android Canvas 分享卡都读取同一组 ARGB 值。
 */
internal object GooseArt {
    // 白色极简主题：纯白纸面、墨黑文字、单一暖陶土强调。
    const val INK=0xFF171615
    const val NAVY=0xFF2B2A27
    const val PLUM=0xFF6B5446
    const val VIOLET=0xFF7A6A9B
    const val LAVENDER=0xFF8A7BA8
    const val GOLD=0xFFC66A42
    const val AMBER=0xFFD58B61
    const val ROSE=0xFFA75C6A
    const val TEAL=0xFF4F7E73
    const val MINT=0xFF6B8F7B
    const val SKY=0xFF557F9B
    const val CREAM=0xFFFFF5EB
    const val PAPER=0xFFFFFFFF
    const val MUTED=0xFF8E8880
    const val LINE=0xFFE9E6E0
    const val FOREST=0xFF3F5A47
    const val GOOSE_BLUE=0xFF5B8296
    const val DUCK_RED=0xFFA9523E
    const val NEUTRAL=0xFF9A7435

    fun accent(roleId:String?):Long=when(roleId) {
        "tracker","detector","engineer","goose","detective","sheriff" -> TEAL
        "medium","astral","luciddreamer","raven","luciddreamer" -> LAVENDER
        "duck","vigilante","assassin","serial","hitman","bomber" -> AMBER
        "birdwatcher","gravy","birdwatcher" -> GOLD
        "dodo","pelican","falcon","vulture","pigeon" -> ROSE
        else -> VIOLET
    }

    fun accent2(roleId:String?):Long=when(roleId) {
        "tracker","detector","engineer","goose","detective","sheriff" -> GOLD
        "medium","astral","luciddreamer","raven" -> TEAL
        "duck","vigilante","assassin","hitman","bomber" -> ROSE
        "birdwatcher","gravy" -> TEAL
        "dodo","pelican","falcon","vulture","pigeon" -> LAVENDER
        else -> TEAL
    }

    fun factionColor(faction:String?):Long=when(faction) {
        "goose" -> TEAL
        "duck" -> DUCK_RED
        "neutral" -> GOLD
        else -> VIOLET
    }
}

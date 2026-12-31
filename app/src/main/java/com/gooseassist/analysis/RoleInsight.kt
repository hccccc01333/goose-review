package com.gooseassist.analysis

import com.gooseassist.data.db.EventEntity
import com.gooseassist.roleintel.IntelKind
import com.gooseassist.roleintel.IntelOrigin
import com.gooseassist.roleintel.RoleIntel

/**
 * 角色专属分析：不同角色的同一句「我验到他是鸭」含义完全不同。
 * 这里按角色 id 输出该职业真正关心的情报与提醒。
 */
object RoleInsight {

    fun analyze(
        roleId: String,
        roleName: String,
        events: List<EventEntity>,
        attrs: List<Pair<String, String>> = emptyList(),
    ): List<String> {
        val mine = events.filter { it.note.startsWith("【$roleName·") }
        fun action(note: String) = note.substringAfter("】", "").trim()
        fun subject(note: String) = action(note).split(" · ").firstOrNull()?.trim().orEmpty()
        fun value(note: String) = action(note).split(" · ").drop(1).joinToString(" · ")
        val actions = mine.map { action(it.note) }

        return when (roleId) {
            "mortician" -> buildList {
                val legacy = mine.filter { it.note.contains("验尸") }.map { subject(it.note) to value(it.note) }
                val structured = events.mapNotNull { event -> RoleIntel.read(event.note)?.takeIf {
                    it.roleId == "mortician" && it.kind == IntelKind.BODY_CHECK &&
                        it.origin !in setOf(IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED)
                }?.let { (it.area ?: "区域未确认") to it.result } }
                val cats = (legacy + structured).distinct()
                add("验尸 ${cats.size} 次：${cats.joinToString("、") { "${it.first}=${it.second}" }}")
                val conflict = cats.groupBy({ it.first }, { it.second }).filter { it.value.distinct().size > 1 }
                if (conflict.isNotEmpty()) add("⚠ 身份结论冲突：${conflict.keys.joinToString("、")}")
                add("验尸结果属于技能情报；与尸体位置、编号分开记录，会议中可按证据复述")
            }
            "detective" -> buildList {
                val red = actions.count { it.contains("红刀") }
                val white = actions.count { it.contains("白刀") }
                add("查验 ${red + white} 次：红刀 $red / 白刀 $white")
                if (red > 0) add("红刀只代表本轮有出刀行为：警长/正义/鸭都会红刀，不等于鸭子")
                if (white > 0) add("白刀不能排除特殊鸭：鹈鹕吞噬、炸弹传递、单纯隐身/变形都不会被验出")
            }
            "medium" -> buildList {
                val legacy = mine.mapNotNull { subject(it.note).replace(Regex("[^0-9]"), "").toIntOrNull() }
                val structured = events.mapNotNull { event -> RoleIntel.read(event.note)?.takeIf {
                    it.roleId == "medium" && it.kind == IntelKind.COUNT &&
                        it.origin !in setOf(IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED)
                }?.dead }
                val nums = legacy + structured
                add("通报死亡人数 ${nums.size} 次：${nums.joinToString(" → ")}")
                for (i in 1 until nums.size) {
                    if (nums[i] > nums[i - 1]) add("⚠ 两次查验之间新增 ${nums[i] - nums[i - 1]} 名幽灵")
                }
                add("只能知道人数，不能识别死者身份或尸体位置")
            }
            "engineer" -> buildList {
                val areas = mine.filter { it.note.contains("红圈") || it.note.contains("地图红圈") }.map { subject(it.note) }
                add("记录红圈 ${areas.size} 处：${areas.joinToString(" → ")}")
                add("只有存活鸭子发动破坏才显示红圈；出局鸭破坏不提供线索")
                add("技能次数、冷却和适用模式以当前游戏说明为准")
            }
            "detector", "awaken_detector" -> buildList {
                val pts = mine.map { subject(it.note) to value(it.note) }
                add("扫描点 ${pts.size} 个：${pts.joinToString(" → ") { "${it.first}@${it.second}" }}")
                add("红点消失只能证明两次快照不同，不能单独证明死亡或具体移动路线")
                if (roleId == "detector") add("普通形态只能看位置，不能识别玩家编号（觉醒后可）")
            }
            "tracker" -> buildList {
                val pts = mine.map { subject(it.note) to value(it.note) }
                add("跟踪方位 ${pts.size} 条：${pts.joinToString(" → ") { "${it.first}@${it.second}" }}")
                add("标记目标死亡后箭头消失；目标隐身仍可显示方向")
            }
            "birdwatcher" -> buildList {
                val pts = mine.map { subject(it.note) to value(it.note) }
                add("视野观察 ${pts.size} 条：${pts.joinToString("、") { "${it.first}@${it.second}" }}")
                add("穿墙视野 5 秒切换；关灯时特殊视野受限，普通视野缩小")
            }
            "astral" -> buildList {
                add("灵魂记录 ${mine.size} 条")
                add("本体留在原地且不免疫伤害；灵魂可穿墙听谈话但难辨外观")
            }
            "canadian" -> buildList {
                val deaths = mine.filter { it.note.contains("我被刀") }
                add("被刀记录 ${deaths.size} 次：${deaths.map { subject(it.note) }.joinToString("、")}")
                add("报警延迟 1 秒；专杀/警长/地形/1秒内被吃/猎鹰与鹈鹕时刻不报警")
            }
            "sheriff", "vigilante", "hitman", "duck", "ninja", "sniper", "raider", "demonhunter" -> buildList {
                val kills = mine.filter { it.note.contains("击杀") || it.note.contains("出刀") || it.note.contains("开枪") || it.note.contains("狙击") }
                add("出刀记录 ${kills.size} 次：${kills.map { subject(it.note) }.joinToString("、")}")
                if (roleId == "sheriff") add("误伤好人会连带自己出局；击中立无惩罚")
                if (roleId == "vigilante") add("整局仅一次；会议不恢复次数，拼刀场例外")
                if (roleId == "hitman") add("鹅靠近尸体会自动报告；击加拿大鹅不触发报警")
                if (roleId == "ninja") add("一次最多两人；雾区加快冷却，国服准确 CD 未确认")
                if (roleId == "sniper") add("瞄准 15 秒（官方调整），可命中多人，听觉受限")
                if (roleId == "raider") add("处理尸体可缩短刀 CD；基础刀 25 秒")
            }
            "vulture", "eater" -> buildList {
                val eaten = mine.filter { it.note.contains("吃尸") || it.note.contains("吞尸") }
                add("吞尸 ${eaten.size} 次：${eaten.map { subject(it.note) }.joinToString("、")}")
                add(if (roleId == "vulture") "秃鹫按累计吞食数达成独立胜利；出局后不能继续" else "食鸟鸭每轮 1 次，出刀后 3 秒可吞；尸体无法报告与查验")
            }
            "pelican" -> buildList {
                val count = mine.count { it.note.contains("吞噬") || it.note.contains("吃") }
                add("腹中 ${count} 人 → 当前吞噬 CD ${25 + 5 * count} 秒")
                add("腹中人数不等于历史累计；鹈鹕死亡可释放腹中玩家")
                add("吞加拿大鹅不触发自动报警")
            }
            "pigeon", "awaken_pigeon" -> buildList {
                val infected = mine.count { it.note.contains("感染") }
                add("感染进度 $infected 人；普通公式 CD = 21－存活人数（冲突资料称已减 4 秒）")
                add("会议重置本轮感染进度；必须同一轮感染所有存活玩家")
                if (roleId == "awaken_pigeon") add("觉醒后可群体感染并用箭头找未感染玩家")
            }
            "bomber", "awaken_bomber" -> buildList {
                val bombs = mine.filter { it.note.contains("炸弹") || it.note.contains("传递") }
                add("炸弹记录 ${bombs.size} 次：${bombs.map { subject(it.note) }.joinToString("、")}")
                add("潜伏 6～15 秒，显形后 15 秒；接收后 3 秒才能再传")
                add("会议暂停倒计时，结束不足 9 秒调整为 9 秒；侦探查不出传炸弹")
            }
            "gravy" -> buildList {
                val protects = mine.count { it.note.contains("保护") || it.note.contains("弹刀") }
                add("保护/弹刀记录 $protects 次")
                add("完成首个任务解锁赏金，鸭可见；约 1.5 身位可弹刀")
                add("不免疫炸弹、滚石、吊桥、乌鸦攻击与鹈鹕吞噬；不是无敌")
            }
            "assassin", "magpie" -> buildList {
                val ok = actions.count { it.contains("猜对") }
                val bad = actions.count { it.contains("猜错") }
                add("猜测：对 $ok / 错 $bad")
                add(if (roleId == "assassin") "猜错自己出局；次数不随会议恢复" else "15 人场需猜对 6 人（官方），累计达标独立胜利")
            }
            "soldier", "persuader" -> buildList {
                val progress = mine.mapNotNull { action(it.note).toIntOrNull() }
                add("任务/票数进度：${progress.joinToString(" → ")}")
                add(if (roleId == "soldier") "完成 3～5 个任务解锁刀（人数决定数量），进度会议后保留" else "旧版 4 票解锁，2026-08 减 1 票→理论 3 票，待实测")
            }
            "cuckoo" -> buildList {
                val eggs = mine.count { it.note.contains("下蛋") || it.note.contains("蛋") }
                add("下蛋 $eggs 枚；开局/会议后 CD 13 秒（参考）")
                add("蛋可被踩碎；孵化足够数量进入布谷鸟时刻")
            }
            "grandpa" -> buildList {
                val gourds = mine.count { it.note.contains("葫芦") }
                add("葫芦 $gourds / 7 株；穿墙初始 10 秒、循环 30 秒（参考）")
                add("其他玩家可摘成熟葫芦获得一次性穿墙，不能摘自己的")
            }
            "lover" -> buildList {
                add("恋人记录 ${mine.size} 条")
                add("一方死亡另一方随之出局；可跨阵营配对，按恋人场独立规则结算")
            }
            "soul" -> buildList {
                add("声纹归档 ${mine.size} 段；会议按静音切段，一段一人")
                add("相似度只是启发式聚类，不能当成身份证据")
            }
            "raven", "crow", "survivalist", "dodo", "duel_dodo", "jinji", "celebrity", "mimic", "adventurer", "scapegoat", "luciddreamer", "silent", "alien", "mime", "sinner", "spy", "thief", "shapeshifter", "invisible" -> buildList {
                add("本角色记录 ${mine.size} 条：${actions.take(3).joinToString("、")}")
                when (roleId) {
                    "raven" -> add("初始尸体方向→会议暂离→鸭全灭解锁刀→存活≤3 渡鸦时刻")
                    "crow" -> add("全场腐化≥50% 进入乌鸦时刻，超时自身出局")
                    "dodo" -> add("只有被会议票出才获胜；被刀/被吞/被猜中不获胜")
                    "jinji" -> add("红包 CD 15 秒（活动服）/12 秒（先锋服）；8 人以下 5 个、9 人以上 10 个")
                    "spy" -> add("只有自己单独投票给目标才触发身份查验")
                    "thief" -> add("击倒目标后变成其外貌；与变形者不同时出现在对局")
                    "shapeshifter" -> add("变形 20 秒（官方），采集的形象不能重复使用")
                    "invisible" -> add("隐身 30 秒 CD、持续约 10 秒；仍可被跟踪者追踪")
                    "sinner" -> add("自身腐化 100% 解锁范围自爆，腐化模式限定")
                }
            }
            else -> buildList {
                add("本角色记录 ${mine.size} 条")
                if (mine.isNotEmpty()) add("最近：${actions.takeLast(3).joinToString(" → ")}")
                // 没有专属分支的角色，至少把 32 字段库里的核心机制完整带出来
                listOf("技能名称", "技能对象", "开局CD", "循环CD", "会议后CD", "持续时间", "使用次数", "触发条件", "特殊判定", "实战用途")
                    .forEach { key ->
                        val v = attrs.firstOrNull { it.first == key }?.second
                        if (!v.isNullOrBlank()) add("$key：$v")
                    }
            }
        }
    }
}

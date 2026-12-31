package com.gooseassist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.gooseassist.assist.RoundEvidenceBrief

/** Evidence notebook; copying never sends a message to the game or a model. */
@Composable
fun RoundBriefView(brief: RoundEvidenceBrief,onEvidence: (String)->Unit) {
    val clipboard=LocalClipboardManager.current
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("第${brief.round}轮 · 会议证据摘要",style=MaterialTheme.typography.titleMedium)
        Text("${brief.counts["recordedPlayerCount"]}个号码有目击记录 · ${brief.counts["skillEvidenceCount"]}项关键技能证据 · ${brief.counts["routeGapCount"]}处路线分段 · ${brief.counts["meetingRecordCount"] ?: 0}条公开会议结果",style=MaterialTheme.typography.bodySmall)
        Text("缺口不补线；首末目击不表示持续同处。候选、推算与玩家陈述请结合原图核对。",style=MaterialTheme.typography.bodySmall)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if(maxWidth<400.dp)Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick={clipboard.setText(AnnotatedString(brief.text(true)))},modifier=Modifier.fillMaxWidth(),enabled=!brief.empty,
                    colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("复制路线与目击")}
                OutlinedButton(onClick={clipboard.setText(AnnotatedString(brief.text()))},modifier=Modifier.fillMaxWidth(),enabled=!brief.empty,
                    colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("复制完整摘要")}
            } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={clipboard.setText(AnnotatedString(brief.text(true)))},modifier=Modifier.weight(1f),enabled=!brief.empty,
                colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("复制路线与目击")}
            OutlinedButton(onClick={clipboard.setText(AnnotatedString(brief.text()))},modifier=Modifier.weight(1f),enabled=!brief.empty,
                colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("复制完整摘要")}
            }
        }
        brief.sections.forEach {section->
            var expanded by remember(brief.gameId,brief.round,section.key) {mutableStateOf(false)}
            HorizontalDivider()
            Text(section.title,style=MaterialTheme.typography.titleSmall)
            if(section.lines.isEmpty())Text("暂无记录",style=MaterialTheme.typography.bodyMedium)
            (if(expanded)section.lines else section.lines.take(4)).forEach {line->
                Text(line.text,style=MaterialTheme.typography.bodyMedium)
                Text(line.source.label,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                line.imageEventId?.let {id->TextButton(onClick={onEvidence(id)},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("查看证据原图")}}
            }
            if(section.lines.size>4)TextButton(onClick={expanded=!expanded},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text(if(expanded)"收起${section.title}" else "展开${section.title}（${section.lines.size}条）")}
            if(section.truncated)Text("展示${section.lines.size}/${section.total}条；更多请查看原记录。",style=MaterialTheme.typography.bodySmall)
        }
    }
}

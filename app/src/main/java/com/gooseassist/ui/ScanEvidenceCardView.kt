package com.gooseassist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gooseassist.roleintel.*
import java.util.Locale

/** Shared by the real notebook and the offline device check. No hidden navigation or capture. */
@Composable
fun ScanEvidenceCardView(card: ScanEvidenceCard, onEvidence: (IntelEntry) -> Unit) {
    val candidate = card.choice.candidate
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("扫描证据 · ${evidenceTime(card.first.event.offsetMs)}–${evidenceTime(card.last.event.offsetMs)}", style = MaterialTheme.typography.titleSmall)
        Text(when(card.choice.status) {
            "STABLE_PEAK_CANDIDATE" -> "展开后候选 ${evidenceTime(card.anchorMs)} · ${candidate!!.snapshot.points.size}个清晰图样"
            "SINGLE_PEAK_REQUIRES_REVIEW" -> "单帧峰值 ${evidenceTime(card.anchorMs)} · ${candidate!!.snapshot.points.size}个清晰图样，需核对"
            "LEGACY_UNGROUPED" -> "旧快照未分段，需查看原帧"
            else -> "展开证据不足，暂不自动选帧"
        }, style = MaterialTheme.typography.bodyMedium)
        candidate?.let { s ->
            if(s.intel.image != null) TextButton(onClick = {onEvidence(IntelEntry(s.event,s.intel))}, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {Text("查看候选原图")}
            else Text("候选未保存截图", style = MaterialTheme.typography.bodySmall)
        }
        if(card.cooldownContext.isEmpty()) Text("附近10秒内没有可核对的扫描CD记录", style = MaterialTheme.typography.bodySmall)
        card.cooldownContext.forEach { row ->
            val cd = row.intel.cooldown!!
            if(ScanEvidenceCard.sameCapture(card.choice.candidate ?: card.last,row)) Text("与参考帧来自同次截图采样", style = MaterialTheme.typography.labelLarge)
            Text("${evidenceTime(row.event.offsetMs)} · ${row.intel.result}", style = MaterialTheme.typography.bodyMedium)
            val direction = when {cd.observedOffsetMs < card.anchorMs -> "早于参考帧"; cd.observedOffsetMs > card.anchorMs -> "晚于参考帧"; else -> "与参考帧相隔"}
            Text("读数来自 ${evidenceTime(cd.observedOffsetMs)} · ${row.intel.origin.label} · $direction${String.format(Locale.ROOT,"%.1f",kotlin.math.abs(cd.observedOffsetMs-card.anchorMs)/1000.0)}秒", style = MaterialTheme.typography.bodySmall)
            if(row.intel.image != null) TextButton(onClick = {onEvidence(row)}, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {Text("查看CD原图")}
            else if(ScanEvidenceCard.sameCapture(card.choice.candidate ?: card.last,row) && candidate?.intel?.image!=null)
                TextButton(onClick = {onEvidence(IntelEntry(candidate.event,candidate.intel))}, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {Text("在同帧原图核对CD")}
            else Text("此CD记录未保存截图", style = MaterialTheme.typography.bodySmall)
        }
        Text("时间邻近仅供回看；是否同一次施放、红点是否显示齐仍待确认。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun evidenceTime(ms: Long) = String.format(Locale.ROOT,"%02d:%02d.%03d",ms/60000,ms/1000%60,ms%1000)

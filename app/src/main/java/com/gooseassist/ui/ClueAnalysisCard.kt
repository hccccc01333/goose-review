package com.gooseassist.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.analysis.ClueAnalyzer
import com.gooseassist.data.db.EventEntity

/** 破绽分析 Agent：矛盾说法、轨迹推断与信息汇总 */
@Composable
fun ClueAnalysisCard(events: List<EventEntity>) {
    if (events.isEmpty()) return
    val report = remember(events) { ClueAnalyzer.analyze(events) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text("破绽分析 Agent", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(report.overview, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (report.suspicions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("疑点", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                report.suspicions.forEach {
                    Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
            }

            if (report.trajectories.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("走向分析", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                report.trajectories.forEach { Text(it, fontSize = 11.sp) }
            }

            if (report.claims.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("信息汇总（肉汁/报信）", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                report.claims.forEach { Text(it, fontSize = 11.sp) }
            }
        }
    }
}

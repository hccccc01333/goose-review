package com.gooseassist.ui

import androidx.compose.runtime.Composable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gooseassist.assist.*

@Composable
fun EvidenceDialog(event: RoundEvent,onClose: ()->Unit) {
    val card=androidx.compose.runtime.remember(event) { RecallCard.read(event.note)?.takeIf { it.primary.round==event.roundIndex } }
    val selected=androidx.compose.runtime.remember(event) { androidx.compose.runtime.mutableStateOf(EvidenceCaption.image(event)) }
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth(.92f).fillMaxHeight(.9f),shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Row {Text(EvidenceCaption.title(event),style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f));TextButton(onClick=onClose) {Text("关闭画面")}}
                Text(EvidenceCaption.source(event),style=MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                androidx.compose.runtime.key(event.sourceEventId, event.id, event.note,selected.value) {
                    AndroidView(factory={EvidencePhotoView(it,selected.value)},modifier=Modifier.fillMaxWidth().weight(1f))
                }
                if(card!=null && card.frames.size>1)Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    card.frames.forEachIndexed { i,image ->
                        FilterChip(selected.value==image,{selected.value=image},label={
                            Text("${i+1} · "+com.gooseassist.util.TimeFmt.mmss(image.offsetMs))
                        })
                    }
                }
            }
        }
    }
}

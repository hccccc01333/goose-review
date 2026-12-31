package com.gooseassist.perception

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

data class DigitReading(val number: Int, val confidence: Float)

/** Separate local numeric recognizer: a frozen badge crop never waits in the full-screen Chinese OCR queue. */
class FastDigitReader : AutoCloseable {
    private val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    fun read(bitmap: Bitmap): DigitReading? {
        val text=Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)))
        val candidates=text.textBlocks.flatMap { it.lines }.flatMap { it.elements }.mapNotNull { element ->
            val value=element.text.trim().replace('I','1').replace('l','1').replace('|','1')
            val number=value.takeIf { it.matches(Regex("0?[1-9]|1[0-5]")) }?.toIntOrNull() ?: return@mapNotNull null
            if(element.confidence<.90f)null else DigitReading(number,element.confidence)
        }
        return if(candidates.map { it.number }.distinct().size==1)candidates.maxByOrNull { it.confidence } else null
    }
    override fun close() { recognizer.close() }
}

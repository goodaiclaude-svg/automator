package com.personal.automator

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

data class TextHit(val text: String, val x: Int, val y: Int)

object OcrDetector {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Blocking call; use from a background thread. */
    fun recognize(bitmap: Bitmap): Text =
        Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 15, TimeUnit.SECONDS)

    fun blocks(result: Text): List<TextHit> =
        result.textBlocks.mapNotNull { block ->
            block.boundingBox?.let { TextHit(block.text, it.centerX(), it.centerY()) }
        }

    /** Case-insensitive whole-word match, so "Kid" does not match "Kidney". */
    fun findMatches(result: Text, keyword: String): List<TextHit> {
        val wanted = keyword.split(Regex("\\s+")).map { normalize(it) }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return emptyList()
        val hits = ArrayList<TextHit>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val words = line.elements.filter { normalize(it.text).isNotEmpty() }
                for (start in 0..words.size - wanted.size) {
                    val matches = wanted.indices.all {
                        normalize(words[start + it].text) == wanted[it]
                    }
                    if (!matches) continue
                    val box = Rect()
                    for (i in wanted.indices) {
                        words[start + i].boundingBox?.let { box.union(it) }
                    }
                    if (!box.isEmpty) {
                        hits.add(TextHit(line.text, box.centerX(), box.centerY()))
                    }
                }
            }
        }
        return hits
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
}

package com.personal.automator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Point
import java.io.File
import kotlin.math.abs
import kotlin.math.max

object ScreenMatcher {

    fun hexColor(bitmap: Bitmap, x: Int, y: Int): String? {
        if (x < 0 || y < 0 || x >= bitmap.width || y >= bitmap.height) return null
        return String.format("#%06X", bitmap.getPixel(x, y) and 0xFFFFFF)
    }

    fun colorMatches(bitmap: Bitmap, x: Int, y: Int, hex: String, tolerance: Int): Boolean {
        if (x < 0 || y < 0 || x >= bitmap.width || y >= bitmap.height) return false
        return similar(bitmap.getPixel(x, y), Color.parseColor(hex), tolerance)
    }

    private fun similar(a: Int, b: Int, tolerance: Int): Boolean =
        abs(Color.red(a) - Color.red(b)) <= tolerance &&
            abs(Color.green(a) - Color.green(b)) <= tolerance &&
            abs(Color.blue(a) - Color.blue(b)) <= tolerance

    private fun templateFile(context: Context, name: String): File {
        val clean = name.trim().removeSuffix(".png").replace(Regex("[^A-Za-z0-9_-]"), "_")
        val folder = File(context.filesDir, "templates").apply { mkdirs() }
        return File(folder, "$clean.png")
    }

    fun saveTemplate(context: Context, name: String, bitmap: Bitmap): Boolean =
        templateFile(context, name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

    fun loadTemplate(context: Context, name: String): Bitmap? {
        val file = templateFile(context, name)
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    /** Returns the center of the best match, or null. Same scale only. */
    fun findImage(
        screen: Bitmap,
        template: Bitmap,
        threshold: Double,
        tolerance: Int = 30
    ): Point? {
        val sw = screen.width
        val sh = screen.height
        val tw = template.width
        val th = template.height
        if (tw > sw || th > sh) return null

        val screenPixels = IntArray(sw * sh)
        screen.getPixels(screenPixels, 0, sw, 0, 0, sw, sh)
        val templatePixels = IntArray(tw * th)
        template.getPixels(templatePixels, 0, tw, 0, 0, tw, th)

        val offsets = ArrayList<Int>()
        val colors = ArrayList<Int>()
        val stepX = max(1, tw / 16)
        val stepY = max(1, th / 16)
        for (y in 0 until th step stepY) {
            for (x in 0 until tw step stepX) {
                val color = templatePixels[y * tw + x]
                if (Color.alpha(color) >= 128) {
                    offsets.add(y * sw + x)
                    colors.add(color)
                }
            }
        }
        if (offsets.isEmpty()) return null

        val sampleOffsets = offsets.toIntArray()
        val sampleColors = colors.toIntArray()
        val count = sampleOffsets.size
        var allowed = ((1.0 - threshold.coerceIn(0.0, 1.0)) * count).toInt()
        var best: Point? = null

        for (y in 0..sh - th) {
            if (Thread.currentThread().isInterrupted) return null
            for (x in 0..sw - tw) {
                val base = y * sw + x
                var misses = 0
                var i = 0
                while (i < count && misses <= allowed) {
                    val pixel = screenPixels[base + sampleOffsets[i]]
                    if (!similar(pixel, sampleColors[i], tolerance)) misses++
                    i++
                }
                if (misses <= allowed) {
                    best = Point(x + tw / 2, y + th / 2)
                    if (misses == 0) return best
                    allowed = misses - 1
                }
            }
        }
        return best
    }
}

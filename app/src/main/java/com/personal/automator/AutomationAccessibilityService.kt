package com.personal.automator

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AutomationAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AutomationAccessibilityService? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ScriptEngineManager.log("Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        ScriptEngineManager.stop()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        screenshotExecutor.shutdown()
        super.onDestroy()
    }

    // The blocking functions below must be called from a background thread.

    fun tap(x: Float, y: Float): Boolean = press(x, y, 60L)

    fun longPress(x: Float, y: Float, durationMs: Long = 700L): Boolean = press(x, y, durationMs)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(safe(x1), safe(y1))
            lineTo(safe(x2), safe(y2))
        }
        return dispatch(GestureDescription.StrokeDescription(path, 0L, limit(durationMs)))
    }

    /** Touches the start point, slides to the end point, then holds there. */
    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, holdMs: Long, moveMs: Long): Boolean {
        val movePath = Path().apply {
            moveTo(safe(x1), safe(y1))
            lineTo(safe(x2), safe(y2))
        }
        val move = GestureDescription.StrokeDescription(movePath, 0L, limit(moveMs), true)
        if (!dispatch(move)) return false
        val holdPath = Path().apply { moveTo(safe(x2), safe(y2)) }
        return dispatch(move.continueStroke(holdPath, 0L, limit(holdMs), false))
    }

    private fun press(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(safe(x), safe(y)) }
        return dispatch(GestureDescription.StrokeDescription(path, 0L, limit(durationMs)))
    }

    private fun safe(value: Float): Float = value.coerceAtLeast(0f)

    private fun limit(ms: Long): Long =
        ms.coerceIn(1L, GestureDescription.getMaxGestureDuration())

    private fun dispatch(stroke: GestureDescription.StrokeDescription): Boolean {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var completed = false
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }
        if (!dispatchGesture(gesture, callback, mainHandler)) return false
        latch.await(65, TimeUnit.SECONDS)
        return completed
    }

    fun captureScreen(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            ScriptEngineManager.log("Screenshots need Android 11 or newer")
            return null
        }
        var lastError = 0
        for (attempt in 1..5) {
            val latch = CountDownLatch(1)
            var bitmap: Bitmap? = null
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        try {
                            bitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                        } finally {
                            buffer.close()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        lastError = errorCode
                        latch.countDown()
                    }
                }
            )
            latch.await(5, TimeUnit.SECONDS)
            bitmap?.let { return it }
            // Android rate-limits screenshots, so wait before retrying.
            Thread.sleep(350)
        }
        ScriptEngineManager.log("Screenshot failed, error code $lastError")
        return null
    }
}

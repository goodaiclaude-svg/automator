package com.personal.automator

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

object FloatingBubble {

    private var bubble: TextView? = null

    val isShowing: Boolean
        get() = bubble != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context) {
        if (bubble != null) return
        val app = context.applicationContext
        val windows = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val size = (56 * app.resources.displayMetrics.density).toInt()

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 0
        params.y = size * 3

        val view = TextView(app)
        view.gravity = Gravity.CENTER
        view.textSize = 22f
        view.setTextColor(Color.WHITE)
        render(view, ScriptEngineManager.isRunning)

        val slop = ViewConfiguration.get(app).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        windows.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) toggle(app)
            }
            true
        }

        ScriptEngineManager.stateListener = { running -> render(view, running) }
        windows.addView(view, params)
        bubble = view
    }

    fun hide(context: Context) {
        val view = bubble ?: return
        val windows =
            context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ScriptEngineManager.stop()
        ScriptEngineManager.stateListener = null
        windows.removeView(view)
        bubble = null
    }

    private fun toggle(context: Context) {
        when {
            ScriptEngineManager.isRunning -> ScriptEngineManager.stop()
            AutomationAccessibilityService.instance == null ->
                Toast.makeText(context, "Enable the accessibility service", Toast.LENGTH_SHORT)
                    .show()
            else -> ScriptEngineManager.start(context)
        }
    }

    private fun render(view: TextView, running: Boolean) {
        view.text = if (running) "■" else "▶"
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (running) "#CCD32F2F" else "#CC2E7D32"))
        }
    }
}

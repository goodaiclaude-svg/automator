package com.personal.automator

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.util.concurrent.atomic.AtomicBoolean
import org.mozilla.javascript.Context as JsContext

private class StopScript : Error()

private class StoppableFactory(private val stopFlag: AtomicBoolean) : ContextFactory() {
    override fun makeContext(): JsContext {
        val cx = super.makeContext()
        cx.optimizationLevel = -1
        cx.languageVersion = JsContext.VERSION_ES6
        cx.instructionObserverThreshold = 1000
        return cx
    }

    override fun observeInstructionCount(cx: JsContext, instructionCount: Int) {
        if (stopFlag.get()) throw StopScript()
    }
}

private class JsFunction(
    private val body: (JsContext, Scriptable, Array<out Any?>) -> Any?
) : BaseFunction() {
    override fun call(
        cx: JsContext,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<out Any?>
    ): Any? = body(cx, scope, args)
}

object ScriptEngineManager {

    val DEFAULT_SCRIPT = """
        // Taps the first on-screen match from an enabled category.
        var CATEGORY = "Faction Assist";
        log("Started on " + screenWidth() + "x" + screenHeight());
        sleep(3000);

        while (true) {
            var targets = findCategoryTargets(CATEGORY);
            log("Found " + targets.length + " target(s)");
            if (targets.length > 0) {
                var t = targets[0];
                log(t.type + " at " + t.x + "," + t.y);
                tap(t.x, t.y);
            }
            sleep(1500);
        }
    """.trimIndent()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val logLines = ArrayDeque<String>()

    @Volatile
    private var stopFlag: AtomicBoolean? = null
    private var worker: Thread? = null

    var logListener: (() -> Unit)? = null
    var stateListener: ((Boolean) -> Unit)? = null

    val isRunning: Boolean
        get() = stopFlag != null

    fun loadScript(context: Context): String =
        context.getSharedPreferences("script", Context.MODE_PRIVATE)
            .getString("source", DEFAULT_SCRIPT) ?: DEFAULT_SCRIPT

    fun saveScript(context: Context, source: String) {
        context.getSharedPreferences("script", Context.MODE_PRIVATE)
            .edit().putString("source", source).apply()
    }

    fun log(message: String) {
        Log.i("Automator", message)
        synchronized(logLines) {
            logLines.addLast(message)
            while (logLines.size > 100) logLines.removeFirst()
        }
        mainHandler.post { logListener?.invoke() }
    }

    fun logText(): String = synchronized(logLines) { logLines.reversed().joinToString("\n") }

    @Synchronized
    fun start(context: Context) {
        if (isRunning) return
        val app = context.applicationContext
        val source = loadScript(app)
        val flag = AtomicBoolean(false)
        stopFlag = flag
        notifyState()
        worker = Thread {
            try {
                execute(app, source, flag)
                log("Script finished")
            } catch (e: Throwable) {
                when {
                    flag.get() -> log("Script stopped")
                    e is RhinoException -> log("JS error line ${e.lineNumber()}: ${e.details()}")
                    else -> log("Error: ${e.message ?: e.javaClass.simpleName}")
                }
            } finally {
                finished(flag)
            }
        }.also { it.start() }
    }

    @Synchronized
    fun stop() {
        stopFlag?.set(true)
        worker?.interrupt()
    }

    @Synchronized
    private fun finished(flag: AtomicBoolean) {
        if (stopFlag === flag) {
            stopFlag = null
            worker = null
            notifyState()
        }
    }

    private fun notifyState() {
        mainHandler.post { stateListener?.invoke(isRunning) }
    }

    private fun execute(context: Context, source: String, flag: AtomicBoolean) {
        val cx = StoppableFactory(flag).enterContext()
        try {
            val scope = cx.initSafeStandardObjects()
            Bridge(context, flag).install(scope)
            cx.evaluateString(scope, source, "script", 1, null)
        } finally {
            JsContext.exit()
        }
    }

    private class Bridge(private val context: Context, private val flag: AtomicBoolean) {
        private var cachedFrame: Bitmap? = null
        private var cachedAt = 0L

        private fun service(): AutomationAccessibilityService =
            AutomationAccessibilityService.instance
                ?: throw IllegalStateException("Enable the accessibility service first")

        private fun frame(): Bitmap? {
            val cached = cachedFrame
            if (cached != null && SystemClock.uptimeMillis() - cachedAt < 400) return cached
            cachedFrame = service().captureScreen()
            cachedAt = SystemClock.uptimeMillis()
            return cachedFrame
        }

        private fun number(args: Array<out Any?>, index: Int, fallback: Double? = null): Double {
            val value = args.getOrNull(index)
            if (value == null || value is Undefined) {
                return fallback ?: throw IllegalArgumentException("Missing argument ${index + 1}")
            }
            return JsContext.toNumber(value)
        }

        private fun string(args: Array<out Any?>, index: Int): String =
            JsContext.toString(args.getOrNull(index))

        private fun jsObject(
            cx: JsContext,
            scope: Scriptable,
            vararg entries: Pair<String, Any>
        ): Scriptable {
            val result = cx.newObject(scope)
            for ((key, value) in entries) ScriptableObject.putProperty(result, key, value)
            return result
        }

        private fun gesture(action: () -> Boolean): Boolean {
            val done = action()
            cachedFrame = null
            return done
        }

        private fun screenSize(): DisplayMetrics {
            val metrics = DisplayMetrics()
            val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            windows.defaultDisplay.getRealMetrics(metrics)
            return metrics
        }

        fun install(scope: Scriptable) {
            fun define(
                name: String,
                body: (JsContext, Scriptable, Array<out Any?>) -> Any?
            ) {
                val function = JsFunction { cx, s, args ->
                    if (flag.get()) throw StopScript()
                    body(cx, s, args)
                }
                ScriptableObject.putProperty(scope, name, function)
            }

            define("tap") { _, _, a ->
                gesture { service().tap(number(a, 0).toFloat(), number(a, 1).toFloat()) }
            }
            define("longPress") { _, _, a ->
                gesture {
                    service().longPress(
                        number(a, 0).toFloat(),
                        number(a, 1).toFloat(),
                        number(a, 2, 700.0).toLong()
                    )
                }
            }
            define("swipe") { _, _, a ->
                gesture {
                    service().swipe(
                        number(a, 0).toFloat(),
                        number(a, 1).toFloat(),
                        number(a, 2).toFloat(),
                        number(a, 3).toFloat(),
                        number(a, 4, 400.0).toLong()
                    )
                }
            }
            define("drag") { _, _, a ->
                gesture {
                    service().drag(
                        number(a, 0).toFloat(),
                        number(a, 1).toFloat(),
                        number(a, 2).toFloat(),
                        number(a, 3).toFloat(),
                        number(a, 4, 600.0).toLong(),
                        number(a, 5, 500.0).toLong()
                    )
                }
            }
            define("sleep") { _, _, a ->
                Thread.sleep(number(a, 0).toLong().coerceAtLeast(0L))
                Undefined.instance
            }
            define("log") { _, _, a ->
                log(a.joinToString(" ") { JsContext.toString(it) })
                Undefined.instance
            }
            define("screenWidth") { _, _, _ -> screenSize().widthPixels }
            define("screenHeight") { _, _, _ -> screenSize().heightPixels }
            define("getPixelColor") { _, _, a ->
                frame()?.let {
                    ScreenMatcher.hexColor(it, number(a, 0).toInt(), number(a, 1).toInt())
                }
            }
            define("matchesColor") { _, _, a ->
                val screen = frame()
                screen != null && ScreenMatcher.colorMatches(
                    screen,
                    number(a, 0).toInt(),
                    number(a, 1).toInt(),
                    string(a, 2),
                    number(a, 3, 20.0).toInt()
                )
            }
            define("saveTemplate") { _, _, a ->
                val screen = frame()
                if (screen == null) {
                    false
                } else {
                    val crop = Bitmap.createBitmap(
                        screen,
                        number(a, 1).toInt(),
                        number(a, 2).toInt(),
                        number(a, 3).toInt(),
                        number(a, 4).toInt()
                    )
                    ScreenMatcher.saveTemplate(context, string(a, 0), crop)
                }
            }
            define("findImage") { cx, s, a ->
                val template = ScreenMatcher.loadTemplate(context, string(a, 0))
                    ?: throw IllegalArgumentException("No template named ${string(a, 0)}")
                val point = frame()?.let {
                    ScreenMatcher.findImage(it, template, number(a, 1, 0.9))
                }
                point?.let { jsObject(cx, s, "x" to it.x, "y" to it.y) }
            }
            define("findText") { cx, s, a ->
                val hit = frame()?.let {
                    OcrDetector.findMatches(OcrDetector.recognize(it), string(a, 0)).firstOrNull()
                }
                hit?.let { jsObject(cx, s, "text" to it.text, "x" to it.x, "y" to it.y) }
            }
            define("readScreen") { cx, s, _ ->
                val hits = frame()?.let { OcrDetector.blocks(OcrDetector.recognize(it)) }
                    ?: emptyList()
                val items = hits.map {
                    jsObject(cx, s, "text" to it.text, "x" to it.x, "y" to it.y)
                }
                cx.newArray(s, items.toTypedArray<Any>())
            }
            define("findCategoryTargets") { cx, s, a ->
                val category = TagCategoryManager(context).find(string(a, 0))
                val items = ArrayList<Any>()
                if (category == null) {
                    log("No category named ${string(a, 0)}")
                } else if (category.enabled) {
                    frame()?.let { screen ->
                        val result = OcrDetector.recognize(screen)
                        for (keyword in category.keywords) {
                            for (hit in OcrDetector.findMatches(result, keyword)) {
                                items.add(
                                    jsObject(
                                        cx, s,
                                        "type" to keyword,
                                        "text" to hit.text,
                                        "x" to hit.x,
                                        "y" to hit.y
                                    )
                                )
                            }
                        }
                    }
                }
                cx.newArray(s, items.toTypedArray())
            }
        }
    }
}

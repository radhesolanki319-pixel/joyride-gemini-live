package inc.`fun`.joyride.geminilive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Haath-pair: Accessibility se tap / swipe / type / back / home.
 * Coordinates hamesha 0..1000 (screen ke hisaab se), model ko asal pixel nahi chahiye.
 */
class ControlsService : AccessibilityService() {

    companion object {
        @Volatile var instance: ControlsService? = null
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private var pill: TextView? = null

    override fun onServiceConnected() {
        instance = this
        LiveState.say("Controls taiyaar hain. Start dabao, bolo, main screen par kaam karunga.")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        hidePill()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() { /* kuch nahi */ }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* kuch nahi */ }

    // ---------- overlay pill ----------
    fun showPill(text: String) {
        if (!LiveState.running) return
        main.post {
            try {
                val wm = getSystemService(WindowManager::class.java) ?: return@post
                var v = pill
                if (v == null) {
                    v = TextView(this).apply {
                        setTextColor(Color.WHITE)
                        textSize = 13f
                        setPadding(36, 18, 36, 18)
                        setBackgroundColor(0xCC102578.toInt())
                        maxLines = 2
                    }
                    val lp = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        y = 60
                    }
                    wm.addView(v, lp)
                    pill = v
                }
                v.text = "● Joyride Live — ${text.take(90)}"
                v.visibility = View.VISIBLE
            } catch (t: Throwable) { /* overlay na bane toh bhi kaam chale */ }
        }
    }

    fun hidePill() {
        main.post {
            try {
                pill?.let { getSystemService(WindowManager::class.java)?.removeView(it) }
            } catch (t: Throwable) { /* chup */ }
            pill = null
        }
    }

    // ---------- screenshot (text fallback ke liye) ----------
    fun screenshotJpeg(maxWidth: Int = 720): ByteArray? {
        val latch = CountDownLatch(1)
        var out: ByteArray? = null
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                Executors.newSingleThreadExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            result.hardwareBuffer.close()
                            if (bmp != null) {
                                out = GeminiLive.bitmapToJpeg(bmp, maxWidth)
                                bmp.recycle()
                            }
                        } catch (t: Throwable) { /* null rahega */ }
                        latch.countDown()
                    }
                    override fun onFailure(errorCode: Int) { latch.countDown() }
                }
            )
        } catch (t: Throwable) {
            return null
        }
        try { latch.await(4, TimeUnit.SECONDS) } catch (t: Throwable) { /* chup */ }
        return out
    }

    // ---------- action chalao ----------
    /** Blocking call — background thread se bulana. Jawab Hinglish me. */
    fun perform(args: JSONObject): String {
        return try {
            val action = args.optString("action").trim().lowercase()
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()
            fun px(v: Double, total: Float): Float =
                (v.coerceIn(0.0, 1000.0) / 1000.0 * total).toFloat()

            when (action) {
                "tap", "click" -> {
                    val x = px(args.optDouble("x", -1.0), w)
                    val y = px(args.optDouble("y", -1.0), h)
                    if (args.optDouble("x", -1.0) < 0 || args.optDouble("y", -1.0) < 0)
                        "Tap ke liye jagah (x, y) nahi mili."
                    else if (gesture(x, y, x, y, 60)) "Tap kar diya."
                    else "Tap nahi ho paya, screen par kuch aur aa gaya hoga."
                }
                "long_press" -> {
                    val x = px(args.optDouble("x", 500.0), w)
                    val y = px(args.optDouble("y", 500.0), h)
                    if (gesture(x, y, x, y, 650)) "Der tak dabaa diya." else "Long press nahi ho paya."
                }
                "swipe", "drag" -> {
                    val x1 = px(args.optDouble("x", 500.0), w)
                    val y1 = px(args.optDouble("y", 700.0), h)
                    val x2 = px(args.optDouble("x2", args.optDouble("to_x", 500.0)), w)
                    val y2 = px(args.optDouble("y2", args.optDouble("to_y", 300.0)), h)
                    if (gesture(x1, y1, x2, y2, 280)) "Swipe kar diya." else "Swipe nahi ho paya."
                }
                "scroll_down" ->
                    if (gesture(w / 2, h * 0.72f, w / 2, h * 0.30f, 300)) "Neeche scroll kiya."
                    else "Scroll nahi ho paya."
                "scroll_up" ->
                    if (gesture(w / 2, h * 0.30f, w / 2, h * 0.72f, 300)) "Upar scroll kiya."
                    else "Scroll nahi ho paya."
                "type", "type_text" -> typeText(args.optString("text"))
                "back" -> if (global(GLOBAL_ACTION_BACK)) "Back kar diya." else "Back nahi ho paya."
                "home" -> if (global(GLOBAL_ACTION_HOME)) "Home par aa gaye." else "Home nahi ho paya."
                "recents" -> if (global(GLOBAL_ACTION_RECENTS)) "Recent apps khol diye." else "Recents nahi khula."
                "notifications" ->
                    if (global(GLOBAL_ACTION_NOTIFICATIONS)) "Notifications khol diye."
                    else "Notifications nahi khule."
                "wait" -> {
                    val ms = args.optLong("ms", 1200).coerceIn(200, 5000)
                    Thread.sleep(ms)
                    "Ruk kar screen fir dekhi."
                }
                "done" -> "Kaam pura."
                else -> "Yeh action samajh nahi aaya: $action"
            }
        } catch (t: Throwable) {
            "Action karte waqt gadbad ho gayi, fir koshish karo."
        }
    }

    private fun global(action: Int): Boolean = try {
        val latch = CountDownLatch(1)
        var ok = false
        main.post {
            try { ok = performGlobalAction(action) } catch (t: Throwable) { ok = false }
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        ok
    } catch (t: Throwable) {
        false
    }

    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        main.post {
            try {
                val path = Path().apply {
                    moveTo(x1, y1)
                    if (x1 != x2 || y1 != y2) lineTo(x2, y2)
                }
                val stroke = GestureDescription.StrokeDescription(path, 0, durMs)
                val desc = GestureDescription.Builder().addStroke(stroke).build()
                val accepted = dispatchGesture(desc, object : GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
                    override fun onCancelled(d: GestureDescription?) { ok = false; latch.countDown() }
                }, main)
                if (!accepted) latch.countDown()
            } catch (t: Throwable) {
                latch.countDown()
            }
        }
        return try {
            latch.await(4, TimeUnit.SECONDS)
            Thread.sleep(350) // screen sambhalne do
            ok
        } catch (t: Throwable) {
            false
        }
    }

    private fun sensitive(type: Int): Boolean =
        when (type and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)) {
            0x81, 0x91, 0xe1, 0x12 -> true
            else -> false
        }

    private fun typeText(text: String): String {
        if (text.isEmpty()) return "Likho kya hai, woh nahi mila."
        if (text.length > 4000) return "Text bahut lamba hai."
        return try {
            val node: AccessibilityNodeInfo? = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (node != null && (node.isPassword || sensitive(node.inputType))) {
                return "Password wali jagah par main nahi likhta. Woh tum khud likho."
            }
            // Pehle IME raasta (asal keyboard connection)
            try {
                val ime = inputMethod
                val conn = ime?.currentInputConnection
                val info = ime?.currentInputEditorInfo
                if (conn != null && info != null && !sensitive(info.inputType)) {
                    conn.commitText(text, 1, null)
                    Thread.sleep(300)
                    return "Likh diya."
                }
            } catch (t: Throwable) { /* neeche wala raasta */ }
            if (node == null || !node.isEditable) {
                return "Likhne wali jagah chuni nahi hai. Pehle us jagah par tap karo."
            }
            val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
            val ok = node.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        existing + text
                    )
                }
            )
            if (ok) "Likh diya." else "Likh nahi paya, jagah par tap karke fir bolo."
        } catch (t: Throwable) {
            "Likhne me gadbad ho gayi."
        }
    }
}

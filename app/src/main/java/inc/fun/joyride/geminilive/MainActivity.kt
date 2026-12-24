package inc.`fun`.joyride.geminilive

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var taskField: EditText
    private val bg = Executors.newSingleThreadExecutor()
    private val textRunning = AtomicBoolean(false)
    private var tts: TextToSpeech? = null

    companion object {
        private const val REQ_MIC = 11
        private const val REQ_PROJECTION = 12
        private const val REQ_NOTIF = 13
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { buildUi() } catch (t: Throwable) {
            Toast.makeText(this, "Screen banane me gadbad ho gayi.", Toast.LENGTH_LONG).show()
        }
        try {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try { tts?.language = Locale("hi", "IN") } catch (t: Throwable) { /* chup */ }
                }
            }
        } catch (t: Throwable) { /* awaaz na bane toh text chalega */ }
    }

    override fun onResume() {
        super.onResume()
        LiveState.listener = { msg -> runOnUiThread { showStatus(msg) } }
        showStatus(LiveState.status)
        refreshKeyHint()
    }

    override fun onPause() {
        if (LiveState.listener != null) LiveState.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (t: Throwable) {}
        super.onDestroy()
    }

    private fun showStatus(msg: String) {
        try {
            val controls = if (ControlsService.instance != null) "Controls: ON" else "Controls: OFF"
            val key = if (KeyVault.hasKey(this)) "Key: lagi hai" else "Key: nahi hai"
            val live = if (LiveState.running) "Live: chal raha hai" else "Live: band"
            statusView.text = "$msg\n\n$controls   •   $key   •   $live"
        } catch (t: Throwable) { /* chup */ }
    }

    private fun refreshKeyHint() {
        try {
            keyField.hint = if (KeyVault.hasKey(this))
                "Key lagi hai — badalni ho toh nayi daalo"
            else "Gemini API key yaha daalo"
            if (modelField.text.isNullOrBlank()) modelField.setText(KeyVault.model(this))
        } catch (t: Throwable) { /* chup */ }
    }

    private fun label(text: String, size: Float = 15f, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.WHITE)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 18, 0, 6)
        }

    private fun field(hintText: String, password: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(0xFF8FA3BF.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFF16233C.toInt())
            if (password) inputType =
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }

    private fun button(text: String, primary: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 16f
            isAllCaps = false
            setTextColor(if (primary) Color.WHITE else 0xFFBFE0FF.toInt())
            setBackgroundColor(if (primary) 0xFF1565D8.toInt() else 0xFF1D2C47.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12; topMargin = 4 }
            setOnClickListener {
                try { onClick() } catch (t: Throwable) {
                    LiveState.say("Kuch gadbad ho gayi, fir koshish karo.")
                }
            }
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 54, 44, 54)
            setBackgroundColor(0xFF0B1220.toInt())
        }

        root.addView(TextView(this).apply {
            text = "Joyride Live"
            textSize = 30f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Bolo, Gemini screen dekh kar phone chalaye. Awaaz + screen sirf session ke time jaate hain."
            textSize = 14f
            setTextColor(0xFFB9C7DE.toInt())
            setPadding(0, 8, 0, 10)
        })

        statusView = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFFE6F0FF.toInt())
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFF12203A.toInt())
            gravity = Gravity.START
        }
        root.addView(statusView)

        root.addView(label("1) Gemini API key", bold = true))
        keyField = field("Gemini API key yaha daalo", password = true)
        root.addView(keyField)
        root.addView(button("Key save karo") {
            val k = keyField.text?.toString()?.trim().orEmpty()
            if (k.length < 10) {
                LiveState.say("Key chhoti lag rahi hai. Puri key daalo.")
            } else if (KeyVault.saveKey(this, k)) {
                keyField.setText("")
                LiveState.say("Key phone me band karke rakh di. Ab Controls on karo.")
                refreshKeyHint()
            } else {
                LiveState.say("Key save nahi ho payi, fir koshish karo.")
            }
        })
        root.addView(button("Key hatao") {
            KeyVault.clearKey(this)
            LiveState.say("Key hata di. Nayi key daale bina session nahi chalega.")
            refreshKeyHint()
        })

        root.addView(label("Live model (na chale toh khud dusra try hoga)"))
        modelField = field(KeyVault.DEFAULT_MODEL)
        root.addView(modelField)
        root.addView(button("Model save karo") {
            val m = modelField.text?.toString()?.trim().orEmpty()
            if (m.isEmpty()) {
                LiveState.say("Model ka naam khaali hai.")
            } else {
                KeyVault.saveModel(this, m)
                LiveState.say("Model rakh diya: $m")
            }
        })

        root.addView(label("2) Phone chalane ki anumati", bold = true))
        root.addView(button("Accessibility me Controls on karo") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                LiveState.say("List me Joyride Live Controls chuno aur on karo, fir wapas aao.")
            } catch (t: Throwable) {
                LiveState.say("Settings nahi khuli. Phone ki Settings se Accessibility kholo.")
            }
        })

        root.addView(label("3) Live session", bold = true))
        root.addView(button("▶  Start — bolo aur kaam karwao", primary = true) { startLive() })
        root.addView(button("■  Stop") {
            try {
                startService(Intent(this, LiveService::class.java)
                    .setAction(LiveService.ACTION_STOP))
            } catch (t: Throwable) { /* chup */ }
            LiveState.say("Session band kar diya.")
        })

        root.addView(label("Live atke toh text se chalao", bold = true))
        root.addView(TextView(this).apply {
            text = "Kaam likho, main screen ki tasveer dekh-dekh kar kadam-kadam karunga."
            textSize = 13f
            setTextColor(0xFFB9C7DE.toInt())
            setPadding(0, 0, 0, 8)
        })
        taskField = field("Jaise: Settings kholo aur Wi-Fi on karo")
        root.addView(taskField)
        root.addView(button("Text wala kaam chalao") { startTextTask() })
        root.addView(button("Text wala kaam roko") {
            textRunning.set(false)
            LiveState.say("Text wala kaam rok diya.")
        })

        root.addView(TextView(this).apply {
            text = "Dhyaan do: password, OTP aur paisa wala kadam main nahi karunga — woh tum khud karna. " +
                "Key sirf is phone me band rehti hai, kahin bheji nahi jaati (sirf Gemini ko session ke liye)."
            textSize = 12f
            setTextColor(0xFF8FA3BF.toInt())
            setPadding(0, 22, 0, 0)
        })

        setContentView(ScrollView(this).apply { addView(root) })
        showStatus(LiveState.status)
        refreshKeyHint()
    }

    private fun startLive() {
        if (!KeyVault.hasKey(this)) {
            LiveState.say("Pehle Gemini API key daalo, fir Start dabao.")
            return
        }
        if (ControlsService.instance == null) {
            LiveState.say("Pehle Accessibility me Joyride Live Controls on karo.")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            LiveState.say("Mic ki anumati do, fir Start dabao.")
            return
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            try { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF) }
            catch (t: Throwable) { /* chup */ }
        }
        try {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_PROJECTION)
            LiveState.say("Screen share ki anumati do — tabhi main screen dekh paunga.")
        } catch (t: Throwable) {
            LiveState.say("Screen share ki anumati wali screen nahi khuli.")
        }
    }

    @Deprecated("startActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        try {
            val intent = Intent(this, LiveService::class.java)
                .setAction(LiveService.ACTION_START)
                .putExtra(LiveService.EXTRA_CODE, resultCode)
                .putExtra(LiveService.EXTRA_DATA, data)
            startForegroundService(intent)
            if (data == null || resultCode != RESULT_OK) {
                LiveState.say("Screen share nahi mila, sirf awaaz se baat hogi.")
            }
        } catch (t: Throwable) {
            LiveState.say("Session shuru nahi ho paya, fir Start dabao.")
        }
    }

    // ---------- Text fallback loop ----------
    private fun startTextTask() {
        val task = taskField.text?.toString()?.trim().orEmpty()
        if (task.isEmpty()) {
            LiveState.say("Pehle kaam likho, fir chalao.")
            return
        }
        val key = KeyVault.loadKey(this)
        if (key.isNullOrBlank()) {
            LiveState.say("Pehle Gemini API key daalo.")
            return
        }
        val controls = ControlsService.instance
        if (controls == null) {
            LiveState.say("Pehle Accessibility me Joyride Live Controls on karo.")
            return
        }
        if (!textRunning.compareAndSet(false, true)) {
            LiveState.say("Ek kaam pehle se chal raha hai.")
            return
        }
        LiveState.say("Kaam shuru: $task")
        bg.execute {
            var history = "abhi shuru hua"
            try {
                for (step in 1..10) {
                    if (!textRunning.get()) break
                    val jpeg = try { controls.screenshotJpeg() } catch (t: Throwable) { null }
                    val action = GeminiLive.nextTextAction(key, task, history, jpeg)
                    if (action == null) break
                    val name = action.optString("action", "").lowercase()
                    if (name == "done") {
                        val doneText = action.optString("text", "Kaam pura ho gaya.")
                        LiveState.say(doneText)
                        speak(doneText)
                        break
                    }
                    LiveState.say("Kadam $step: $name")
                    val result = controls.perform(action)
                    history += " | $name -> $result"
                    if (step == 10) {
                        LiveState.say("10 kadam ho gaye, yahi ruk raha hoon. Screen dekh kar bolo aage kya karun.")
                        speak("Das kadam ho gaye, yahi ruk raha hoon.")
                    }
                }
            } catch (t: Throwable) {
                LiveState.say("Kaam beech me atak gaya. Screen dekh kar fir bolo.")
            } finally {
                textRunning.set(false)
            }
        }
    }

    private fun speak(text: String) {
        try { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "joyride-live") }
        catch (t: Throwable) { /* chup */ }
    }
}

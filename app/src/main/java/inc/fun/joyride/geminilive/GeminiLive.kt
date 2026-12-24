package inc.`fun`.joyride.geminilive

import android.graphics.Bitmap
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Gemini Live API — official raw WebSocket raasta (BidiGenerateContent).
 * "Antigravity SDK" naam ka koi public Android SDK nahi hai; yahi asal raasta hai.
 * Mic 16kHz PCM andar, awaaz 24kHz PCM bahar, screen JPEG frames, function calling se action.
 */
object GeminiLive {

    const val WS_URL =
        "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Live session lamba chalta hai
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    fun bitmapToJpeg(bmp: Bitmap, maxWidth: Int): ByteArray? = try {
        val scaled = if (bmp.width > maxWidth) {
            val h = (bmp.height.toFloat() * maxWidth / bmp.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, maxWidth, h, true)
        } else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 62, out)
        if (scaled !== bmp) scaled.recycle()
        out.toByteArray()
    } catch (t: Throwable) {
        null
    }

    fun systemPrompt(): String = """
        Tum Joyride Live ho — phone chalane wala dost. User Hindi/Hinglish me bolega,
        tum bhi seedhi Hinglish me chhota jawab do.
        Tumhe phone ki screen ki tasveerein milti rahengi. Screen dekh kar phone_action
        function se kaam karo: tap, long_press, swipe, scroll_down, scroll_up, type,
        back, home, recents, notifications, wait, done.
        Coordinates 0 se 1000 ke beech hain: x=0 baayein, x=1000 daayein, y=0 upar, y=1000 neeche.
        Ek baar me ek hi action karo, fir nayi screen dekh kar agla kadam lo.
        Kaam pura ho jaye toh done karo aur bolo kya kiya.
        Password, OTP, paisa bhejna — yeh kabhi khud mat karo, user ko bolo woh khud kare.
        Jo screen par dikhe wahi bolo, andaza mat lagao. Atak jao toh saaf bolo kahan atke.
    """.trimIndent()

    fun setupMessage(model: String): String {
        val actionProps = JSONObject()
            .put("action", JSONObject()
                .put("type", "STRING")
                .put("description", "Kaun sa action karna hai")
                .put("enum", JSONArray(listOf(
                    "tap", "long_press", "swipe", "scroll_down", "scroll_up", "type",
                    "back", "home", "recents", "notifications", "wait", "done"
                ))))
            .put("x", JSONObject().put("type", "NUMBER")
                .put("description", "Tap/swipe shuru ki jagah, 0-1000"))
            .put("y", JSONObject().put("type", "NUMBER")
                .put("description", "Tap/swipe shuru ki unchai, 0-1000"))
            .put("x2", JSONObject().put("type", "NUMBER")
                .put("description", "Swipe khatm ki jagah, 0-1000"))
            .put("y2", JSONObject().put("type", "NUMBER")
                .put("description", "Swipe khatm ki unchai, 0-1000"))
            .put("text", JSONObject().put("type", "STRING")
                .put("description", "type action ke liye likhne wala text"))
            .put("ms", JSONObject().put("type", "NUMBER")
                .put("description", "wait action ke liye kitna rukna hai (ms)"))

        val fn = JSONObject()
            .put("name", "phone_action")
            .put("description",
                "Phone ki screen par ek action karo. Coordinates 0-1000 me do.")
            .put("parameters", JSONObject()
                .put("type", "OBJECT")
                .put("properties", actionProps)
                .put("required", JSONArray(listOf("action"))))

        val setup = JSONObject()
            .put("model", if (model.startsWith("models/")) model else "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray(listOf("AUDIO")))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", "Puck")))))
            .put("systemInstruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("tools", JSONArray().put(JSONObject()
                .put("functionDeclarations", JSONArray().put(fn))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())

        return JSONObject().put("setup", setup).toString()
    }

    fun audioMessage(pcm16k: ByteArray, len: Int): String =
        JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
            .put("mimeType", "audio/pcm;rate=16000")
            .put("data", Base64.encodeToString(pcm16k, 0, len, Base64.NO_WRAP))))
            .toString()

    fun videoMessage(jpeg: ByteArray): String =
        JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject()
            .put("mimeType", "image/jpeg")
            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
            .toString()

    fun textMessage(text: String): String =
        JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString()

    fun toolResponse(id: String?, name: String, result: String): String {
        val fr = JSONObject()
            .put("name", name)
            .put("response", JSONObject().put("result", result))
        if (!id.isNullOrEmpty()) fr.put("id", id)
        return JSONObject().put("toolResponse", JSONObject()
            .put("functionResponses", JSONArray().put(fr))).toString()
    }

    interface Callbacks {
        fun onSetupDone(model: String)
        fun onAudio(pcm24k: ByteArray)
        fun onInterrupted()
        fun onUserText(text: String)
        fun onModelText(text: String)
        fun onToolCall(id: String?, name: String, args: JSONObject)
        fun onClosed(reason: String, beforeSetup: Boolean)
    }

    class Session(
        private val apiKey: String,
        private val models: List<String>,
        private val cb: Callbacks
    ) {
        @Volatile var ws: WebSocket? = null
            private set
        @Volatile var setupDone = false
            private set
        @Volatile private var stopped = false
        @Volatile private var modelIndex = 0
        @Volatile var currentModel: String = models.firstOrNull() ?: KeyVault.DEFAULT_MODEL
            private set

        fun start() {
            stopped = false
            connect()
        }

        private fun connect() {
            if (stopped) return
            currentModel = models.getOrElse(modelIndex) { models.last() }
            setupDone = false
            val req = Request.Builder()
                .url("$WS_URL?key=$apiKey")
                .build()
            ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    try { webSocket.send(setupMessage(currentModel)) }
                    catch (t: Throwable) { /* onFailure sambhalega */ }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handle(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                    try { handle(bytes.utf8()) } catch (t: Throwable) { /* chup */ }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    try { webSocket.close(1000, null) } catch (t: Throwable) { /* chup */ }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    failed("Session band ho gaya ($code).")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code
                    failed(
                        when (code) {
                            400 -> "Gemini ne session mana kar diya. Model ya key jaancho."
                            401, 403 -> "API key nahi chali. Sahi key daalo."
                            429 -> "Gemini ki limit khatm ho gayi hai, thodi der baad koshish karo."
                            else -> "Gemini se jud nahi paya. Internet jaancho."
                        }
                    )
                }
            })
        }

        private fun failed(reason: String) {
            if (stopped) return
            val beforeSetup = !setupDone
            // Setup se pehle atka toh agla model try karo (purane model band ho sakte hain)
            if (beforeSetup && modelIndex + 1 < models.size) {
                modelIndex++
                LiveState.say("Ek model nahi chala, dusra try kar raha hoon…")
                connect()
                return
            }
            cb.onClosed(reason, beforeSetup)
        }

        private fun handle(text: String) {
            try {
                val msg = JSONObject(text)
                if (msg.has("setupComplete")) {
                    setupDone = true
                    cb.onSetupDone(currentModel)
                    return
                }
                // Tool call — pehla format
                msg.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
                    for (i in 0 until calls.length()) {
                        val c = calls.optJSONObject(i) ?: continue
                        cb.onToolCall(
                            c.optString("id").ifEmpty { null },
                            c.optString("name", "phone_action"),
                            c.optJSONObject("args") ?: JSONObject()
                        )
                    }
                }
                val sc = msg.optJSONObject("serverContent") ?: return
                if (sc.optBoolean("interrupted")) cb.onInterrupted()
                sc.optJSONObject("inputTranscription")?.optString("text")
                    ?.takeIf { it.isNotBlank() }?.let { cb.onUserText(it) }
                sc.optJSONObject("outputTranscription")?.optString("text")
                    ?.takeIf { it.isNotBlank() }?.let { cb.onModelText(it) }
                val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    part.optJSONObject("inlineData")?.optString("data")
                        ?.takeIf { it.isNotEmpty() }?.let {
                            try { cb.onAudio(Base64.decode(it, Base64.DEFAULT)) }
                            catch (t: Throwable) { /* kharab tukda chhodo */ }
                        }
                    part.optString("text").takeIf { it.isNotBlank() }
                        ?.let { cb.onModelText(it) }
                    // Tool call — dusra format
                    part.optJSONObject("functionCall")?.let { fc ->
                        cb.onToolCall(
                            fc.optString("id").ifEmpty { null },
                            fc.optString("name", "phone_action"),
                            fc.optJSONObject("args") ?: JSONObject()
                        )
                    }
                }
            } catch (t: Throwable) {
                /* ek kharab message se session mat girao */
            }
        }

        fun sendAudio(pcm: ByteArray, len: Int) {
            if (!setupDone) return
            try { ws?.send(audioMessage(pcm, len)) } catch (t: Throwable) { /* chup */ }
        }

        fun sendFrame(jpeg: ByteArray) {
            if (!setupDone) return
            try { ws?.send(videoMessage(jpeg)) } catch (t: Throwable) { /* chup */ }
        }

        fun sendText(text: String) {
            if (!setupDone) return
            try { ws?.send(textMessage(text)) } catch (t: Throwable) { /* chup */ }
        }

        fun sendToolResult(id: String?, name: String, result: String) {
            try { ws?.send(toolResponse(id, name, result)) } catch (t: Throwable) { /* chup */ }
        }

        fun stop() {
            stopped = true
            try { ws?.close(1000, "band") } catch (t: Throwable) { /* chup */ }
            ws = null
            setupDone = false
        }
    }

    // ---------- Text fallback: generateContent + screenshot + action JSON loop ----------
    private val TEXT_MODELS = listOf("gemini-flash-latest", "gemini-2.5-flash")

    /** Ek kadam: screenshot + kaam -> action JSON. Galti par null + wajah status me. */
    fun nextTextAction(apiKey: String, task: String, history: String, jpeg: ByteArray?): JSONObject? {
        val prompt = """
            ${systemPrompt()}
            Kaam: $task
            Ab tak kya hua: $history
            Screen ki tasveer dekh kar sirf EK agla action JSON me do, aur kuch nahi.
            Format: {"action":"tap","x":500,"y":500} ya {"action":"type","text":"..."}
            ya {"action":"scroll_down"} ya {"action":"back"} ya {"action":"done","text":"kya hua"}
            Coordinates 0-1000. Password/OTP/paisa wala kadam aaye toh done me bolo user khud kare.
        """.trimIndent()

        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (jpeg != null) {
            parts.put(JSONObject().put("inlineData", JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.2))
            .toString()

        for (model in TEXT_MODELS) {
            try {
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        if (resp.code == 401 || resp.code == 403) {
                            LiveState.say("API key nahi chali. Sahi key daalo.")
                            return null
                        }
                        if (resp.code == 429) {
                            LiveState.say("Gemini ki limit khatm hai, thodi der baad koshish karo.")
                            return null
                        }
                        return@use // agla model try karo
                    }
                    val text = JSONObject(raw)
                        .optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                        ?.optJSONObject(0)?.optString("text").orEmpty()
                    val start = text.indexOf('{')
                    val end = text.lastIndexOf('}')
                    if (start >= 0 && end > start) {
                        return JSONObject(text.substring(start, end + 1))
                    }
                }
            } catch (t: Throwable) {
                /* agla model */
            }
        }
        LiveState.say("Gemini se jawab nahi aaya. Internet aur key jaanch kar fir koshish karo.")
        return null
    }
}

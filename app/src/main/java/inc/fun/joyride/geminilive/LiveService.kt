package inc.`fun`.joyride.geminilive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Session ka ghar: mic (16kHz) + screen frames -> Gemini Live,
 * model ki awaaz (24kHz) speaker par, function call -> Accessibility action.
 */
class LiveService : Service(), GeminiLive.Callbacks {

    companion object {
        const val ACTION_START = "inc.fun.joyride.geminilive.START"
        const val ACTION_STOP = "inc.fun.joyride.geminilive.STOP"
        const val EXTRA_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        private const val CHANNEL = "joyride_live"
        private const val NOTIF_ID = 7101
        @Volatile var active: LiveService? = null
            private set
    }

    private val alive = AtomicBoolean(false)
    private var session: GeminiLive.Session? = null
    private var recorder: AudioRecord? = null
    private var track: AudioTrack? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val workers = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastFrameAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_STOP -> { stopAll("Session band kar diya."); return START_NOT_STICKY }
                else -> {
                    val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
                    @Suppress("DEPRECATION")
                    val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                        intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                    else intent?.getParcelableExtra(EXTRA_DATA)
                    startSession(code, data)
                }
            }
        } catch (t: Throwable) {
            LiveState.say("Session shuru nahi ho paya. App khol kar fir Start dabao.")
            stopAll(null)
        }
        return START_NOT_STICKY
    }

    private fun startSession(resultCode: Int, data: Intent?) {
        if (alive.get()) return
        val key = KeyVault.loadKey(this)
        if (key.isNullOrBlank()) {
            LiveState.say("Pehle Gemini API key daalo, fir Start dabao.")
            stopSelf()
            return
        }
        if (ControlsService.instance == null) {
            LiveState.say("Pehle Accessibility me Joyride Live Controls on karo.")
            stopSelf()
            return
        }
        startForegroundWithNotif()
        active = this
        alive.set(true)
        LiveState.running = true

        // Screen capture (MediaProjection) — data na ho toh sirf awaaz chalegi
        try {
            if (data != null && resultCode != 0) {
                val mgr = getSystemService(MediaProjectionManager::class.java)
                projection = mgr?.getMediaProjection(resultCode, data)
                projection?.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        LiveState.say("Screen share band ho gaya, sirf awaaz chal rahi hai.")
                    }
                }, main)
                setupCapture()
            } else {
                LiveState.say("Screen share ki anumati nahi mili, sirf awaaz se baat hogi.")
            }
        } catch (t: Throwable) {
            LiveState.say("Screen share shuru nahi hua, sirf awaaz se baat hogi.")
        }

        startSpeaker()
        val chosen = KeyVault.model(this)
        val models = (listOf(chosen) + KeyVault.MODEL_FALLBACKS).distinct()
        session = GeminiLive.Session(key, models, this).also { it.start() }
        LiveState.say("Gemini Live se jud raha hoon…")
        startMic()
        startFramePump()
    }

    private fun startForegroundWithNotif() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Joyride Live", NotificationManager.IMPORTANCE_LOW)
            )
            val stopIntent = PendingIntent.getService(
                this, 1,
                Intent(this, LiveService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openIntent = PendingIntent.getActivity(
                this, 2, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif: Notification = Notification.Builder(this, CHANNEL)
                .setContentTitle("Joyride Live chal raha hai")
                .setContentText("Mic aur screen Gemini ko ja rahe hain. Band karne ke liye Stop dabao.")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openIntent)
                .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIF_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (t: Throwable) {
            /* notification na bane toh bhi session chalao */
            try { startForeground(NOTIF_ID, Notification.Builder(this, CHANNEL)
                .setContentTitle("Joyride Live")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).build())
            } catch (t2: Throwable) { /* chup */ }
        }
    }

    private fun setupCapture() {
        val proj = projection ?: return
        val dm = resources.displayMetrics
        val scale = 720f / dm.widthPixels.coerceAtLeast(1)
        val w = 720
        val h = (dm.heightPixels * scale).toInt().coerceIn(320, 1920)
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = proj.createVirtualDisplay(
            "JoyrideLive", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, main
        )
    }

    private fun startFramePump() {
        workers.execute {
            while (alive.get()) {
                try {
                    val now = System.currentTimeMillis()
                    val reader = imageReader
                    if (reader != null && session?.setupDone == true && now - lastFrameAt >= 1400) {
                        val image = reader.acquireLatestImage()
                        if (image != null) {
                            try {
                                val plane = image.planes[0]
                                val pixelStride = plane.pixelStride
                                val rowStride = plane.rowStride
                                val rowPadding = rowStride - pixelStride * image.width
                                val bmp = Bitmap.createBitmap(
                                    image.width + rowPadding / pixelStride,
                                    image.height, Bitmap.Config.ARGB_8888
                                )
                                bmp.copyPixelsFromBuffer(plane.buffer)
                                val cropped = if (rowPadding == 0) bmp else
                                    Bitmap.createBitmap(bmp, 0, 0, image.width, image.height)
                                val jpeg = GeminiLive.bitmapToJpeg(cropped, 720)
                                if (cropped !== bmp) cropped.recycle()
                                bmp.recycle()
                                if (jpeg != null) {
                                    session?.sendFrame(jpeg)
                                    lastFrameAt = now
                                }
                            } catch (t: Throwable) { /* ek frame gaya, koi baat nahi */ }
                            finally { try { image.close() } catch (t: Throwable) {} }
                        }
                    }
                    Thread.sleep(250)
                } catch (t: Throwable) {
                    try { Thread.sleep(500) } catch (t2: Throwable) { /* chup */ }
                }
            }
        }
    }

    private fun startMic() {
        workers.execute {
            var rec: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                @Suppress("MissingPermission")
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, 6400)
                )
                recorder = rec
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    LiveState.say("Mic nahi khula. Mic ki anumati jaancho.")
                    return@execute
                }
                rec.startRecording()
                val buf = ByteArray(3200) // 100ms @16kHz mono 16-bit
                while (alive.get()) {
                    val n = try { rec.read(buf, 0, buf.size) } catch (t: Throwable) { -1 }
                    if (n > 0) session?.sendAudio(buf, n)
                    else Thread.sleep(30)
                }
            } catch (t: Throwable) {
                if (alive.get()) LiveState.say("Mic band ho gaya. Session band karke fir Start karo.")
            } finally {
                try { rec?.stop() } catch (t: Throwable) {}
                try { rec?.release() } catch (t: Throwable) {}
            }
        }
    }

    private fun startSpeaker() {
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 24000))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track?.play()
        } catch (t: Throwable) {
            LiveState.say("Speaker nahi khula, awaaz nahi aayegi. Volume jaancho.")
        }
    }

    // ---------- Gemini callbacks ----------
    override fun onSetupDone(model: String) {
        LiveState.say("Jud gaya ($model). Bolo, main sun raha hoon aur screen dekh raha hoon.")
        // Pehli screen turant bhejo taaki model ko haal pata ho
        lastFrameAt = 0
        try {
            session?.sendText("Session shuru ho gaya hai. User ko Hinglish me chhota sa hello bolo aur poochho kya karna hai.")
        } catch (t: Throwable) { /* chup */ }
    }

    override fun onAudio(pcm24k: ByteArray) {
        try { track?.write(pcm24k, 0, pcm24k.size) } catch (t: Throwable) { /* chup */ }
    }

    override fun onInterrupted() {
        try { track?.pause(); track?.flush(); track?.play() } catch (t: Throwable) { /* chup */ }
    }

    override fun onUserText(text: String) {
        LiveState.say("Tum: ${text.take(120)}")
    }

    override fun onModelText(text: String) {
        LiveState.say("Joy: ${text.take(160)}")
    }

    override fun onToolCall(id: String?, name: String, args: JSONObject) {
        workers.execute {
            val result = try {
                val controls = ControlsService.instance
                if (controls == null) {
                    "Controls band hain. User ko Accessibility me Joyride Live Controls on karne ko bolo."
                } else {
                    val action = args.optString("action", "?")
                    LiveState.say("Kar raha hoon: $action")
                    val r = controls.perform(args)
                    // Action ke baad nayi screen turant bhejo
                    lastFrameAt = 0
                    r
                }
            } catch (t: Throwable) {
                "Action nahi ho paya, fir koshish karo."
            }
            try { session?.sendToolResult(id, name, result) } catch (t: Throwable) { /* chup */ }
        }
    }

    override fun onClosed(reason: String, beforeSetup: Boolean) {
        if (!alive.get()) return
        val hint = if (beforeSetup)
            " Live nahi chala toh neeche text wala raasta try karo."
        else " Fir Start dabakar jud sakte ho."
        stopAll(reason + hint)
    }

    private fun stopAll(message: String?) {
        val wasAlive = alive.getAndSet(false)
        LiveState.running = false
        try { session?.stop() } catch (t: Throwable) {}
        session = null
        try { recorder?.stop() } catch (t: Throwable) {}
        try { track?.pause(); track?.flush(); track?.stop(); track?.release() } catch (t: Throwable) {}
        track = null
        try { virtualDisplay?.release() } catch (t: Throwable) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (t: Throwable) {}
        imageReader = null
        try { projection?.stop() } catch (t: Throwable) {}
        projection = null
        try { ControlsService.instance?.hidePill() } catch (t: Throwable) {}
        if (active === this) active = null
        if (message != null) LiveState.say(message)
        else if (wasAlive) LiveState.say("Session band hai.")
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (t: Throwable) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (alive.get()) stopAll(null)
        try { workers.shutdownNow() } catch (t: Throwable) {}
        super.onDestroy()
    }
}

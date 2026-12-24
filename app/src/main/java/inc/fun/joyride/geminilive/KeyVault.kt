package inc.`fun`.joyride.geminilive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API key sirf phone ke andar, AndroidKeyStore se band karke. Key kabhi APK/repo me nahi. */
object KeyVault {
    private const val ALIAS = "joyride_live_gemini_key"
    private const val PREFS = "joyride_live"
    private const val K_IV = "key_iv"
    private const val K_CT = "key_ct"
    private const val K_MODEL = "live_model"

    const val DEFAULT_MODEL = "gemini-4-live"
    val MODEL_FALLBACKS = listOf(
        "gemini-4-live",
        "gemini-3.1-flash-live-preview",
        "gemini-2.5-flash-native-audio-latest"
    )

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun saveKey(ctx: Context, key: String): Boolean = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(key.trim().toByteArray(Charsets.UTF_8))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(K_CT, Base64.encodeToString(ct, Base64.NO_WRAP))
            .apply()
        true
    } catch (t: Throwable) {
        false
    }

    fun loadKey(ctx: Context): String? {
        return try {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val iv = p.getString(K_IV, null) ?: return null
            val ct = p.getString(K_CT, null) ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP)), Charsets.UTF_8)
                .takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            null
        }
    }

    fun hasKey(ctx: Context): Boolean = loadKey(ctx) != null

    fun clearKey(ctx: Context) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(K_IV).remove(K_CT).apply()
        } catch (t: Throwable) { /* chup */ }
    }

    fun model(ctx: Context): String = try {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(K_MODEL, null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
    } catch (t: Throwable) {
        DEFAULT_MODEL
    }

    fun saveModel(ctx: Context, model: String) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_MODEL, model.trim()).apply()
        } catch (t: Throwable) { /* chup */ }
    }
}

/** App bhar ka haal — activity aur service dono yahi se padhte/likhte hain. */
object LiveState {
    @Volatile var status: String = "Band hai. Pehle Gemini API key daalo, fir Start dabao."
    @Volatile var running: Boolean = false
    @Volatile var listener: ((String) -> Unit)? = null
    private val lines = ArrayDeque<String>()

    fun say(msg: String) {
        status = msg
        synchronized(lines) {
            lines.addLast(msg)
            while (lines.size > 30) lines.removeFirst()
        }
        try { listener?.invoke(msg) } catch (t: Throwable) { /* chup */ }
        try { ControlsService.instance?.showPill(msg) } catch (t: Throwable) { /* chup */ }
    }

    fun log(): String = synchronized(lines) { lines.joinToString("\n") }
}

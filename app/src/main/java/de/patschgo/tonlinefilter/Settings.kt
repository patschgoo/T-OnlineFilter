package de.patschgo.tonlinefilter

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** App settings. The password is encrypted with a key held in the Android Keystore. */
class Settings(context: Context) {

    private val appContext: Context = context.applicationContext

    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var email: String
        get() = prefs.getString(KEY_EMAIL, "") ?: ""
        set(v) = prefs.edit().putString(KEY_EMAIL, v.trim()).apply()

    var blockedText: String
        get() = prefs.getString(KEY_BLOCKED, DEFAULT_BLOCKED) ?: DEFAULT_BLOCKED
        set(v) = prefs.edit().putString(KEY_BLOCKED, v).apply()

    var allowedText: String
        get() = prefs.getString(KEY_ALLOWED, "") ?: ""
        set(v) = prefs.edit().putString(KEY_ALLOWED, v).apply()

    var spamFolder: String
        get() = prefs.getString(KEY_SPAM_FOLDER, "") ?: ""
        set(v) = prefs.edit().putString(KEY_SPAM_FOLDER, v.trim()).apply()

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_ENABLED, v).apply()

    var status: String
        get() = prefs.getString(KEY_STATUS, "Not run yet.") ?: ""
        private set(v) = prefs.edit().putString(KEY_STATUS, v).apply()

    var shortStatus: String
        get() = prefs.getString(KEY_SHORT_STATUS, "Not run yet") ?: ""
        private set(v) = prefs.edit().putString(KEY_SHORT_STATUS, v).apply()

    /** Records the result of a check (long text for the app, short text for small widgets). */
    fun report(full: String, short: String) {
        shortStatus = short
        status = full
        FilterWidget.updateAll(appContext)
    }

    var log: String
        get() = prefs.getString(KEY_LOG, "") ?: ""
        set(v) = prefs.edit().putString(KEY_LOG, v).apply()

    fun rules(): SenderRules =
        SenderRules(SenderRules.parseList(blockedText), SenderRules.parseList(allowedText))

    fun hasPassword(): Boolean = prefs.contains(KEY_PASSWORD)

    fun setPassword(plain: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val blob = cipher.iv + encrypted
        prefs.edit().putString(KEY_PASSWORD, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun getPassword(): String? {
        val stored = prefs.getString(KEY_PASSWORD, null) ?: return null
        return try {
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, IV_LENGTH)
            val data = blob.copyOfRange(IV_LENGTH, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** Adds lines to the top of the activity log, keeping the newest [MAX_LOG_LINES]. */
    fun appendLog(lines: List<String>) {
        if (lines.isEmpty()) return
        val combined = (lines.reversed() + log.lines().filter { it.isNotBlank() }).take(MAX_LOG_LINES)
        log = combined.joinToString("\n")
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS = "settings"
        const val KEY_EMAIL = "email"
        const val KEY_PASSWORD = "password_enc"
        const val KEY_BLOCKED = "blocked"
        const val KEY_ALLOWED = "allowed"
        const val KEY_SPAM_FOLDER = "spam_folder"
        const val KEY_ENABLED = "enabled"
        const val KEY_STATUS = "status"
        const val KEY_SHORT_STATUS = "short_status"
        const val KEY_LOG = "log"
        const val DEFAULT_BLOCKED = "t-online.de\nhotmail.com"
        const val MAX_LOG_LINES = 50

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "imap_password_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
    }
}

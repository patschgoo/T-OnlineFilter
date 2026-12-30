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

    /** Minutes between automatic checks; 0 means off. */
    var intervalMinutes: Int
        get() = when {
            prefs.contains(KEY_INTERVAL) -> prefs.getInt(KEY_INTERVAL, 15)
            !prefs.getBoolean(KEY_ENABLED, true) -> 0 // setting from older versions
            else -> 15
        }
        set(v) = prefs.edit().putInt(KEY_INTERVAL, v).apply()

    /** Number of mails moved since [totalSince]. */
    val totalMoved: Long get() = prefs.getLong(KEY_TOTAL, 0L)

    /** When counting started (epoch millis), 0 if nothing counted yet. */
    val totalSince: Long get() = prefs.getLong(KEY_TOTAL_SINCE, 0L)

    fun addToTotal(count: Int) {
        if (count <= 0) return
        synchronized(LOCK) { addToTotalLocked(count) }
    }

    private fun addToTotalLocked(count: Int) {
        val editor = prefs.edit().putLong(KEY_TOTAL, totalMoved + count)
        if (totalSince == 0L) editor.putLong(KEY_TOTAL_SINCE, System.currentTimeMillis())
        editor.apply()
    }

    fun resetTotal() {
        prefs.edit().remove(KEY_TOTAL).remove(KEY_TOTAL_SINCE).apply()
    }

    /** Older entries that were cleared from the moved list, newest first. */
    var history: String
        get() = prefs.getString(KEY_HISTORY, "") ?: ""
        private set(v) = prefs.edit().putString(KEY_HISTORY, v).apply()

    fun clearHistory() {
        history = ""
    }

    /** Moves the current list of moved mails into [history] and empties it. */
    fun clearLog() {
        synchronized(LOCK) {
            val current = log.lines().filter { it.isNotBlank() }
            if (current.isNotEmpty()) {
                val old = history.lines().filter { it.isNotBlank() }
                history = (current + old).take(MAX_HISTORY_LINES).joinToString("\n")
            }
            log = ""
        }
        FilterWidget.updateAll(appContext)
    }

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

    /** What the last check saw in the inbox and spam folder; kept in its own file because it is large. */
    var trackerState: TrackerState?
        get() = TrackerState.parse(trackerPrefs.getString(KEY_TRACKER, null))
        set(v) = trackerPrefs.edit().putString(KEY_TRACKER, v?.serialise()).apply()

    private val trackerPrefs: SharedPreferences
        get() = appContext.getSharedPreferences(TRACKER_PREFS, Context.MODE_PRIVATE)

    /** Updates the block list and questions after the user moved mails into or out of spam. */
    fun learn(changes: MoveTracker.Changes): Learner.Result = synchronized(LOCK) {
        val declined = prefs.getStringSet(KEY_DECLINED, emptySet()).orEmpty()
        val result = Learner.learn(
            rules(), email, declined,
            changes.movedToSpam, changes.maybeMovedToSpam, changes.movedOutOfSpam,
        )
        if (result.addDomains.isNotEmpty()) {
            blockedText = (SenderRules.parseList(blockedText) + result.addDomains).joinToString("\n")
        }
        if (result.questions.isNotEmpty()) {
            saveQuestions(result.questions.fold(openQuestions(), Question::add))
        }
        result
    }

    /** Questions that still need an answer. */
    fun openQuestions(): List<Question> {
        val rules = rules()
        return Question.parse(prefs.getString(KEY_QUESTIONS, "") ?: "").filter { it.stillOpen(rules) }
    }

    private fun saveQuestions(list: List<Question>) =
        prefs.edit().putString(KEY_QUESTIONS, Question.serialise(list)).apply()

    enum class Answer { DISMISS, BLOCK, UNBLOCK, ALLOW_SENDERS }

    /** Carries out the user's [answer] to the question with this [id]; does nothing if it is gone. */
    fun answer(id: String, answer: Answer) {
        synchronized(LOCK) {
            val open = openQuestions()
            val q = open.firstOrNull { it.id == id } ?: return
            val blocked = SenderRules.parseList(blockedText)
            when (answer) {
                Answer.BLOCK -> blockedText = (blocked + q.domain).joinToString("\n")
                Answer.UNBLOCK ->
                    blockedText = (blocked - SenderRules.entriesBlocking(blocked, q.domain).toSet()).joinToString("\n")
                Answer.ALLOW_SENDERS ->
                    allowedText = (SenderRules.parseList(allowedText) + q.senders).distinct().joinToString("\n")
                Answer.DISMISS -> if (q.kind == Question.Kind.BLOCK) {
                    val declined = prefs.getStringSet(KEY_DECLINED, emptySet()).orEmpty()
                    prefs.edit().putStringSet(KEY_DECLINED, declined + q.domain).apply()
                }
            }
            saveQuestions(open.filterNot { it.id == id })
        }
    }

    fun rules(): SenderRules =
        SenderRules(SenderRules.parseList(blockedText), SenderRules.parseList(allowedText))

    fun hasPassword(): Boolean = prefs.contains(KEY_PASSWORD)

    /** True if a password is stored but can no longer be decrypted (e.g. the phone's key store was reset). */
    fun passwordUnreadable(): Boolean = hasPassword() && getPassword() == null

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
        synchronized(LOCK) {
            val combined = (lines.reversed() + log.lines().filter { it.isNotBlank() }).take(MAX_LOG_LINES)
            log = combined.joinToString("\n")
        }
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
        /** Guards read-modify-write updates of the log and counters across threads. */
        private val LOCK = Any()
        const val PREFS = "settings"
        const val KEY_EMAIL = "email"
        const val KEY_PASSWORD = "password_enc"
        const val KEY_BLOCKED = "blocked"
        const val KEY_ALLOWED = "allowed"
        const val KEY_SPAM_FOLDER = "spam_folder"
        const val KEY_ENABLED = "enabled"
        const val KEY_INTERVAL = "interval_minutes"
        const val KEY_TOTAL = "total_moved"
        const val KEY_HISTORY = "history"
        const val MAX_HISTORY_LINES = 2000
        const val KEY_TOTAL_SINCE = "total_since"

        /** Choices offered in the app: minutes to label. 0 = off. */
        val INTERVALS = listOf(
            0 to "Off",
            15 to "Every 15 minutes",
            30 to "Every 30 minutes",
            60 to "Every hour",
            180 to "Every 3 hours",
            360 to "Every 6 hours",
            1440 to "Once a day",
        )
        const val KEY_STATUS = "status"
        const val KEY_SHORT_STATUS = "short_status"
        const val KEY_LOG = "log"
        const val KEY_QUESTIONS = "questions"
        private const val KEY_DECLINED = "declined_domains"
        private const val TRACKER_PREFS = "tracker"
        private const val KEY_TRACKER = "state"
        const val DEFAULT_BLOCKED = "t-online.de\nhotmail.com"
        const val MAX_LOG_LINES = 50

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "imap_password_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
    }
}

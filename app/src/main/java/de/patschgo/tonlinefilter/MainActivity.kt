package de.patschgo.tonlinefilter

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import java.text.DateFormat
import java.util.Date
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var email: EditText
    private lateinit var password: EditText
    private lateinit var passwordState: TextView
    private lateinit var blocked: EditText
    private lateinit var allowed: EditText
    private lateinit var spamFolder: EditText
    private lateinit var interval: Spinner
    private lateinit var battery: Button
    private lateinit var status: TextView

    /** Ask about battery optimisation at most once each time the app is opened. */
    private var askedAboutBattery = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Settings.KEY_STATUS || key == Settings.KEY_LOG || key == Settings.KEY_TOTAL) {
            runOnUiThread { showStatus() }
        }
        if (key == Settings.KEY_BLOCKED || key == Settings.KEY_ALLOWED) runOnUiThread { syncLists() }
        if (key == Settings.KEY_QUESTIONS) runOnUiThread { showNextQuestion() }
    }

    /** The saved lists as last shown in the text fields, to notice changes made in the background. */
    private var shownBlocked = ""
    private var shownAllowed = ""

    private var askedAboutNotifications = false
    private var questionDialog: AlertDialog? = null

    /** Questions the user closed without answering; asked again the next time the app is opened. */
    private val postponed = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)
        askedAboutBattery = savedInstanceState?.getBoolean(STATE_ASKED_BATTERY) ?: false

        email = findViewById(R.id.email)
        password = findViewById(R.id.password)
        passwordState = findViewById(R.id.passwordState)
        blocked = findViewById(R.id.blocked)
        allowed = findViewById(R.id.allowed)
        spamFolder = findViewById(R.id.spamFolder)
        interval = findViewById(R.id.interval)
        interval.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, Settings.INTERVALS.map { it.second }
        )
        battery = findViewById(R.id.battery)
        status = findViewById(R.id.status)

        if (savedInstanceState == null) {
            email.setText(settings.email)
            blocked.setText(settings.blockedText)
            allowed.setText(settings.allowedText)
            shownBlocked = settings.blockedText
            shownAllowed = settings.allowedText
            spamFolder.setText(settings.spamFolder)
            val index = Settings.INTERVALS.indexOfFirst { it.first == settings.intervalMinutes }
            interval.setSelection(if (index >= 0) index else 1)
        } else {
            shownBlocked = savedInstanceState.getString(STATE_BLOCKED) ?: settings.blockedText
            shownAllowed = savedInstanceState.getString(STATE_ALLOWED) ?: settings.allowedText
            askedAboutNotifications = savedInstanceState.getBoolean(STATE_ASKED_NOTIFICATIONS)
        }

        findViewById<Button>(R.id.save).setOnClickListener {
            if (save()) Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.runNow).setOnClickListener {
            if (save()) {
                settings.report("Check requested, waiting for a connection…", "Waiting…")
                FilterWorker.runNow(this)
            }
        }
        battery.setOnClickListener { requestBatteryExemption() }
        findViewById<Button>(R.id.clearLog).setOnClickListener {
            settings.clearLog()
            showStatus()
        }
        findViewById<Button>(R.id.showHistory).setOnClickListener { showHistory() }
        findViewById<Button>(R.id.resetTotal).setOnClickListener {
            settings.resetTotal()
            showStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        settings.prefs.registerOnSharedPreferenceChangeListener(prefListener)
        passwordState.text = when {
            settings.passwordUnreadable() -> "The saved password can no longer be read. Please enter it again."
            settings.hasPassword() -> "A password is saved (encrypted)."
            else -> "No password saved yet."
        }
        updateBatteryButton()
        showStatus()
        syncLists()
        if (!askedAboutBattery && !isIgnoringBatteryOptimisation()) {
            askedAboutBattery = true
            requestBatteryExemption()
        } else if (!askedAboutNotifications && !Questions.canNotify(this)) {
            // Needed to ask about domains while the app is closed.
            askedAboutNotifications = true
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
        showNextQuestion()
    }

    /** Brings changes made in the background into the text fields, keeping unsaved edits. */
    private fun syncLists() {
        fun sync(field: EditText, shown: String, saved: String) {
            if (shown == saved) return
            val edited = SenderRules.parseList(field.text.toString())
            field.setText(
                SenderRules.merge(edited, SenderRules.parseList(shown), SenderRules.parseList(saved)).joinToString("\n")
            )
        }
        val savedBlocked = settings.blockedText
        val savedAllowed = settings.allowedText
        sync(blocked, shownBlocked, savedBlocked)
        sync(allowed, shownAllowed, savedAllowed)
        shownBlocked = savedBlocked
        shownAllowed = savedAllowed
    }

    /** Shows the open questions one after another. */
    private fun showNextQuestion() {
        if (questionDialog != null || isFinishing) return
        val q = settings.openQuestions().firstOrNull { it.id !in postponed } ?: return
        val builder = AlertDialog.Builder(this)
            .setTitle(Questions.title(q))
            .setMessage(Questions.text(this, q))
            .setOnCancelListener { postponed += q.id }
        Questions.choices(q).forEachIndexed { i, (label, answer) ->
            val onClick = { _: DialogInterface, _: Int -> Questions.answer(this, q.id, answer) }
            when (i) {
                0 -> builder.setPositiveButton(label, onClick)
                1 -> builder.setNegativeButton(label, onClick)
                else -> builder.setNeutralButton(label, onClick)
            }
        }
        questionDialog = builder.create().apply {
            setOnDismissListener {
                questionDialog = null
                showNextQuestion()
            }
            show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ASKED_BATTERY, askedAboutBattery)
        outState.putBoolean(STATE_ASKED_NOTIFICATIONS, askedAboutNotifications)
        outState.putString(STATE_BLOCKED, shownBlocked)
        outState.putString(STATE_ALLOWED, shownAllowed)
    }

    override fun onPause() {
        super.onPause()
        settings.prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        // Shown again in onResume; without the listener this does not count as an answer.
        questionDialog?.setOnDismissListener(null)
        questionDialog?.dismiss()
        questionDialog = null
    }

    private fun save(): Boolean {
        syncLists()
        val address = email.text.toString().trim()
        if (!address.contains('@')) {
            email.error = "Enter your full e-mail address"
            return false
        }
        val newPassword = password.text.toString()
        if (newPassword.isEmpty() && !settings.hasPassword()) {
            password.error = "Enter your E-Mail-Passwort"
            return false
        }
        val blockedEntries = SenderRules.parseList(blocked.text.toString())
        val invalid = SenderRules.invalidBlockedEntries(blockedEntries)
        if (invalid.isNotEmpty()) {
            blocked.error = "Not a domain like live.de (would be ignored or catch far too much): " +
                invalid.joinToString(", ")
            return false
        }
        if (newPassword.isNotEmpty()) {
            try {
                settings.setPassword(newPassword)
            } catch (e: Exception) {
                password.error = "Could not store the password securely on this phone (${e.javaClass.simpleName})"
                return false
            }
            password.setText("")
        }
        settings.email = address
        shownBlocked = blockedEntries.joinToString("\n")
        shownAllowed = SenderRules.parseList(allowed.text.toString()).joinToString("\n")
        settings.blockedText = shownBlocked
        settings.allowedText = shownAllowed
        settings.spamFolder = spamFolder.text.toString()
        settings.intervalMinutes = Settings.INTERVALS[interval.selectedItemPosition].first
        FilterWorker.schedule(this, settings.intervalMinutes)
        passwordState.text = "A password is saved (encrypted)."
        return true
    }

    private fun showStatus() {
        val log = settings.log
        status.text = buildString {
            append(settings.status)
            append("\n\nTotal moved: ${settings.totalMoved}")
            if (settings.totalSince > 0) {
                val since = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(settings.totalSince))
                append(" (since $since)")
            }
            if (log.isNotBlank()) {
                append("\n\nRecently moved:\n")
                append(log)
            }
        }
    }

    private fun showHistory() {
        val text = settings.history.ifBlank { "No cleared entries yet." }
        val view = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        AlertDialog.Builder(this)
            .setTitle("Cleared moved list")
            .setView(android.widget.ScrollView(this).apply { addView(view) })
            .setPositiveButton("Close", null)
            .setNegativeButton("Delete history") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Delete all cleared entries for good?")
                    .setPositiveButton("Delete") { _, _ -> settings.clearHistory() }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }

    private fun isIgnoringBatteryOptimisation(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun updateBatteryButton() {
        val ignoring = isIgnoringBatteryOptimisation()
        battery.text = if (ignoring) "Battery optimisation is off ✓" else "Turn off battery optimisation"
        battery.isEnabled = !ignoring
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        if (isIgnoringBatteryOptimisation()) return
        val direct = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName"))
        try {
            startActivity(direct)
        } catch (e: Exception) {
            // Some phones have neither screen; then there is nothing to show.
            runCatching { startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    companion object {
        private const val STATE_ASKED_BATTERY = "asked_battery"
        private const val STATE_ASKED_NOTIFICATIONS = "asked_notifications"
        private const val STATE_BLOCKED = "shown_blocked"
        private const val STATE_ALLOWED = "shown_allowed"
    }
}

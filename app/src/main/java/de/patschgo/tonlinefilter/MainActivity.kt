package de.patschgo.tonlinefilter

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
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
    private lateinit var enabled: CheckBox
    private lateinit var battery: Button
    private lateinit var status: TextView

    /** Ask about battery optimisation at most once each time the app is opened. */
    private var askedAboutBattery = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Settings.KEY_STATUS || key == Settings.KEY_LOG) runOnUiThread { showStatus() }
    }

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
        enabled = findViewById(R.id.enabled)
        battery = findViewById(R.id.battery)
        status = findViewById(R.id.status)

        if (savedInstanceState == null) {
            email.setText(settings.email)
            blocked.setText(settings.blockedText)
            allowed.setText(settings.allowedText)
            spamFolder.setText(settings.spamFolder)
            enabled.isChecked = settings.enabled
        }

        findViewById<Button>(R.id.save).setOnClickListener {
            if (save()) Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.runNow).setOnClickListener {
            if (save()) {
                settings.report("Checking…", "Checking…")
                FilterWorker.runNow(this)
            }
        }
        battery.setOnClickListener { requestBatteryExemption() }
    }

    override fun onResume() {
        super.onResume()
        settings.prefs.registerOnSharedPreferenceChangeListener(prefListener)
        passwordState.text = if (settings.hasPassword()) "A password is saved (encrypted)." else "No password saved yet."
        updateBatteryButton()
        showStatus()
        if (!askedAboutBattery && !isIgnoringBatteryOptimisation()) {
            askedAboutBattery = true
            requestBatteryExemption()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ASKED_BATTERY, askedAboutBattery)
    }

    override fun onPause() {
        super.onPause()
        settings.prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    private fun save(): Boolean {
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
        settings.email = address
        if (newPassword.isNotEmpty()) {
            settings.setPassword(newPassword)
            password.setText("")
        }
        settings.blockedText = SenderRules.parseList(blocked.text.toString()).joinToString("\n")
        settings.allowedText = SenderRules.parseList(allowed.text.toString()).joinToString("\n")
        settings.spamFolder = spamFolder.text.toString()
        settings.enabled = enabled.isChecked
        FilterWorker.schedule(this, settings.enabled)
        passwordState.text = "A password is saved (encrypted)."
        return true
    }

    private fun showStatus() {
        val log = settings.log
        status.text = buildString {
            append(settings.status)
            if (log.isNotBlank()) {
                append("\n\nRecently moved:\n")
                append(log)
            }
        }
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
            startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    companion object {
        private const val STATE_ASKED_BATTERY = "asked_battery"
    }
}

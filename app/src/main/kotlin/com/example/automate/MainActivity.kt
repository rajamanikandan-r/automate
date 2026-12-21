package com.example.automate

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import com.example.automate.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings: office WiFi and car Bluetooth (pick from lists) and Garmin key (one Save button),
 * the Online/Offline state of the Trinity service, and Pause / Restart.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        /** Set by the dashboard on first launch so the permission dialogs appear right away. */
        const val EXTRA_REQUEST_PERMISSIONS = "request_permissions"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var wifiManager: WifiManager
    private lateinit var bluetoothAdapter: BluetoothAdapter
    private var backupInfo: WorkInfo? = null

    /** Runs once the permission dialog is answered (granted or not). */
    private var afterPermissions: (() -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (!results.values.all { it }) {
            Toast.makeText(this, "Some permissions denied: Trinity will show Offline", Toast.LENGTH_LONG).show()
        }
        val action = afterPermissions
        afterPermissions = null
        // Permissions may have just been granted: fill the lists.
        populateWifiDropdown()
        populateBluetoothDropdown()
        action?.invoke()
        refreshStatus()
    }

    private val poll = object : Runnable {
        override fun run() {
            refreshStatus()
            binding.tvServiceStatus.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        wifiManager = applicationContext.getSystemService(WifiManager::class.java)
        bluetoothAdapter = getSystemService(BluetoothManager::class.java).adapter

        populateWifiDropdown()
        populateBluetoothDropdown()
        binding.btnRefreshWifi.setOnClickListener { populateWifiDropdown(triggerScan = true) }

        binding.etGarminKey.setText(Prefs.getGarminApiKey(this))

        binding.btnSave.setOnClickListener { save() }

        binding.btnPause.setOnClickListener {
            ServiceControl.pause(this)
            Toast.makeText(this, "Trinity paused", Toast.LENGTH_SHORT).show()
            refreshStatus()
        }

        binding.btnRestart.setOnClickListener {
            withPermissions {
                ServiceControl.restart(this)
                Toast.makeText(this, "Trinity restarted", Toast.LENGTH_SHORT).show()
                requestOverlayPermissionIfNeeded()
                refreshStatus()
            }
        }

        BackupScheduler.workInfos(this).observe(this, Observer { infos ->
            backupInfo = infos.firstOrNull()
            refreshStatus()
        })

        binding.tvLogPath.text = "Log file: ${WorkTimer.logFilePath(this)}"

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_REQUEST_PERMISSIONS, false)) {
            withPermissions {
                ServiceControl.ensureStarted(this)
                requestOverlayPermissionIfNeeded()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.tvServiceStatus.post(poll)
    }

    override fun onPause() {
        super.onPause()
        binding.tvServiceStatus.removeCallbacks(poll)
    }

    // ── Save ─────────────────────────────────────────────────────────────────

    /** Saves WiFi, Bluetooth and Garmin key together, then applies them. */
    private fun save() {
        val key = binding.etGarminKey.text.toString().trim()
        // Placeholder entries like "(no networks visible)" start with "(": keep the old value then.
        val ssid = binding.spinnerWifi.selectedItem?.toString().orEmpty()
        val bt = binding.spinnerBluetooth.selectedItem?.toString().orEmpty()
        if (ssid.isNotEmpty() && !ssid.startsWith("(")) Prefs.setWifiSsid(this, ssid)
        if (bt.isNotEmpty() && !bt.startsWith("(")) Prefs.setBtDeviceName(this, bt)
        Prefs.setGarminApiKey(this, key)
        if (key.isEmpty()) GarminScheduler.cancel(this)

        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        withPermissions {
            ServiceControl.ensureStarted(this)   // no-op while paused
            AutomationService.refreshNotification(this)
            requestOverlayPermissionIfNeeded()
        }
        refreshStatus()
    }

    // ── Status ───────────────────────────────────────────────────────────────

    private fun refreshStatus() {
        val problems = ServiceHealth.problems(this)
        val online = problems.isEmpty()
        binding.tvServiceStatus.text = if (online) "● ONLINE" else "○ OFFLINE"
        binding.tvServiceStatus.setTextColor(
            ContextCompat.getColor(this, if (online) R.color.matrix_green else R.color.status_red)
        )
        binding.tvProblems.text = problems.joinToString("\n") { "• $it" }

        val db = BackupDb.get(this)
        val failed = db.count(BackupDb.FAILED)
        val failedText = if (failed > 0) "  ($failed failed)" else ""
        binding.tvBackupStatus.text =
            "Backup: ${BackupScheduler.describe(backupInfo)}  ${db.count(BackupDb.UPLOADED)} / ${db.total} uploaded$failedText"
        binding.tvBackupError.text = db.lastError?.let { "last error: $it" }.orEmpty()

        val last = Prefs.getGarminLastSync(this)
        binding.tvGarminStatus.text = if (last.isEmpty()) {
            "Garmin: never synced"
        } else {
            val ms = last.substringBefore('|').toLongOrNull() ?: 0L
            val whenText = SimpleDateFormat("EEE d MMM HH:mm", Locale.US).format(Date(ms))
            "Garmin: last run $whenText, ${last.substringAfter('|')}"
        }
    }

    // ── WiFi and Bluetooth lists ─────────────────────────────────────────────

    /**
     * Fills the WiFi spinner from visible networks (needs location permission).
     * The saved network is always listed, even when out of range.
     */
    private fun populateWifiDropdown(triggerScan: Boolean = false) {
        if (!ServiceHealth.has(this, Manifest.permission.ACCESS_FINE_LOCATION)) {
            setSpinnerItems(binding.spinnerWifi, listOf("(location permission required to scan)"))
            return
        }
        if (triggerScan) wifiManager.startScan()

        val saved = Prefs.getWifiSsid(this)
        val networks = (wifiManager.scanResults
            .mapNotNull { it.SSID.trim('"').takeIf { s -> s.isNotBlank() } } + listOfNotNull(saved.takeIf { it.isNotBlank() }))
            .distinct()
            .sorted()

        if (networks.isEmpty()) {
            setSpinnerItems(binding.spinnerWifi, listOf("(no networks visible, tap Scan)"))
            return
        }
        setSpinnerItems(binding.spinnerWifi, networks)
        val idx = networks.indexOf(saved)
        if (idx >= 0) binding.spinnerWifi.setSelection(idx)
    }

    /** Fills the Bluetooth spinner from paired devices (needs Bluetooth permission). */
    private fun populateBluetoothDropdown() {
        if (!ServiceHealth.has(this, Manifest.permission.BLUETOOTH_CONNECT)) {
            setSpinnerItems(binding.spinnerBluetooth, listOf("(Bluetooth permission required)"))
            return
        }
        val devices = bluetoothAdapter.bondedDevices
            ?.mapNotNull { it.name?.takeIf { n -> n.isNotBlank() } }
            ?.sorted()
            ?: emptyList()

        if (devices.isEmpty()) {
            setSpinnerItems(binding.spinnerBluetooth, listOf("(no paired devices found)"))
            return
        }
        setSpinnerItems(binding.spinnerBluetooth, devices)
        val idx = devices.indexOfFirst { it.equals(Prefs.getBtDeviceName(this), ignoreCase = true) }
        if (idx >= 0) binding.spinnerBluetooth.setSelection(idx)
    }

    private fun setSpinnerItems(spinner: android.widget.Spinner, items: List<String>) {
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    // ── Permissions ──────────────────────────────────────────────────────────

    /** Asks for any missing permissions, then runs [action] (also if some were denied). */
    private fun withPermissions(action: () -> Unit) {
        val needed = ServiceHealth.missingPermissions(this)
        if (needed.isEmpty()) {
            action()
        } else {
            afterPermissions = action
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    /**
     * "Display over other apps" lets the service launch OpenTracks while the
     * app is in the background (Android blocks background activity starts otherwise).
     */
    private fun requestOverlayPermissionIfNeeded() {
        if (Settings.canDrawOverlays(this)) return
        Toast.makeText(this, "Allow \"Display over other apps\" so OpenTracks can start in the background", Toast.LENGTH_LONG).show()
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }
}

package com.example.automate

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.automate.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var wifiManager: WifiManager
    private lateinit var bluetoothAdapter: BluetoothAdapter

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (!results.values.all { it }) {
            Toast.makeText(this, "Some permissions denied — service may not work correctly", Toast.LENGTH_LONG).show()
        }
        // Repopulate now that permissions are (hopefully) granted
        populateWifiDropdown()
        populateBluetoothDropdown()
        startService()
    }

    private val backupPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasPermission(Manifest.permission.READ_MEDIA_IMAGES) &&
            hasPermission(Manifest.permission.READ_MEDIA_VIDEO)
        ) {
            BackupScheduler.start(this)
            Toast.makeText(this, "Backup started (waits for Wi-Fi)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(
                this,
                "Allow access to all photos and videos to back up",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshBackupStatus()
    }

    private var backupInfo: WorkInfo? = null
    private val backupPoll = object : Runnable {
        override fun run() {
            refreshBackupStatus()
            binding.tvBackupStatus.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        wifiManager = applicationContext.getSystemService(WifiManager::class.java)
        bluetoothAdapter = getSystemService(BluetoothManager::class.java).adapter

        populateWifiDropdown()
        populateBluetoothDropdown()

        binding.btnRefreshWifi.setOnClickListener {
            populateWifiDropdown(triggerScan = true)
        }

        binding.btnSave.setOnClickListener {
            val ssid = binding.spinnerWifi.selectedItem?.toString().orEmpty()
            val bt   = binding.spinnerBluetooth.selectedItem?.toString().orEmpty()
            // Don't save the placeholder strings
            if (!ssid.startsWith("(") && !bt.startsWith("(")) {
                Prefs.setWifiSsid(this, ssid)
                Prefs.setBtDeviceName(this, bt)
                Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Select a valid network and device first", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnStartService.setOnClickListener { requestPermissionsAndStart() }

        binding.btnStopService.setOnClickListener {
            AutomationService.stop(this)
            Toast.makeText(this, "Service stopped", Toast.LENGTH_SHORT).show()
            updateServiceStatusDelayed()
        }

        binding.btnStartBackup.setOnClickListener { requestBackupPermissionsAndStart() }
        binding.btnPauseBackup.setOnClickListener {
            BackupScheduler.pause(this)
            Toast.makeText(this, "Backup paused", Toast.LENGTH_SHORT).show()
        }
        BackupScheduler.workInfos(this).observe(this, Observer { infos ->
            backupInfo = infos.firstOrNull()
            refreshBackupStatus()
        })

        binding.tvLogPath.text = "Log file: ${WorkTimer.logFilePath(this)}"
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatus()
        binding.tvBackupStatus.post(backupPoll)
    }

    override fun onPause() {
        super.onPause()
        binding.tvBackupStatus.removeCallbacks(backupPoll)
    }

    private fun refreshBackupStatus() {
        val db = BackupDb.get(this)
        val uploaded = db.count(BackupDb.UPLOADED)
        val failed = db.count(BackupDb.FAILED)
        val state = BackupScheduler.describe(backupInfo)
        val failedText = if (failed > 0) "  ($failed failed)" else ""
        binding.tvBackupStatus.text = "$state\n$uploaded / ${db.total} uploaded$failedText"
        binding.tvBackupError.text = db.lastError?.let { "last error: $it" }.orEmpty()
    }

    private fun requestBackupPermissionsAndStart() {
        val needed = buildList {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { !hasPermission(it) }
        if (needed.isEmpty()) {
            BackupScheduler.start(this)
            Toast.makeText(this, "Backup started (waits for Wi-Fi)", Toast.LENGTH_SHORT).show()
            refreshBackupStatus()
        } else {
            backupPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    /**
     * Shows whether the service is running. Start/stop take a moment to reach
     * onCreate/onDestroy, so the status is re-checked shortly after a tap.
     */
    private fun updateServiceStatus() {
        val running = AutomationService.isRunning
        binding.tvServiceStatus.text = if (running) "● SERVICE RUNNING" else "○ SERVICE STOPPED"
        binding.tvServiceStatus.setTextColor(
            ContextCompat.getColor(this, if (running) R.color.matrix_green else R.color.status_red)
        )
    }

    private fun updateServiceStatusDelayed() {
        binding.tvServiceStatus.postDelayed({ updateServiceStatus() }, 500)
    }

    // ── WiFi ─────────────────────────────────────────────────────────────────

    /**
     * Populates the WiFi spinner from a scan of currently visible networks.
     * Requires ACCESS_FINE_LOCATION (Android 10+).
     * [triggerScan] fires a fresh scan; results arrive asynchronously but
     * getScanResults() still returns the last cached set immediately, which
     * is good enough for setup purposes.
     */
    private fun populateWifiDropdown(triggerScan: Boolean = false) {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            setWifiSpinnerItems(listOf("(location permission required to scan)"))
            return
        }

        if (triggerScan) wifiManager.startScan()

        val networks = wifiManager.scanResults
            .mapNotNull { it.SSID.trim('"').takeIf { s -> s.isNotBlank() } }
            .distinct()
            .sorted()

        if (networks.isEmpty()) {
            setWifiSpinnerItems(listOf("(no networks visible — tap Scan)"))
            return
        }

        setWifiSpinnerItems(networks)

        // Restore saved selection
        val saved = Prefs.getWifiSsid(this)
        if (saved.isNotBlank()) {
            val idx = networks.indexOf(saved)
            if (idx >= 0) binding.spinnerWifi.setSelection(idx)
        }
    }

    private fun setWifiSpinnerItems(items: List<String>) {
        binding.spinnerWifi.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            items,
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    // ── Bluetooth ─────────────────────────────────────────────────────────────

    /**
     * Populates the Bluetooth spinner from bonded (paired) devices.
     * getBondedDevices() covers all devices the phone has ever paired with.
     * Requires BLUETOOTH_CONNECT on Android 12+.
     */
    private fun populateBluetoothDropdown() {
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            setBluetoothSpinnerItems(listOf("(Bluetooth permission required)"))
            return
        }

        val devices = bluetoothAdapter.bondedDevices
            ?.mapNotNull { it.name?.takeIf { n -> n.isNotBlank() } }
            ?.sorted()
            ?: emptyList()

        if (devices.isEmpty()) {
            setBluetoothSpinnerItems(listOf("(no paired devices found)"))
            return
        }

        setBluetoothSpinnerItems(devices)

        // Restore saved selection
        val saved = Prefs.getBtDeviceName(this)
        if (saved.isNotBlank()) {
            val idx = devices.indexOfFirst { it.equals(saved, ignoreCase = true) }
            if (idx >= 0) binding.spinnerBluetooth.setSelection(idx)
        }
    }

    private fun setBluetoothSpinnerItems(items: List<String>) {
        binding.spinnerBluetooth.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            items,
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    // ── Permissions & service ─────────────────────────────────────────────────

    private fun requestPermissionsAndStart() {
        val needed = buildList {
            if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION))
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT))
                add(Manifest.permission.BLUETOOTH_CONNECT)
            if (!hasPermission(Manifest.permission.READ_MEDIA_IMAGES))
                add(Manifest.permission.READ_MEDIA_IMAGES)
            if (!hasPermission(Manifest.permission.POST_NOTIFICATIONS))
                add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isEmpty()) startService() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun startService() {
        AutomationService.start(this)
        Toast.makeText(this, "Service started", Toast.LENGTH_SHORT).show()
        updateServiceStatusDelayed()
        requestOverlayPermissionIfNeeded()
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

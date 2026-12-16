package com.example.automate

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.automate.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            startService()
        } else {
            Toast.makeText(this, "Some permissions denied — service may not function correctly", Toast.LENGTH_LONG).show()
            startService() // start anyway; features needing denied permissions will simply not fire
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Populate saved settings
        binding.editSsid.setText(Prefs.getWifiSsid(this))
        binding.editBtDevice.setText(Prefs.getBtDeviceName(this))

        binding.btnSave.setOnClickListener {
            Prefs.setWifiSsid(this, binding.editSsid.text.toString().trim())
            Prefs.setBtDeviceName(this, binding.editBtDevice.text.toString().trim())
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        }

        binding.btnStartService.setOnClickListener {
            requestPermissionsAndStart()
        }

        binding.btnStopService.setOnClickListener {
            AutomationService.stop(this)
            Toast.makeText(this, "Service stopped", Toast.LENGTH_SHORT).show()
        }

        binding.tvLogPath.text = "Log file: ${WorkTimer.logFilePath(this)}"
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()

        // Fine location is required to read WiFi SSID on Android 10+
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION))
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)

        // Bluetooth permissions (Android 12+ splits SCAN/CONNECT from legacy BLUETOOTH)
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT))
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)

        // Read external storage / media images (Android 13+ uses READ_MEDIA_IMAGES)
        if (!hasPermission(Manifest.permission.READ_MEDIA_IMAGES))
            needed.add(Manifest.permission.READ_MEDIA_IMAGES)

        // POST_NOTIFICATIONS required on Android 13+
        if (!hasPermission(Manifest.permission.POST_NOTIFICATIONS))
            needed.add(Manifest.permission.POST_NOTIFICATIONS)

        if (needed.isEmpty()) {
            startService()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun startService() {
        AutomationService.start(this)
        Toast.makeText(this, "Service started", Toast.LENGTH_SHORT).show()
    }
}

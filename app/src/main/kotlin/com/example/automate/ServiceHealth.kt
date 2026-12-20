package com.example.automate

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Decides whether Trinity is Online or Offline.
 *
 * Online means every part works: the service is running, WiFi and Bluetooth are
 * configured and permitted, media backup is on and has no failed files, and the
 * Garmin key is set and the last sync did not fail. If any check fails the service
 * is Offline and [problems] lists why.
 */
object ServiceHealth {

    /** Needed before the service can start at all (foreground service types). */
    private val START_PERMISSIONS = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.BLUETOOTH_CONNECT,
    )

    private val MEDIA_PERMISSIONS = listOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
    )

    /** Everything the settings screen asks for. */
    val PERMISSIONS_TO_REQUEST = START_PERMISSIONS + MEDIA_PERMISSIONS + listOf(
        Manifest.permission.ACCESS_MEDIA_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    fun has(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun canStartService(context: Context) = START_PERMISSIONS.all { has(context, it) }

    fun hasMediaPermissions(context: Context) = MEDIA_PERMISSIONS.all { has(context, it) }

    fun missingPermissions(context: Context) = PERMISSIONS_TO_REQUEST.filter { !has(context, it) }

    /** Empty list means Online. */
    fun problems(context: Context): List<String> {
        if (Prefs.isPaused(context)) return listOf("Paused")

        val out = mutableListOf<String>()
        if (!AutomationService.isRunning) out += "Service is not running"

        // WiFi
        if (Prefs.getWifiSsid(context).isBlank()) out += "Office WiFi name not set"
        if (!has(context, Manifest.permission.ACCESS_FINE_LOCATION)) out += "Location permission missing (WiFi)"

        // Bluetooth
        if (Prefs.getBtDeviceName(context).isBlank()) out += "Car Bluetooth name not set"
        if (!has(context, Manifest.permission.BLUETOOTH_CONNECT)) out += "Bluetooth permission missing"
        if (!Settings.canDrawOverlays(context)) out += "\"Display over other apps\" not allowed (OpenTracks)"

        // Media backup
        if (!hasMediaPermissions(context)) {
            out += "Photos and videos permission missing"
        } else {
            val db = BackupDb.get(context)
            if (!db.autoBackup) out += "Media backup is not running"
            val failed = db.count(BackupDb.FAILED)
            if (failed > 0) out += "$failed file(s) failed to back up"
        }

        // Garmin
        if (Prefs.getGarminApiKey(context).isBlank()) {
            out += "Garmin key not set"
        } else if (Prefs.getGarminLastSync(context).substringAfter('|').startsWith("ERROR")) {
            out += "Garmin sync failing"
        }
        return out
    }
}

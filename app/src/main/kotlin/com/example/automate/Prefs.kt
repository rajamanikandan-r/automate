package com.example.automate

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "automate_prefs"
    private const val KEY_WIFI_SSID = "wifi_ssid"
    private const val KEY_BT_DEVICE = "bt_device_name"
    private const val KEY_PAUSED = "service_paused"
    private const val KEY_GARMIN_API_KEY = "garmin_api_key"
    private const val KEY_GARMIN_LAST_SYNC = "garmin_last_sync"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getWifiSsid(context: Context): String =
        prefs(context).getString(KEY_WIFI_SSID, "") ?: ""

    fun setWifiSsid(context: Context, ssid: String) =
        prefs(context).edit().putString(KEY_WIFI_SSID, ssid).apply()

    fun getBtDeviceName(context: Context): String =
        prefs(context).getString(KEY_BT_DEVICE, "") ?: ""

    fun setBtDeviceName(context: Context, name: String) =
        prefs(context).edit().putString(KEY_BT_DEVICE, name).apply()

    /** True after the user taps Pause. Auto-start (boot, reinstall, app launch) respects it until Restart. */
    fun isPaused(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PAUSED, false)

    fun setPaused(context: Context, paused: Boolean) =
        prefs(context).edit().putBoolean(KEY_PAUSED, paused).apply()

    fun getGarminApiKey(context: Context): String =
        prefs(context).getString(KEY_GARMIN_API_KEY, "") ?: ""

    fun setGarminApiKey(context: Context, key: String) =
        prefs(context).edit().putString(KEY_GARMIN_API_KEY, key).apply()

    /** "<epoch ms>|<message>" written by GarminSyncWorker, or empty if it never ran. */
    fun getGarminLastSync(context: Context): String =
        prefs(context).getString(KEY_GARMIN_LAST_SYNC, "") ?: ""

    fun setGarminLastSync(context: Context, value: String) =
        prefs(context).edit().putString(KEY_GARMIN_LAST_SYNC, value).apply()
}

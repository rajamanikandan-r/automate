package com.example.automate

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "automate_prefs"
    private const val KEY_WIFI_SSID = "wifi_ssid"
    private const val KEY_BT_DEVICE = "bt_device_name"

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
}

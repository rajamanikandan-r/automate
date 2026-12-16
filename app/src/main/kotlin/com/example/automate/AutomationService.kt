package com.example.automate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat

class AutomationService : Service() {

    companion object {
        private const val TAG = "AutomationService"
        private const val CHANNEL_ID = "automate_fg"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            val intent = Intent(context, AutomationService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AutomationService::class.java))
        }
    }

    // ── Background thread for ContentObserver callbacks ──────────────────────
    private lateinit var observerThread: HandlerThread
    private lateinit var observerHandler: Handler

    // ── WiFi ──────────────────────────────────────────────────────────────────
    private lateinit var connectivityManager: ConnectivityManager
    private val wifiNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            // We get the SSID from TransportInfo on Android 10+. The cleaner way
            // is to query WifiManager after confirming connectivity.
            val wifiInfo = caps.transportInfo as? android.net.wifi.WifiInfo ?: return
            val ssid = wifiInfo.ssid.trim('"') // Android returns SSID quoted: "MyNetwork"
            val targetSsid = Prefs.getWifiSsid(this@AutomationService)
            if (ssid == targetSsid && !WorkTimer.isRunning) {
                Log.i(TAG, "Connected to office WiFi ($ssid) — starting work timer")
                WorkTimer.start()
                updateNotification()
            }
        }

        override fun onLost(network: Network) {
            if (WorkTimer.isRunning) {
                val minutes = WorkTimer.stop(this@AutomationService)
                Log.i(TAG, "Lost office WiFi — stopped work timer ($minutes min)")
                updateNotification()
            }
        }
    }

    // ── Bluetooth ─────────────────────────────────────────────────────────────
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            FileLogger.log(context, TAG, "BT broadcast received: $action")

            val device: BluetoothDevice? =
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

            if (device == null) {
                FileLogger.log(context, TAG, "BT broadcast: no device in intent extras")
                return
            }

            // device.name requires BLUETOOTH_CONNECT permission on API 31+
            val deviceName = try {
                device.name ?: "(null name)"
            } catch (e: SecurityException) {
                FileLogger.log(context, TAG, "BT broadcast: SecurityException reading device.name — BLUETOOTH_CONNECT permission missing")
                return
            }

            val targetName = Prefs.getBtDeviceName(context)
            FileLogger.log(context, TAG, "BT broadcast: device='$deviceName' target='$targetName'")

            if (targetName.isBlank()) {
                FileLogger.log(context, TAG, "BT broadcast: no target device configured in settings — ignoring")
                return
            }

            if (!deviceName.equals(targetName, ignoreCase = true)) {
                FileLogger.log(context, TAG, "BT broadcast: device '$deviceName' does not match target '$targetName' — ignoring")
                return
            }

            when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    FileLogger.log(context, TAG, "BT connected to car '$deviceName' — starting OpenTracks")
                    OpenTracksController.startRecording(context)
                    updateNotification()
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    FileLogger.log(context, TAG, "BT disconnected from car '$deviceName' — stopping OpenTracks")
                    OpenTracksController.stopRecording(context)
                    updateNotification()
                }
            }
        }
    }

    // ── Media ─────────────────────────────────────────────────────────────────
    private lateinit var mediaObserver: MediaObserver

    // ─────────────────────────────────────────────────────────────────────────
    // Lifecycle
    // ─────────────────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        // Start as a foreground service immediately.
        startForeground(NOTIFICATION_ID, buildNotification())

        // Background thread for the ContentObserver.
        observerThread = HandlerThread("MediaObserverThread").also { it.start() }
        observerHandler = Handler(observerThread.looper)

        setupWifiMonitor()
        setupBluetoothMonitor()
        setupMediaObserver()

        FileLogger.log(this, TAG, "AutomationService started")
        Log.i(TAG, "AutomationService started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY // restart automatically if killed

    override fun onDestroy() {
        super.onDestroy()
        teardownWifiMonitor()
        teardownBluetoothMonitor()
        teardownMediaObserver()
        observerThread.quitSafely()
        Log.i(TAG, "AutomationService stopped")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ─────────────────────────────────────────────────────────────────────────
    // WiFi monitoring — NetworkCallback registers for WiFi transport and reads
    // the SSID from WifiInfo (requires ACCESS_FINE_LOCATION + ACCESS_WIFI_STATE,
    // or ACCESS_NETWORK_STATE on API 31+ with nearby-wifi-devices permission).
    // ─────────────────────────────────────────────────────────────────────────

    private fun setupWifiMonitor() {
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        connectivityManager.registerNetworkCallback(request, wifiNetworkCallback)
    }

    private fun teardownWifiMonitor() {
        try {
            connectivityManager.unregisterNetworkCallback(wifiNetworkCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering wifi callback", e)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Bluetooth monitoring
    // ─────────────────────────────────────────────────────────────────────────

    private fun setupBluetoothMonitor() {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(bluetoothReceiver, filter)
    }

    private fun teardownBluetoothMonitor() {
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering bluetooth receiver", e)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Media observer
    // ─────────────────────────────────────────────────────────────────────────

    private fun setupMediaObserver() {
        mediaObserver = MediaObserver(this, observerHandler)
        contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            /* notifyForDescendants = */ true,
            mediaObserver,
        )
    }

    private fun teardownMediaObserver() {
        contentResolver.unregisterContentObserver(mediaObserver)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Notification
    // ─────────────────────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Automate",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Background automation service"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val workStatus = if (WorkTimer.isRunning)
            "Working — ${WorkTimer.elapsedMinutes()} min elapsed"
        else
            "Not working"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Automate")
            .setContentText(workStatus)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }
}

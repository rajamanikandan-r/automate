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
import android.content.pm.ServiceInfo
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AutomationService : Service() {

    companion object {
        private const val TAG = "AutomationService"
        private const val CHANNEL_ID = "automate_fg"
        private const val NOTIFICATION_ID = 1

        /** True while the service is alive (same process, so a plain flag is accurate). */
        @Volatile var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, AutomationService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AutomationService::class.java))
        }

        private const val ACTION_REFRESH = "com.example.automate.REFRESH_NOTIFICATION"
        private const val REFRESH_INTERVAL_MS = 5 * 60_000L

        /** Re-evaluates Online/Offline and redraws the notification (no-op if not running). */
        fun refreshNotification(context: Context) {
            if (!isRunning) return
            context.startService(Intent(context, AutomationService::class.java).setAction(ACTION_REFRESH))
        }
    }

    // ── Background thread for ContentObserver callbacks ──────────────────────
    private lateinit var observerThread: HandlerThread
    private lateinit var observerHandler: Handler

    // Coroutine Scope for safe background tasks
    private val serviceScope = CoroutineScope(Dispatchers.Default)

    // ── WiFi ──────────────────────────────────────────────────────────────────
    private lateinit var connectivityManager: ConnectivityManager
    // FLAG_INCLUDE_LOCATION_INFO is required on Android 12+: without it the
    // SSID in WifiInfo is redacted ("<unknown ssid>") and never matches.
    @Volatile private var officeNetwork: Network? = null

    private val wifiNetworkCallback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val wifiInfo = caps.transportInfo as? android.net.wifi.WifiInfo
            if (wifiInfo == null) {
                FileLogger.log(this@AutomationService, TAG, "WiFi caps changed: no WifiInfo")
                return
            }
            val ssid = wifiInfo.ssid.trim('"') // Android returns SSID quoted: "MyNetwork"
            val targetSsid = Prefs.getWifiSsid(this@AutomationService)
            FileLogger.log(this@AutomationService, TAG, "WiFi caps changed: ssid='$ssid' target='$targetSsid'")
            serviceScope.launch {
                if (targetSsid.isNotBlank() && ssid == targetSsid) {
                    officeNetwork = network
                    if (!WorkTimer.isRunning) {
                        FileLogger.log(this@AutomationService, TAG, "Connected to office WiFi ($ssid) — starting work timer")
                        WorkTimer.start()
                        updateNotification()
                    }
                }
            }
        }

        override fun onLost(network: Network) {
            FileLogger.log(this@AutomationService, TAG, "WiFi lost (office=${network == officeNetwork})")
            if (network != officeNetwork) return
            officeNetwork = null
            serviceScope.launch {
                if (WorkTimer.isRunning) {
                    val minutes = WorkTimer.stop(this@AutomationService)
                    FileLogger.log(this@AutomationService, TAG, "Lost office WiFi — stopped work timer ($minutes min)")
                    updateNotification()
                }
            }
        }
    }

    // ── Bluetooth ─────────────────────────────────────────────────────────────
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            serviceScope.launch {
                val action = intent.action ?: return@launch
                FileLogger.log(context, TAG, "BT broadcast received: $action")

                val device: BluetoothDevice? =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

                if (device == null) {
                    Log.e(TAG, "BT broadcast: no device in intent extras")
                    return@launch
                }

                // device.name requires BLUETOOTH_CONNECT permission on API 31+
                val deviceName = try {
                    device.name ?: "(null name)"
                } catch (e: SecurityException) {
                    Log.e(TAG, "BT broadcast: SecurityException reading device.name", e)
                    return@launch
                }

                val targetName = Prefs.getBtDeviceName(context)
                FileLogger.log(context, TAG, "BT broadcast: device='$deviceName' target='$targetName'")

                if (targetName.isBlank() || !deviceName.equals(targetName, ignoreCase = true)) {
                    Log.d(TAG, "BT broadcast: device '$deviceName' does not match target '$targetName' — ignoring")
                    return@launch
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
    }

    // ── Media ─────────────────────────────────────────────────────────────────
    private lateinit var mediaObserver: MediaObserver

    // ─────────────────────────────────────────────────────────────────────────
    // Lifecycle
    // ─────────────────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()

        // Start as a foreground service immediately.
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )

        // Background thread for the ContentObserver.
        observerThread = HandlerThread("MediaObserverThread").also { it.start() }
        observerHandler = Handler(observerThread.looper)

        setupWifiMonitor()
        setupBluetoothMonitor()
        setupMediaObserver()
        scheduleStatusRefresh()

        FileLogger.log(this, TAG, "AutomationService started")
        Log.i(TAG, "AutomationService started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH) updateNotification()
        return START_STICKY // restart automatically if killed
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        observerHandler.removeCallbacksAndMessages(null)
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
        contentResolver.registerContentObserver(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            /* notifyForDescendants = */ true,
            mediaObserver,
        )
        // Start backup (also picks up anything taken while the service was not running)
        // and make sure the daily Garmin sync is scheduled.
        ServiceControl.applyJobs(this, retryFailed = true)
    }

    /** Re-check Online/Offline now and then, so a revoked permission or failed sync shows up. */
    private fun scheduleStatusRefresh() {
        observerHandler.postDelayed({
            updateNotification()
            scheduleStatusRefresh()
        }, REFRESH_INTERVAL_MS)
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
            "Trinity",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Background automation service"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, DashboardActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val workStatus = if (WorkTimer.isRunning)
            "Working — ${WorkTimer.elapsedMinutes()} min elapsed"
        else
            "Not working"

        val problems = ServiceHealth.problems(this)
        val statusText = when {
            problems.isEmpty() -> workStatus
            problems.size == 1 -> problems[0]
            else -> "${problems[0]} (+${problems.size - 1} more)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (problems.isEmpty()) "Online" else "Offline")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_stat_trinity)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }
}
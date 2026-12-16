package com.tuananh.quickdrop.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tuananh.quickdrop.MainActivity
import com.tuananh.quickdrop.R

class LanServerService : Service() {

    private var server: LanHttpServer? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        TransferStore.currentIp = NetworkUtils.getLocalLanIp()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (server == null) {
            try {
                server = LanHttpServer(applicationContext, TransferStore.PORT).also { it.start() }
                TransferStore.isServerRunning = true
                TransferStore.liveStatusText = "Đang phát tại ${TransferStore.serverUrl(false)}"
                registerMdns()
                TransferStore.notifyChanged()
            } catch (e: Exception) {
                TransferStore.isServerRunning = false
                TransferStore.liveStatusText = "Lỗi mở cổng ${TransferStore.PORT}: ${e.message}"
                TransferStore.notifyChanged()
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterMdns()
        server?.stop()
        server = null
        TransferStore.isServerRunning = false
        TransferStore.liveStatusText = "Server đã dừng"
        TransferStore.notifyChanged()
        super.onDestroy()
    }

    private fun registerMdns() {
        try {
            val info = NsdServiceInfo().apply {
                serviceName = "QuickDrop-${Build.MODEL}"
                serviceType = "_http._tcp."
                port = TransferStore.PORT
            }
            val mgr = getSystemService(Context.NSD_SERVICE) as NsdManager
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(s: NsdServiceInfo) {}
                override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) {}
                override fun onServiceUnregistered(s: NsdServiceInfo) {}
                override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) {}
            }
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdManager = mgr
            nsdListener = listener
        } catch (_: Exception) {
        }
    }

    private fun unregisterMdns() {
        try {
            nsdListener?.let { nsdManager?.unregisterService(it) }
        } catch (_: Exception) {
        }
        nsdListener = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "QuickDrop LAN Server",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, LanServerService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pinPart = if (TransferStore.pinRequired) " • PIN: ${TransferStore.sessionPin}" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_drop)
            .setContentTitle("QuickDrop đang chạy")
            .setContentText("${TransferStore.serverUrl(false)}$pinPart")
            .setContentIntent(openPi)
            .addAction(0, "Dừng Server", stopPi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "quickdrop_lan_server"
        private const val NOTIF_ID = 4080
        const val ACTION_STOP = "com.tuananh.quickdrop.STOP"
    }
}

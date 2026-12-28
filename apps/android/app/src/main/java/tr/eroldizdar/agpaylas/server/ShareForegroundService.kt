package tr.eroldizdar.agpaylas.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import tr.eroldizdar.agpaylas.R
import tr.eroldizdar.agpaylas.data.SettingsStore
import tr.eroldizdar.agpaylas.discovery.DiscoveryManager
import tr.eroldizdar.agpaylas.ui.MainActivity

class ShareForegroundService : Service() {
    companion object {
        const val ACTION_STOP = "tr.eroldizdar.agpaylas.STOP"
        const val CHANNEL_ID = "agpaylas_share"
        const val NOTIF_ID = 1001
        @Volatile var isRunning = false
    }

    private var server: LanHttpServer? = null
    private var discovery: DiscoveryManager? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val store = SettingsStore(this)
        val ip = DiscoveryManager.localIpv4()
        startForeground(NOTIF_ID, buildNotification("http://$ip:${store.httpPort}"))

        if (server == null) {
            val dm = DiscoveryManager(this, store) {}
            val srv = LanHttpServer(store.httpPort, store, dm) {}
            try {
                srv.start()
                server = srv
                discovery = dm
                dm.start(listen = false) // MainActivity owns UDP :45454 listener to avoid port collision
                isRunning = true
            } catch (_: Exception) {
                isRunning = false
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        try { discovery?.stop() } catch (_: Exception) {}
        try { server?.stop() } catch (_: Exception) {}
        discovery = null
        server = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            nm?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(url: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, ShareForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(url)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.stop_sharing), stopIntent)
            .setOngoing(true)
            .build()
    }
}

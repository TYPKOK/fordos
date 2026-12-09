package nl.fordos.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * FORDOS Mesh Test Mode: zichtbare voorgronddienst (type connectedDevice) zodat Android de
 * Bluetooth-uitwisseling op de achtergrond toestaat. De gebruiker zet dit bewust aan en uit.
 */
class MeshService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rt = (application as FordosApp).runtime
        if (intent?.action == ACTION_STOP) {
            rt.transport.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "FORDOS Mesh Test Mode", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("FORDOS Mesh Test Mode actief")
            .setContentText("Dit apparaat wisselt testberichten uit via Bluetooth.")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, notification)
        rt.transport.start()
        return START_STICKY
    }

    override fun onDestroy() {
        (application as FordosApp).runtime.transport.stop()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "mesh"
        const val ACTION_STOP = "nl.fordos.STOP"

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, MeshService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, MeshService::class.java).setAction(ACTION_STOP))
    }
}

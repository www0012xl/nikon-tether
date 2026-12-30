package com.tether.d7100.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tether.d7100.MainActivity
import com.tether.d7100.R
import com.tether.d7100.TetherApp
import com.tether.d7100.util.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Keeps batch transfers alive while the app is in the background. */
class TransferService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collecting = false
    private lateinit var repo: CameraRepository

    override fun onCreate() {
        super.onCreate()
        repo = (application as TetherApp).repository
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = repo.transfers.value
        // The system contract requires startForeground() after every startForegroundService(),
        // even if the queue already drained before this callback ran.
        startForegroundCompat(buildNotification(current))
        if (current.none { it.isActive }) {
            stopForegroundSTOP()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!collecting) {
            collecting = true
            scope.launch {
                repo.transfers.collect { list ->
                    if (list.none { it.isActive }) {
                        stopForegroundSTOP()
                        stopSelf()
                    } else {
                        runCatching {
                            NotificationManagerCompat.from(this@TransferService)
                                .notify(NOTIF_ID, buildNotification(list))
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(n: Notification) {
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun stopForegroundSTOP() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "文件传输", NotificationManager.IMPORTANCE_LOW).apply {
            description = "从相机传输文件到手机时的进度通知"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(list: List<TransferItem>): Notification {
        val active = list.filter { it.isActive }
        val running = list.firstOrNull { it.state == TransferState.RUNNING } ?: active.firstOrNull()
        val done = list.count { it.state == TransferState.DONE }
        val pct = running?.let { (it.progress * 100).toInt().coerceIn(0, 100) } ?: 0
        val text = when {
            running == null -> "等待中…"
            running.state == TransferState.QUEUED -> "等待传输 · ${running.filename}"
            else -> "${running.filename} · $pct% · ${Fmt.speed(running.speedBps)}"
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_transfer)
            .setContentTitle("正在从相机传输")
            .setContentText(text)
            .setSubText("队列 ${active.size} 项 · 已完成 $done 项")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, pct, running == null || running.state == TransferState.QUEUED)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "transfer"
        private const val NOTIF_ID = 1001
    }
}

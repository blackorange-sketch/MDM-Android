package dev.blackorange.mdm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** Keeps the process (and so the downloads) alive while something is running. */
class DownloadService : Service() {
    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(
            ID,
            notification(getString(R.string.notif_starting)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (!running) {
            running = true
            thread(name = "mdm-service") {
                while (running) {
                    val items = Native.list().orEmpty()
                    Guard.tick(this, items)
                    notifyDone(manager, items)
                    val active = items.filter { it.active }
                    if (active.isEmpty() && !Guard.holding()) break
                    if (active.isEmpty()) {
                        Thread.sleep(2000)
                        continue
                    }
                    val speed = active.sumOf { it.speed }
                    manager.notify(
                        ID,
                        notification(getString(R.string.notif_active, active.size, formatSize(speed))),
                    )
                    Thread.sleep(2000)
                }
                running = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    /** One notification for every download that has just finished. */
    private fun notifyDone(manager: NotificationManager, items: List<Item>) {
        manager.createNotificationChannel(
            NotificationChannel(DONE, getString(R.string.notif_done_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val finished = items.filter { it.finished }
        if (!primed) {
            primed = true
            announced.addAll(finished.map { it.id })
            return
        }
        for (item in finished) {
            if (!announced.add(item.id)) continue
            val open = PendingIntent.getActivity(
                this, item.id.hashCode(), Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
            manager.notify(
                1000 + (item.id.hashCode() and 0xffff),
                NotificationCompat.Builder(this, DONE)
                    .setSmallIcon(R.drawable.ic_check_circle)
                    .setContentTitle(item.name)
                    .setContentText(getString(R.string.notif_done, formatSize(item.total)))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("MDM")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val ID = 1
        private const val DONE = "done"
        private val announced = HashSet<String>()
        private var primed = false

        fun start(context: Context) {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }
    }
}

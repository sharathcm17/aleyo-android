package app.aleyo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/** Keeps downloads going while Aleyo is not on screen, and shows them in a notification. */
class DownloadService : Service() {
    private val downloads get() = (application as AleyoApp).browser.downloads
    private val clock = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!update()) return
            clock.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        running = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        // Without this the phone dozes off in the middle of a file.
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aleyo:downloads").apply { acquire(6 * 3600_000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (intent?.action == PAUSE) downloads.pauseAll()
        clock.removeCallbacks(tick)
        clock.post(tick)
        return START_NOT_STICKY
    }

    /** Android allows about six hours a day of this. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        clock.removeCallbacks(tick)
        lock?.takeIf { it.isHeld }?.release()
        running = null
        super.onDestroy()
    }

    private fun update(): Boolean {
        if (!downloads.busy) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return false
        }
        getSystemService(NotificationManager::class.java).notify(1, notification())
        return true
    }

    private fun notification(): Notification {
        val busy = downloads.list.filter { it.busy }
        val known = busy.filter { it.total > 0 }
        val part = if (known.isEmpty() || known.size < busy.size) null else (known.sumOf { it.received } * 100 / known.sumOf { it.total }).toInt()
        // Private names stay out of the notification, which others may see.
        val title = busy.singleOrNull()?.let { if (it.private) "Private download" else it.file.name } ?: "${busy.size} downloads"
        val speed = busy.sumOf { it.speed }
        val text = listOfNotNull(part?.let { "$it%" }, if (speed > 0) Downloads.size(speed) + "/s" else null).joinToString(" · ")
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(SHOW), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 0, Intent(this, DownloadService::class.java).setAction(PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.download)
            .setContentTitle(title)
            .setContentText(text.ifEmpty { "Downloading" })
            .setProgress(100, part ?: 0, part == null)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.download), "Pause", pause).build())
            .build()
    }

    companion object {
        const val SHOW = "app.aleyo.DOWNLOADS"
        private const val PAUSE = "app.aleyo.PAUSE"
        private const val CHANNEL = "downloads"
        private var running: DownloadService? = null

        /** Call after a tap, when something starts. */
        fun wake(context: Context) {
            runCatching { context.startForegroundService(Intent(context, DownloadService::class.java)) }
                .onFailure { android.util.Log.w("Aleyo", "downloads will stop with the app", it) }
        }

        fun refresh() {
            running?.let {
                it.clock.removeCallbacks(it.tick)
                it.clock.post(it.tick)
            }
        }
    }
}

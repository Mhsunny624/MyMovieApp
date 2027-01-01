package com.mymovieapp.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.mymovieapp.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Keeps the update download running when you switch to another app. */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val r = Updater.Release(
            intent.getLongExtra("code", 0), intent.getStringExtra("name").orEmpty(), intent.getStringExtra("url").orEmpty(),
            intent.getLongExtra("size", 0), ""
        )
        ensureChannel()
        val first = notif("Downloading update…", 0, 0, true)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NID, first)
        if (job?.isActive == true) return START_NOT_STICKY
        Updater.dl.value = Updater.Dl.Running(r, 0L, r.size, 0L)
        job = scope.launch {
            var lastNote = 0L
            try {
                val f = Updater.download(this@UpdateService, r) { d, t, v ->
                    Updater.dl.value = Updater.Dl.Running(r, d, t, v)
                    val now = System.currentTimeMillis()
                    if (now - lastNote > 1000) {
                        lastNote = now
                        val pct = if (t > 0) (d * 100 / t).toInt() else 0
                        nm().notify(NID, notif("Downloading update… $pct%", pct, 100, false))
                    }
                }
                Updater.dl.value = Updater.Dl.Done(f)
                stopForeground(STOP_FOREGROUND_REMOVE)
                nm().notify(NID + 1, doneNotif(f))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                Updater.dl.value = Updater.Dl.Err(e.message ?: "The download failed.")
                stopForeground(STOP_FOREGROUND_REMOVE)
            } finally { stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }

    private fun nm() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) nm().createNotificationChannel(NotificationChannel(CH, "App updates", NotificationManager.IMPORTANCE_LOW))
    }

    private fun open() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notif(text: String, progress: Int, max: Int, indeterminate: Boolean): Notification =
        NotificationCompat.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("MyMovieApp").setContentText(text)
            .setProgress(max, progress, indeterminate).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open()).build()

    private fun doneNotif(f: File): Notification {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("MyMovieApp update ready")
            .setContentText("Tap to install").setAutoCancel(true).setContentIntent(pi).build()
    }

    companion object {
        private const val CH = "update_download"
        private const val NID = 4201
        fun start(ctx: Context, r: Updater.Release) {
            val i = Intent(ctx, UpdateService::class.java).putExtra("code", r.code).putExtra("name", r.name).putExtra("url", r.apkUrl).putExtra("size", r.size)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }
    }
}

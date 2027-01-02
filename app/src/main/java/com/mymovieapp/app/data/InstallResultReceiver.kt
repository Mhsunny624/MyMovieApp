package com.mymovieapp.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import java.io.File

/** Hears back from the system installer. If Android still wants a tap, it opens the confirm screen (or shows a notification for it). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == ACTION_INSTALL_FILE) {            // tapped "Update ready" in the notification
            i.getStringExtra("path")?.let { Updater.install(ctx, File(it)) }
            return
        }
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        if (status == PackageInstaller.STATUS_SUCCESS) return
        // "aborted" is also how a phone's own blocker (Auto Blocker, Play Protect) says no; only a tap on Cancel is left alone
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED && msg.contains("User rejected", ignoreCase = true)) return
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // the session installer refused: say why, and hand over to the normal installer
            val why = msg
            android.widget.Toast.makeText(ctx, "Quick install failed (code $status${if (why.isNotBlank()) ": $why" else ""}). Opening the normal installer.", android.widget.Toast.LENGTH_LONG).show()
            Updater.lastDownloaded(ctx)?.let { try { Updater.viewInstall(ctx, it) } catch (_: Exception) {} }
            return
        }
        val confirm = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT))
            ?: return
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(confirm) } catch (_: Exception) {}
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("update_download", "App updates", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(ctx, 7, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(4203, NotificationCompat.Builder(ctx, "update_download").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("MyMovieApp update").setContentText("Tap to confirm the install").setAutoCancel(true).setContentIntent(pi).build())
    }

    companion object { const val ACTION_INSTALL_FILE = "com.mymovieapp.app.INSTALL_FILE" }
}

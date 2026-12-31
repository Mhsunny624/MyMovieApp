package com.mymovieapp.app.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.mymovieapp.app.MainActivity
import com.mymovieapp.app.R

/** Home-screen widget: shows what to continue and opens it with one tap. */
class MovieWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val sp = ctx.getSharedPreferences("widget", Context.MODE_PRIVATE)
        paint(ctx, mgr, ids, sp.getString("title", null), sp.getString("sub", null))
    }

    companion object {
        private fun paint(ctx: Context, mgr: AppWidgetManager, ids: IntArray, title: String?, sub: String?) {
            for (id in ids) {
                val v = RemoteViews(ctx.packageName, R.layout.widget_continue)
                v.setTextViewText(R.id.widget_title, title ?: "Open MyMovieApp")
                v.setTextViewText(R.id.widget_sub, sub ?: "")
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(if (title != null) "mymovieapp://continue/0" else "mymovieapp://random/0"), ctx, MainActivity::class.java)
                v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                mgr.updateAppWidget(id, v)
            }
        }

        fun publish(ctx: Context, title: String?, sub: String?) {
            try {
                val sp = ctx.getSharedPreferences("widget", Context.MODE_PRIVATE)
                if (sp.getString("title", null) == title && sp.getString("sub", null) == sub) return
                sp.edit().putString("title", title).putString("sub", sub).apply()
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, MovieWidget::class.java))
                if (ids.isNotEmpty()) paint(ctx, mgr, ids, title, sub)
            } catch (_: Throwable) {}
        }
    }
}

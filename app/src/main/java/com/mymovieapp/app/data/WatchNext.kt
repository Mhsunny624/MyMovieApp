package com.mymovieapp.app.data

import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram

/** Puts "continue watching" on the Google TV home screen's Watch Next row. Never throws: a TV without it simply skips it. */
object WatchNext {
    data class Item(val videoId: Long, val title: String, val poster: String, val posMs: Long, val durMs: Long, val lastWatched: Long)

    fun publish(ctx: Context, items: List<Item>) {
        try {
            val cr = ctx.contentResolver
            val old = ArrayList<Long>()
            cr.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, arrayOf(BaseColumns._ID), null, null, null)?.use { c ->
                while (c.moveToNext()) old.add(c.getLong(0))
            }
            old.forEach { cr.delete(TvContractCompat.buildWatchNextProgramUri(it), null, null) }
            items.forEach { it ->
                val b = WatchNextProgram.Builder()
                b.setType(TvContractCompat.WatchNextPrograms.TYPE_MOVIE)
                b.setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                b.setLastEngagementTimeUtcMillis(it.lastWatched)
                b.setTitle(it.title)
                b.setPosterArtUri(Uri.parse(it.poster))
                b.setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
                b.setLastPlaybackPositionMillis(it.posMs.toInt())
                b.setDurationMillis(it.durMs.toInt())
                b.setIntentUri(Uri.parse("mymovieapp://play/${it.videoId}"))
                b.setInternalProviderId(it.videoId.toString())
                cr.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, b.build().toContentValues())
            }
        } catch (_: Throwable) { }
    }
}

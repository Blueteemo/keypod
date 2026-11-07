package com.keypod

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.ctify.player.net.NetworkGate

/**
 * Episodes and films go through Android's downloader. It already does what "Wi-Fi only" needs:
 * waits for Wi-Fi, pauses if the phone falls back to mobile data, resumes, and survives KeyPod closing.
 */
object Downloading {
    fun request(url: String, title: String, description: String): DownloadManager.Request =
        DownloadManager.Request(Uri.parse(url))
            .setTitle(title).setDescription(description)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(!NetworkGate.wifiOnlyDownloads.value)
            .setAllowedOverRoaming(false)

    /** status and percent of one download, null if Android no longer knows it */
    fun status(ctx: Context, id: Long): Pair<Int, Int>? {
        if (id < 0) return null
        val dm = ctx.getSystemService(DownloadManager::class.java)
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return null
            val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return st to if (total > 0) (done * 100 / total).toInt() else 0
        }
        return null
    }

    /** What to show for a download that isn't finished: "Waiting for Wi-Fi", "Downloading 40%", "Failed". */
    fun label(ctx: Context, id: Long): String = when (val s = status(ctx, id)) {
        null -> "Removed"
        else -> describe(s.first, s.second, reason(ctx, id), NetworkGate.isMetered())
    }

    private fun reason(ctx: Context, id: Long): Int =
        ctx.getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)) else 0
        } ?: 0

    fun describe(status: Int, pct: Int, reason: Int, metered: Boolean): String = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Saved"
        DownloadManager.STATUS_FAILED -> "Failed"
        DownloadManager.STATUS_RUNNING -> "Downloading $pct%"
        DownloadManager.STATUS_PAUSED -> if (reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI || reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK && metered) "Waiting for Wi-Fi" else "Paused $pct%"
        else -> if (metered && NetworkGate.wifiOnlyDownloads.value) "Waiting for Wi-Fi" else "Waiting"
    }

    /** Everything KeyPod handed to the downloader, newest first: title, state, id. */
    fun all(ctx: Context): List<Triple<String, String, Long>> {
        val out = ArrayList<Triple<String, String, Long>>()
        val dm = ctx.getSystemService(DownloadManager::class.java)
        dm.query(DownloadManager.Query())?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                val title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)).orEmpty()
                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                // subtitle side files have no title worth showing
                if (title.isBlank() || title.endsWith(".srt")) continue
                out += Triple(title, describe(st, if (total > 0) (done * 100 / total).toInt() else 0, reason, NetworkGate.isMetered()), id)
            }
        }
        return out.sortedByDescending { it.third }
    }

    fun remove(ctx: Context, id: Long) { ctx.getSystemService(DownloadManager::class.java).remove(id) }
}

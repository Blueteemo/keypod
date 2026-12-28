package com.keypod

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup = KeyPod's database (library, playlists, likes, play counts, downloads list, sound) and its
 * settings files (keys, styles, podcast subscriptions, books), zipped into Download/KeyPod/Backup.
 */
object Backup {
    const val FOLDER = "Download/KeyPod-test/Backup/"

    /** the files a backup holds, relative to the app's data folder */
    private fun files(c: Context): List<File> {
        val data = File(c.applicationInfo.dataDir)
        val dbs = File(data, "databases").listFiles { f -> f.name.startsWith("ctify.db") }.orEmpty().toList()
        val prefs = File(data, "shared_prefs").listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList()
        return dbs + prefs
    }

    /** writes the zip; returns where it went */
    fun save(c: Context, app: com.ctify.player.CtifyApp): String {
        // fold the write-ahead log into the database file so the copy is whole
        runCatching { app.database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        val data = File(c.applicationInfo.dataDir)
        val name = "KeyPod-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".zip"
        val (out, where) = if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, FOLDER.trimEnd('/'))
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("Could not make the backup file")
            c.contentResolver.openOutputStream(uri)!! to FOLDER + name
        } else {
            // shortcut: Android 8-9 keep the backup in KeyPod's own folder (Download/ needs the storage permission there)
            val f = File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name)
            f.outputStream() to f.path
        }
        ZipOutputStream(out).use { z ->
            for (f in files(c)) { z.putNextEntry(ZipEntry(f.relativeTo(data).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        }
        return where
    }

    /** true for the entries a backup may put back: the database and settings files, nothing else */
    fun allowed(name: String) = !name.contains("..") && !name.startsWith("/") &&
        (Regex("databases/ctify\\.db(-wal|-shm|-journal)?").matches(name) || Regex("shared_prefs/[A-Za-z0-9_.\\-]+\\.xml").matches(name))

    /** Puts a backup's files back. KeyPod has to restart afterwards (the caller does that). */
    fun restore(c: Context, input: InputStream): Int {
        val data = File(c.applicationInfo.dataDir)
        // read it all first: a broken zip must not leave half the old files replaced
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { z -> while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory && allowed(e.name)) entries[e.name] = z.readBytes() } }
        require(entries.keys.any { it == "databases/ctify.db" }) { "This isn't a KeyPod backup" }
        File(data, "databases").listFiles { f -> f.name.startsWith("ctify.db-") }?.forEach { it.delete() }
        for ((n, bytes) in entries) File(data, n).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        return entries.size
    }

    fun restartApp(c: android.app.Activity) {
        val i = c.packageManager.getLaunchIntentForPackage(c.packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        // the system starts KeyPod again in a fresh process, which reads the restored files
        c.startActivity(i)
        Runtime.getRuntime().exit(0)
    }
}

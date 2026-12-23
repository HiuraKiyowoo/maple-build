package com.maple.app.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Rolling diagnostic log written automatically to Download/maple-debug.log (MediaStore on Android 10+,
 * no storage permission needed). Used to inspect stream-resolution and playback failures on a device.
 */
object DebugLog {
    private const val FILE_NAME = "maple-debug.log"
    private const val MAX_CHARS = 200_000
    private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val buffer = StringBuilder()
    private val lock = Any()
    private var dirty = false
    private var scheduled = false
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MapleDebugLog").apply { isDaemon = true }
    }

    @Volatile
    private var app: Context? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        app = appContext
        val version = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull().orEmpty()
        log(
            "app",
            "start v$version device=${Build.MANUFACTURER} ${Build.MODEL} android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT}",
        )
    }

    fun log(tag: String, message: String) {
        runCatching { Log.d("MapleDebug", "[$tag] $message") }
        synchronized(lock) {
            val line = "${format.format(Date())} [$tag] $message\n"
            buffer.append(line)
            if (buffer.length > MAX_CHARS) buffer.delete(0, buffer.length - MAX_CHARS)
            dirty = true
            if (scheduled) return
            scheduled = true
        }
        executor.execute {
            while (true) {
                val snapshot: String? = synchronized(lock) {
                    if (!dirty) {
                        scheduled = false
                        null
                    } else {
                        dirty = false
                        buffer.toString()
                    }
                }
                if (snapshot == null) return@execute
                flush(snapshot)
            }
        }
    }

    private fun flush(text: String) {
        val context = app ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) writeMediaStore(context, text) else writeFile(context, text)
        }.onFailure { Log.w("MapleDebug", "gagal menulis log: ${it.message}") }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeMediaStore(context: Context, text: String) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        var uri: Uri? = null
        resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf(FILE_NAME),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) uri = Uri.withAppendedPath(collection, cursor.getLong(0).toString())
        }
        var created = false
        if (uri == null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            uri = resolver.insert(collection, values)
            created = uri != null
        }
        val target = uri ?: error("MediaStore insert failed")
        resolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: error("openOutputStream failed")
        if (created) {
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(target, done, null, null)
        }
    }

    private fun writeFile(context: Context, text: String) {
        val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val publicFile = File(publicDir, FILE_NAME)
        val ok = runCatching {
            if (!publicDir.exists()) publicDir.mkdirs()
            publicFile.writeText(text)
        }.isSuccess
        if (!ok) {
            File(context.getExternalFilesDir(null) ?: context.filesDir, FILE_NAME).writeText(text)
        }
    }
}

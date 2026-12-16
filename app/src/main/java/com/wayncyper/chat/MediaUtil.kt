package com.wayncyper.chat

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

enum class Kind { IMAGE, VIDEO, AUDIO, APK, OTHER }

fun kindOf(name: String): Kind {
    val e = name.substringAfterLast('.', "").lowercase()
    return when {
        e in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif") -> Kind.IMAGE
        e in setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v") -> Kind.VIDEO
        e in setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr") -> Kind.AUDIO
        e == "apk" -> Kind.APK
        else -> Kind.OTHER
    }
}

fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

fun decodeScaled(path: String, max: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var s = 1
    while (o.outWidth / s > max || o.outHeight / s > max) s *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
}

fun videoThumb(path: String): Bitmap? = runCatching {
    val r = MediaMetadataRetriever()
    r.setDataSource(path)
    val b = r.getFrameAtTime(0)
    r.release()
    b
}.getOrNull()

fun fmtDur(ms: Int): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

fun sizeText(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    else -> "%.1f MB".format(b / 1048576.0)
}

fun dirSize(dir: File): Long {
    if (!dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
}

fun saveToDevice(c: Context, path: String, name: String): String? {
    return try {
        val mime = mimeOf(name)
        val (base, dir) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/WAYNCYPER")
        }
        val uri = c.contentResolver.insert(base, v) ?: return null
        c.contentResolver.openOutputStream(uri)?.use { o -> File(path).inputStream().use { it.copyTo(o) } }
        "$dir/WAYNCYPER"
    } catch (e: Exception) { null }
}

fun saveWithToast(c: Context, m: ChatMsg) {
    val p = m.path ?: return
    val loc = saveToDevice(c, p, m.fname)
    Toast.makeText(c, if (loc != null) "Saved to $loc" else "Could not save", Toast.LENGTH_SHORT).show()
}

fun openExternal(c: Context, path: String, name: String) {
    try {
        if (kindOf(name) == Kind.APK && Build.VERSION.SDK_INT >= 26 && !c.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(c, "Allow WAYNCYPER to install unknown apps first", Toast.LENGTH_LONG).show()
            c.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.fp", File(path))
        c.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(c, "No app can open this file", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(c, "Could not open file", Toast.LENGTH_SHORT).show()
    }
}

fun shareExternal(c: Context, path: String, name: String) {
    try {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.fp", File(path))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeOf(name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        c.startActivity(Intent.createChooser(send, "Share $name").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toast.makeText(c, "Could not share file", Toast.LENGTH_SHORT).show()
    }
}

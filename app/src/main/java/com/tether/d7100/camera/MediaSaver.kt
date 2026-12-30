package com.tether.d7100.camera

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.io.OutputStream

/**
 * Writes received files into the system media library (no storage permission needed on API 29+).
 * JPEG / NEF go to Pictures/Tether, movies to Movies/Tether, anything else to Download/Tether.
 */
object MediaSaver {

    class Target(
        val uri: Uri,
        val stream: OutputStream,
        val relativePath: String,
        val displayName: String
    )

    fun create(context: Context, obj: CameraObject): Target {
        val name = safeName(obj)
        return when (obj.kind) {
            ObjectKind.VIDEO -> tryCreate(
                context,
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "Movies/Tether",
                name,
                mimeFor(name, obj.kind)
            )
            ObjectKind.OTHER -> createDownload(context, name)

            else -> tryCreate(
                context,
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "Pictures/Tether",
                name,
                mimeFor(name, obj.kind)
            )
        }
    }

    private fun tryCreate(context: Context, collection: Uri, relativePath: String, name: String, mime: String): Target {
        val resolver = context.contentResolver
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
            if (uri != null) {
                val out = resolver.openOutputStream(uri, "w")
                if (out != null) return Target(uri, out, relativePath, name)
                resolver.delete(uri, null, null)
            }
        } catch (_: Exception) {
            // fall through to Download collection
        }
        return createDownload(context, name)
    }

    private fun createDownload(context: Context, name: String): Target {
        val resolver = context.contentResolver
        val relativePath = "Download/Tether"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("无法在媒体库中创建文件")
        val out = resolver.openOutputStream(uri, "w") ?: run {
            resolver.delete(uri, null, null)
            throw IOException("无法打开输出流")
        }
        return Target(uri, out, relativePath, name)
    }

    /** Closes the stream and publishes the pending media entry. */
    fun finalize(context: Context, target: Target) {
        try {
            target.stream.close()
        } catch (_: Exception) {
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        try {
            context.contentResolver.update(target.uri, values, null, null)
        } catch (_: Exception) {
        }
    }

    fun delete(context: Context, target: Target) {
        try {
            target.stream.close()
        } catch (_: Exception) {
        }
        try {
            context.contentResolver.delete(target.uri, null, null)
        } catch (_: Exception) {
        }
    }

    private fun safeName(obj: CameraObject): String {
        var n = obj.filename.trim().replace('/', '_').replace('\\', '_')
        if (n.isEmpty() || n == "." || n == "..") n = "IMG_${obj.handle}"
        if (!n.contains('.')) {
            n += when (obj.kind) {
                ObjectKind.JPEG -> ".jpg"
                ObjectKind.RAW -> ".nef"
                ObjectKind.VIDEO -> ".mov"
                else -> ""
            }
        }
        return n
    }

    private fun mimeFor(name: String, kind: ObjectKind): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "nef" -> "image/x-nikon-nef"
            "nrw" -> "image/x-nikon-nrw"
            "mov" -> "video/quicktime"
            "mp4" -> "video/mp4"
            "avi" -> "video/avi"
            "mts" -> "video/mp2t"
            "mkv" -> "video/x-matroska"
            "tif", "tiff" -> "image/tiff"
            else -> when (kind) {
                ObjectKind.JPEG -> "image/jpeg"
                ObjectKind.RAW -> "image/x-nikon-nef"
                ObjectKind.VIDEO -> "video/quicktime"
                else -> "application/octet-stream"
            }
        }
    }

    @Suppress("unused")
    private fun picturesDir(): String = Environment.DIRECTORY_PICTURES + "/Tether"
}

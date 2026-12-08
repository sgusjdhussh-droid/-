package com.wesal.chat

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/**
 * The device gallery, read through MediaStore.
 *
 * Used by the "add status" screen so the user can pick a photo or a
 * video from the phone they already have — the same way every chat
 * app does it. Access needs the photos permission, which Wesal only
 * asks for at the moment the user opens that screen (and falls back to
 * the system photo picker when it is refused).
 */
object MediaGallery {

    /** One item of the gallery (a photo or a video). */
    data class MediaItem(
        val id: Long,
        val mime: String,
        val dateAdded: Long,
        val isVideo: Boolean
    )

    /** The permission this API level needs to read the gallery. */
    fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_IMAGES"
        else "android.permission.READ_EXTERNAL_STORAGE"

    /**
     * Videos live behind their own permission from Android 13 on:
     * reading them needs READ_MEDIA_VIDEO, not READ_MEDIA_IMAGES.
     */
    fun requiredVideoPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_VIDEO"
        else "android.permission.READ_EXTERNAL_STORAGE"

    fun hasPermission(context: Context): Boolean {
        val perm = requiredPermission()
        return androidx.core.content.ContextCompat.checkSelfPermission(context, perm) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun hasVideoPermission(context: Context): Boolean {
        val perm = requiredVideoPermission()
        return androidx.core.content.ContextCompat.checkSelfPermission(context, perm) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** The newest photos on the phone (newest first). */
    fun recentPhotos(context: Context, limit: Int = 90): List<MediaItem> = query(
        context = context,
        collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        limit = limit,
        isVideo = false
    )

    /** The newest videos on the phone (newest first). */
    fun recentVideos(context: Context, limit: Int = 60): List<MediaItem> = query(
        context = context,
        collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        limit = limit,
        isVideo = true
    )

    private fun query(
        context: Context,
        collection: Uri,
        limit: Int,
        isVideo: Boolean
    ): List<MediaItem> = try {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val out = ArrayList<MediaItem>()
        context.contentResolver.query(
            collection, projection, null, null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        )?.use { cursor ->
            while (cursor.moveToNext() && out.size < limit) {
                val id = cursor.getLong(0)
                val mime = cursor.getString(1).orEmpty()
                val added = cursor.getLong(2)
                out.add(MediaItem(id, mime, added * 1000L, isVideo))
            }
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }

    fun uriFor(context: Context, item: MediaItem): Uri {
        val collection =
            if (item.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return ContentUris.withAppendedId(collection, item.id)
    }

    /** A small preview of the item (never the full-size bitmap). */
    fun loadThumbnail(context: Context, item: MediaItem, maxPx: Int = 400): Bitmap? = try {
        val uri = uriFor(context, item)
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(uri, android.util.Size(maxPx, maxPx), null)
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }
    } catch (_: Throwable) {
        null
    }
}

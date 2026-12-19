package com.example.automate

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class MediaItem(
    /** Stable key: "i:<id>" for images, "v:<id>" for videos. */
    val key: String,
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    /** DATE_MODIFIED in seconds. Used with size to detect changed files. */
    val modified: Long,
    val dateTakenMs: Long,
    val durationMs: Long?,
    val isVideo: Boolean,
)

/** Lists every image and video in MediaStore (via content URIs, not file paths). */
object MediaScanner {

    fun scanAll(context: Context): List<MediaItem> =
        query(context, isVideo = false) + query(context, isVideo = true)

    private fun query(context: Context, isVideo: Boolean): List<MediaItem> {
        val collection: Uri =
            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            if (isVideo) add(MediaStore.MediaColumns.DURATION)
        }.toTypedArray()

        val items = ArrayList<MediaItem>()
        context.contentResolver.query(
            collection, projection, null, null, "${MediaStore.MediaColumns._ID} ASC"
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val iMod = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val iDur = if (isVideo) c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION) else -1

            while (c.moveToNext()) {
                val size = c.getLong(iSize)
                val name = c.getString(iName)
                if (size <= 0 || name.isNullOrBlank()) continue
                val id = c.getLong(iId)
                val taken = c.getLong(iTaken).takeIf { it > 0 } ?: (c.getLong(iAdded) * 1000)
                items += MediaItem(
                    key = (if (isVideo) "v:" else "i:") + id,
                    uri = ContentUris.withAppendedId(collection, id),
                    name = name,
                    mimeType = c.getString(iMime) ?: if (isVideo) "video/mp4" else "image/jpeg",
                    size = size,
                    modified = c.getLong(iMod),
                    dateTakenMs = taken,
                    durationMs = if (iDur >= 0 && !c.isNull(iDur)) c.getLong(iDur) else null,
                    isVideo = isVideo,
                )
            }
        }
        return items
    }
}

package com.example.automate

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.provider.MediaStore
import android.util.Log

/**
 * Watches MediaStore.Images for new files and delegates to BackupMediaController.
 *
 * We track the last-seen date_added value so that re-delivery of the same URI
 * on a ContentObserver change doesn't trigger duplicate backups.
 */
class MediaObserver(
    private val context: Context,
    handler: Handler,
) : ContentObserver(handler) {

    private val TAG = "MediaObserver"

    // Track the timestamp of the last image we processed.
    private var lastSeenDateAdded: Long = currentMaxDateAdded()

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        // ContentObserver may fire with the specific URI or the base URI.
        // Query for images newer than our last-seen timestamp either way.
        val newImages = queryNewImages()
        for ((imageUri, dateAdded) in newImages) {
            Log.i(TAG, "New image detected: $imageUri (date_added=$dateAdded)")
            BackupMediaController.backup(context, imageUri)
        }
        if (newImages.isNotEmpty()) {
            lastSeenDateAdded = newImages.maxOf { it.second }
        }
    }

    private fun queryNewImages(): List<Pair<Uri, Long>> {
        val results = mutableListOf<Pair<Uri, Long>>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
        )
        val selection = "${MediaStore.Images.Media.DATE_ADDED} > ?"
        val selectionArgs = arrayOf(lastSeenDateAdded.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} ASC"

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val dateAdded = cursor.getLong(dateCol)
                val imageUri = Uri.withAppendedPath(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id.toString(),
                )
                results.add(imageUri to dateAdded)
            }
        }
        return results
    }

    private fun currentMaxDateAdded(): Long {
        val projection = arrayOf(MediaStore.Images.Media.DATE_ADDED)
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, null, null, sortOrder,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
            }
        }
        return System.currentTimeMillis() / 1000L // fall back to now (seconds, MediaStore uses seconds)
    }
}

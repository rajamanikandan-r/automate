package com.example.automate

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.util.Log

/**
 * Watches MediaStore images and videos. A burst of change events (a photo being
 * written, thumbnails, metadata updates) is collapsed into one call to
 * [BackupScheduler.onNewMedia] after [DEBOUNCE_MS] of quiet. The backup job
 * itself finds what is new, so no per-file state is kept here.
 */
class MediaObserver(
    private val context: Context,
    private val handler: Handler,
) : ContentObserver(handler) {

    private val trigger = Runnable {
        Log.i(TAG, "Media changed, checking for new files to back up")
        BackupScheduler.onNewMedia(context)
    }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        handler.removeCallbacks(trigger)
        handler.postDelayed(trigger, DEBOUNCE_MS)
    }

    private companion object {
        const val TAG = "MediaObserver"
        const val DEBOUNCE_MS = 10_000L
    }
}

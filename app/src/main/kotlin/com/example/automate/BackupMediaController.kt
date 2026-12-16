package com.example.automate

import android.content.Context
import android.net.Uri
import android.util.Log

/**
 * Handles image backup to the backupmedia application.
 *
 * TODO: Replace the stub in [backup] with the real API call once
 *       the backupmedia API details are known. Options typically are:
 *         - Fire an Intent / content provider URI
 *         - POST multipart to a local HTTP endpoint
 *         - Copy the file to a watched folder
 */
object BackupMediaController {

    private const val TAG = "BackupMediaController"

    /**
     * Called when a new image URI is detected in MediaStore.
     * Currently logs the URI; replace the TODO block with real logic.
     */
    fun backup(context: Context, imageUri: Uri) {
        Log.i(TAG, "New image to back up: $imageUri")

        // TODO: implement backupmedia API invocation here.
        // Example skeleton for an HTTP POST (fill in URL and auth):
        //
        // val stream = context.contentResolver.openInputStream(imageUri) ?: return
        // val client = OkHttpClient()
        // val body = MultipartBody.Builder()
        //     .setType(MultipartBody.FORM)
        //     .addFormDataPart("file", "image.jpg",
        //         stream.readBytes().toRequestBody("image/*".toMediaType()))
        //     .build()
        // val request = Request.Builder().url("http://backupmedia.local/upload").post(body).build()
        // client.newCall(request).enqueue(...)
    }
}

package com.example.automate

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Uploads every image and video in MediaStore that is not yet backed up.
 * Runs as a foreground WorkManager job, only on an unmetered (Wi-Fi) network.
 * Safe to stop at any time: uploaded files are recorded in [BackupDb] and
 * partly uploaded files resume from the offset GCS reports.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val db = BackupDb.get(context)
    private val api = BackupApi()
    private var done = 0
    private var total = 0

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        showProgress("Scanning media…", indeterminate = true)

        db.firstBackupStarted = true

        var failures = 0
        var progressed: Boolean
        // Rescan after every pass that uploaded something: photos taken during the run are picked up.
        do {
            progressed = false
            failures = 0
            val items = MediaScanner.scanAll(applicationContext)
            total = items.size
            db.total = total
            done = items.count { isUploaded(it) }

            for (item in items) {
                ensureActive()
                val rec = db.find(item.key)
                if (isUploaded(item)) continue
                if (rec != null && rec.status == BackupDb.FAILED && rec.attempts >= BackupConfig.MAX_ATTEMPTS &&
                    rec.size == item.size && rec.modified == item.modified
                ) {
                    failures++
                    continue
                }

                showProgress("Backing up $done / $total")
                try {
                    process(item, rec)
                    done++
                    progressed = true
                    db.lastError = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ServerRejectedException) {
                    failures++
                    recordFailure(item, rec, e)
                } catch (e: IOException) {
                    // Network or server trouble: stop and let WorkManager retry with backoff.
                    db.lastError = "${item.name}: ${e.message}"
                    return@withContext Result.retry()
                } catch (e: Exception) {
                    failures++
                    recordFailure(item, rec, e)
                }
            }
        } while (progressed)

        showProgress("Backup finished: $done / $total", indeterminate = false)
        if (failures == 0) db.lastError = null
        Result.success()
    }

    private fun isUploaded(item: MediaItem): Boolean {
        val r = db.find(item.key) ?: return false
        return r.status == BackupDb.UPLOADED && r.size == item.size && r.modified == item.modified
    }

    private fun recordFailure(item: MediaItem, old: BackupRecord?, e: Exception) {
        val same = old != null && old.size == item.size && old.modified == item.modified
        val attempts = (if (same) old!!.attempts else 0) + 1
        db.save(
            BackupRecord(
                key = item.key, size = item.size, modified = item.modified,
                md5 = if (same) old!!.md5 else null,
                status = if (attempts >= BackupConfig.MAX_ATTEMPTS) BackupDb.FAILED else BackupDb.PENDING,
                attempts = attempts, lastError = e.message ?: e.javaClass.simpleName,
                sessionUrl = if (same) old!!.sessionUrl else null,
                objectName = if (same) old!!.objectName else null,
            )
        )
        db.lastError = "${item.name}: ${e.message ?: e.javaClass.simpleName}"
    }

    // ── one file ─────────────────────────────────────────────────────────────

    private suspend fun process(item: MediaItem, old: BackupRecord?) {
        val same = old != null && old.size == item.size && old.modified == item.modified
        var rec = if (same) old!! else
            BackupRecord(item.key, item.size, item.modified, null, BackupDb.PENDING, 0, null, null, null)

        val md5 = rec.md5 ?: computeMd5(item)
        rec = rec.copy(md5 = md5)
        db.save(rec)

        var objectName: String? = null

        // Resume a remembered session first.
        val savedSession = rec.sessionUrl
        if (savedSession != null && rec.objectName != null) {
            try {
                uploadSession(item, savedSession)
                objectName = rec.objectName
            } catch (e: SessionExpiredException) {
                rec = rec.copy(sessionUrl = null, objectName = null)
                db.save(rec)
            }
        }

        if (objectName == null) {
            when (val init = api.init(item.name, item.size, md5, item.mimeType, item.isVideo)) {
                is InitResult.Exists -> {
                    markUploaded(rec)
                    return
                }
                is InitResult.AlreadyUploaded -> objectName = init.objectName
                is InitResult.Upload -> {
                    rec = rec.copy(sessionUrl = init.uploadUrl, objectName = init.objectName)
                    db.save(rec)
                    uploadSession(item, init.uploadUrl)
                    objectName = init.objectName
                }
            }
        }

        api.complete(buildMetadata(item, objectName!!, md5), makeThumbnail(item))
        markUploaded(rec)
    }

    private fun markUploaded(rec: BackupRecord) {
        db.save(rec.copy(status = BackupDb.UPLOADED, attempts = 0, lastError = null, sessionUrl = null))
    }

    private suspend fun uploadSession(item: MediaItem, sessionUrl: String) {
        var offset = api.queryOffset(sessionUrl, item.size)
        var stream: InputStream? = null
        var streamPos = 0L
        val buffer = ByteArray(BackupConfig.CHUNK_SIZE)
        try {
            while (offset < item.size) {
                currentCoroutineContext().ensureActive()
                if (stream == null || streamPos != offset) {
                    stream?.close()
                    stream = openStream(item)
                    skipFully(stream, offset)
                    streamPos = offset
                }
                val len = minOf(BackupConfig.CHUNK_SIZE.toLong(), item.size - offset).toInt()
                readFully(stream, buffer, len)
                val held = api.putChunk(sessionUrl, buffer, len, offset, item.size)
                streamPos = offset + len
                offset = held
            }
        } finally {
            stream?.close()
        }
    }

    // ── hashing, thumbnail, metadata ─────────────────────────────────────────

    private suspend fun computeMd5(item: MediaItem): String {
        val md = MessageDigest.getInstance("MD5")
        val buf = ByteArray(256 * 1024)
        openStream(item).use { s ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openStream(item: MediaItem): InputStream =
        applicationContext.contentResolver.openInputStream(item.uri)
            ?: throw IOException("cannot open ${item.name}")

    private fun makeThumbnail(item: MediaItem): ByteArray? = try {
        val bmp = applicationContext.contentResolver.loadThumbnail(item.uri, Size(320, 320), null)
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    } catch (e: Exception) {
        null
    }

    private fun buildMetadata(item: MediaItem, objectName: String, md5: String): JSONObject {
        var make: String? = null
        var model: String? = null
        var lat: Double? = null
        var lon: Double? = null
        var dateTaken: String? = null

        try {
            if (item.isVideo) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(applicationContext, item.uri)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { loc ->
                        Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(loc)?.let {
                            lat = it.groupValues[1].toDouble()
                            lon = it.groupValues[2].toDouble()
                        }
                    }
                } finally {
                    r.release()
                }
            } else {
                val canReadLocation = applicationContext.checkSelfPermission(
                    Manifest.permission.ACCESS_MEDIA_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val source = if (canReadLocation) MediaStore.setRequireOriginal(item.uri) else item.uri
                (applicationContext.contentResolver.openInputStream(source)
                    ?: applicationContext.contentResolver.openInputStream(item.uri))?.use { s ->
                    val exif = ExifInterface(s)
                    make = exif.getAttribute(ExifInterface.TAG_MAKE)
                    model = exif.getAttribute(ExifInterface.TAG_MODEL)
                    dateTaken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    val ll = FloatArray(2)
                    if (exif.getLatLong(ll)) {
                        lat = ll[0].toDouble()
                        lon = ll[1].toDouble()
                    }
                }
            }
        } catch (e: Exception) {
            // Metadata is optional; upload still completes without it.
        }

        if (dateTaken.isNullOrBlank()) {
            dateTaken = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(item.dateTakenMs))
        }

        return JSONObject().apply {
            put("object_name", objectName)
            put("md5", md5)
            put("size", item.size)
            put("mime_type", item.mimeType)
            put("media_type", if (item.isVideo) "video" else "image")
            put("date_taken", dateTaken)
            make?.let { put("make", it) }
            model?.let { put("model", it) }
            lat?.let { put("latitude", it) }
            lon?.let { put("longitude", it) }
            item.durationMs?.let { put("duration_ms", it) }
        }
    }

    // ── stream helpers ───────────────────────────────────────────────────────

    private fun skipFully(s: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = s.skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (s.read() < 0) throw IllegalStateException("file is shorter than expected")
                left--
            }
        }
    }

    private fun readFully(s: InputStream, buf: ByteArray, len: Int) {
        var read = 0
        while (read < len) {
            val n = s.read(buf, read, len - read)
            if (n < 0) throw IllegalStateException("file changed while uploading")
            read += n
        }
    }

    // ── notification ─────────────────────────────────────────────────────────

    private suspend fun showProgress(text: String, indeterminate: Boolean = false) {
        try {
            setForeground(foregroundInfo(text, indeterminate))
        } catch (e: Exception) {
            // Foreground promotion can be refused; the upload still runs.
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("Backing up media…", true)

    private fun foregroundInfo(text: String, indeterminate: Boolean): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Media backup", NotificationManager.IMPORTANCE_LOW)
        )
        val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_trinity)
            .setContentTitle("Trinity media backup")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total, done, indeterminate || total == 0)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val CHANNEL_ID = "media_backup"
        private const val NOTIFICATION_ID = 4107
    }
}

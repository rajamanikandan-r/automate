package com.example.automate

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Result of POST /api/upload/init. */
sealed class InitResult {
    /** The server already has this content (same MD5). */
    object Exists : InitResult()
    /** Bytes are already in storage; only /complete is missing. */
    data class AlreadyUploaded(val objectName: String) : InitResult()
    data class Upload(val objectName: String, val uploadUrl: String) : InitResult()
}

/** The resumable upload session is gone (expired or invalid); start again with /init. */
class SessionExpiredException : IOException("upload session expired")

/** Server rejected the request with a non-retryable error. */
class ServerRejectedException(message: String) : IOException(message)

class BackupApi(private val baseUrl: String = BackupConfig.BASE_URL) {

    fun init(name: String, size: Long, md5: String, mimeType: String, isVideo: Boolean): InitResult {
        val body = JSONObject()
            .put("name", name)
            .put("size", size)
            .put("md5", md5)
            .put("mime_type", mimeType)
            .put("media_type", if (isVideo) "video" else "image")
            .toString()
        val json = JSONObject(postJson("$baseUrl/api/upload/init", body))
        return when (json.getString("status")) {
            "exists" -> InitResult.Exists
            "uploaded" -> InitResult.AlreadyUploaded(json.getString("object_name"))
            "upload" -> InitResult.Upload(json.getString("object_name"), json.getString("upload_url"))
            else -> throw IOException("unexpected init status: ${json.optString("status")}")
        }
    }

    /**
     * Asks GCS how many bytes of the session it already has.
     * Returns [total] if the upload is already finished.
     */
    fun queryOffset(sessionUrl: String, total: Long): Long {
        val conn = open(sessionUrl, "PUT")
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            conn.setRequestProperty("Content-Range", "bytes */$total")
            return when (val code = conn.responseCode) {
                200, 201 -> total
                308 -> parseRangeEnd(conn.getHeaderField("Range"))
                404, 410 -> throw SessionExpiredException()
                else -> throw IOException("offset query failed: HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * PUTs one chunk. Returns the number of bytes GCS now holds
     * ([total] when the upload is complete).
     */
    fun putChunk(sessionUrl: String, buffer: ByteArray, length: Int, start: Long, total: Long): Long {
        val conn = open(sessionUrl, "PUT")
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(length)
            conn.setRequestProperty("Content-Range", "bytes $start-${start + length - 1}/$total")
            conn.outputStream.use { it.write(buffer, 0, length) }
            return when (val code = conn.responseCode) {
                200, 201 -> total
                308 -> parseRangeEnd(conn.getHeaderField("Range"))
                404, 410 -> throw SessionExpiredException()
                else -> throw IOException("chunk upload failed: HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** POST /api/upload/complete with metadata JSON and an optional JPEG thumbnail. */
    fun complete(metadata: JSONObject, thumbnail: ByteArray?) {
        val boundary = "----trinity" + UUID.randomUUID().toString().replace("-", "")
        val conn = open("$baseUrl/api/upload/complete", "POST")
        try {
            conn.doOutput = true
            conn.setChunkedStreamingMode(0)
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.outputStream.use { out ->
                val nl = "\r\n"
                out.write(
                    ("--$boundary$nl" +
                        "Content-Disposition: form-data; name=\"metadata\"$nl" +
                        "Content-Type: application/json; charset=utf-8$nl$nl" +
                        metadata.toString() + nl).toByteArray()
                )
                if (thumbnail != null) {
                    out.write(
                        ("--$boundary$nl" +
                            "Content-Disposition: form-data; name=\"thumbnail\"; filename=\"thumb.jpg\"$nl" +
                            "Content-Type: image/jpeg$nl$nl").toByteArray()
                    )
                    out.write(thumbnail)
                    out.write(nl.toByteArray())
                }
                out.write("--$boundary--$nl".toByteArray())
            }
            checkJsonResponse(conn)
        } finally {
            conn.disconnect()
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun postJson(url: String, body: String): String {
        val conn = open(url, "POST")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
            return checkJsonResponse(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun checkJsonResponse(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.use { s ->
            ByteArrayOutputStream().also { s.copyTo(it) }.toString(Charsets.UTF_8.name())
        }.orEmpty()
        if (code in 200..299) return text
        // 4xx (except 408/429) will not succeed on retry.
        if (code in 400..499 && code != 408 && code != 429) {
            throw ServerRejectedException("HTTP $code: ${text.take(200)}")
        }
        throw IOException("HTTP $code: ${text.take(200)}")
    }

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 60_000
        }

    /** "bytes=0-1234" -> 1235 bytes held. Missing header means nothing received yet. */
    private fun parseRangeEnd(range: String?): Long {
        val end = range?.substringAfter('-', "")?.trim()?.toLongOrNull() ?: return 0L
        return end + 1
    }
}

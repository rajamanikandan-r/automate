package com.example.automate

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Garmin rejected the API key (HTTP 401/403 on token exchange). Not retryable. */
class GarminAuthException(message: String) : IOException(message)

/**
 * Minimal client for the Garmin Personal API (same endpoints as
 * activity-tracker/scripts/garmin_sync.py).
 * Network errors surface as [IOException]; a non-200 data response returns null.
 */
class GarminClient(private val apiKey: String) {

    private var accessToken: String? = null

    /** Exchanges the personal API key for a bearer token. */
    fun authenticate() {
        val conn = open("$BASE/personalapitoken-service/personal-api/personal-api-key/token", "POST")
        try {
            conn.setRequestProperty("Authorization", "ApiKey $apiKey")
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code == 401 || code == 403) throw GarminAuthException("Garmin rejected the API key (HTTP $code)")
            if (code != 200) throw IOException("Garmin auth failed: HTTP $code")
            val raw = body.trim()
            // Token may come back as plain text or JSON.
            accessToken = try {
                val json = JSONObject(raw)
                json.optString("access_token").ifEmpty { json.optString("token") }.ifEmpty { raw }
            } catch (e: Exception) {
                raw
            }
        } finally {
            conn.disconnect()
        }
    }

    /** GET [path]; returns a [JSONObject] or [JSONArray], or null on a non-200 response. */
    fun get(path: String, params: Map<String, String> = emptyMap()): Any? {
        val token = accessToken ?: throw IllegalStateException("authenticate() not called")
        val query = if (params.isEmpty()) "" else
            "?" + params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val conn = open("$BASE$path$query", "GET")
        try {
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code != 200) {
                if (code >= 500) throw IOException("Garmin GET $path: HTTP $code")
                return null
            }
            return try {
                JSONTokener(body).nextValue()
            } catch (e: Exception) {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 30_000
            readTimeout = 60_000
        }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val BASE = "https://personal.connectapi.garmin.com"
    }
}

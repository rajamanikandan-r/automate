package com.example.automate

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Per-file backup state. [sessionUrl]/[objectName] allow an interrupted upload to resume. */
data class BackupRecord(
    val key: String,
    val size: Long,
    val modified: Long,
    val md5: String?,
    val status: String,
    val attempts: Int,
    val lastError: String?,
    val sessionUrl: String?,
    val objectName: String?,
)

/** Small SQLite store: one row per MediaStore item, plus a few counters. */
class BackupDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "backup.db", null, 1) {

    companion object {
        const val PENDING = "pending"
        const val UPLOADED = "uploaded"
        const val FAILED = "failed"

        private const val PREFS = "backup_state"
        private const val KEY_TOTAL = "total"
        private const val KEY_STARTED = "first_backup_started"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_AUTO = "auto_backup"

        @Volatile private var instance: BackupDb? = null
        fun get(context: Context): BackupDb =
            instance ?: synchronized(this) {
                instance ?: BackupDb(context).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE media (
                 key TEXT PRIMARY KEY,
                 size INTEGER NOT NULL,
                 modified INTEGER NOT NULL,
                 md5 TEXT,
                 status TEXT NOT NULL,
                 attempts INTEGER NOT NULL DEFAULT 0,
                 last_error TEXT,
                 session_url TEXT,
                 object_name TEXT
               )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun find(key: String): BackupRecord? =
        readableDatabase.query("media", null, "key=?", arrayOf(key), null, null, null).use { c ->
            if (!c.moveToFirst()) null
            else BackupRecord(
                key = c.getString(c.getColumnIndexOrThrow("key")),
                size = c.getLong(c.getColumnIndexOrThrow("size")),
                modified = c.getLong(c.getColumnIndexOrThrow("modified")),
                md5 = c.getString(c.getColumnIndexOrThrow("md5")),
                status = c.getString(c.getColumnIndexOrThrow("status")),
                attempts = c.getInt(c.getColumnIndexOrThrow("attempts")),
                lastError = c.getString(c.getColumnIndexOrThrow("last_error")),
                sessionUrl = c.getString(c.getColumnIndexOrThrow("session_url")),
                objectName = c.getString(c.getColumnIndexOrThrow("object_name")),
            )
        }

    fun save(r: BackupRecord) {
        val v = ContentValues().apply {
            put("key", r.key)
            put("size", r.size)
            put("modified", r.modified)
            put("md5", r.md5)
            put("status", r.status)
            put("attempts", r.attempts)
            put("last_error", r.lastError)
            put("session_url", r.sessionUrl)
            put("object_name", r.objectName)
        }
        writableDatabase.insertWithOnConflict("media", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun count(status: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM media WHERE status=?", arrayOf(status)).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    /** Gives failed files another chance (called when the user taps Start). */
    fun resetFailed() {
        writableDatabase.execSQL("UPDATE media SET status='$PENDING', attempts=0 WHERE status='$FAILED'")
    }

    var total: Int
        get() = prefs.getInt(KEY_TOTAL, 0)
        set(value) = prefs.edit().putInt(KEY_TOTAL, value).apply()

    var firstBackupStarted: Boolean
        get() = prefs.getBoolean(KEY_STARTED, false)
        set(value) = prefs.edit().putBoolean(KEY_STARTED, value).apply()

    /** True after the user taps Start, false after Pause. New media only triggers a backup while true. */
    var autoBackup: Boolean
        get() = prefs.getBoolean(KEY_AUTO, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO, value).apply()

    var lastError: String?
        get() = prefs.getString(KEY_LAST_ERROR, null)
        set(value) = prefs.edit().putString(KEY_LAST_ERROR, value).apply()
}

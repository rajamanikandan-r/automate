package com.example.automate

/** Settings for the BackupMyMedia server (Flask on Cloud Run). No auth, per owner decision. */
object BackupConfig {
    const val BASE_URL = "https://gallery-service-89549779745.us-central1.run.app"

    /** Must be a multiple of 256 KiB (GCS resumable upload requirement). */
    const val CHUNK_SIZE = 4 * 1024 * 1024

    /** A file that fails this many times is skipped until the user taps Start again. */
    const val MAX_ATTEMPTS = 5
}

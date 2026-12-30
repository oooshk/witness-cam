package com.oooshk.witnesscam

import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Drains the on-device chunk queue to the selected cloud, oldest first, verifying each upload. */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        val uploader = try {
            Cloud.uploader(applicationContext)
        } catch (e: CloudAuthRequiredException) {
            return@withContext notConnected(prefs, e)
        }

        val failed = mutableSetOf<File>()
        try {
            while (true) {
                val chunk = nextChunk(failed) ?: break
                val session = chunk.parentFile!!
                try {
                    uploadChunk(uploader, prefs, session, chunk)
                    prefs.lastUploadError = null
                    prefs.lastUploadAtMs = System.currentTimeMillis()
                    prefs.cloudFull = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CloudAuthRequiredException) {
                    throw e
                } catch (e: CloudFullException) {
                    throw e
                } catch (e: Exception) {
                    // One bad chunk mustn't block the rest; it's retried on the next run.
                    failed += chunk
                    recordError(prefs, "Upload of ${session.name}/${chunk.name} failed", e)
                }
                RecordingService.notifyUploadProgress(applicationContext)
                stampSession(prefs, session, wait = true)
            }
            val extrasDone = ChunkStore.sessions(applicationContext).filterNot { settledFile(it).exists() }.map { session ->
                val live = session == RecordingService.currentSessionDir
                val done = stampSession(prefs, session, wait = live) and uploadExtras(uploader, session)
                if (done && !live && ChunkStore.readyChunks(session).isEmpty()) settledFile(session).createNewFile()
                done
            }.all { it }
            when {
                failed.isNotEmpty() -> Result.retry()
                // Proofs are a bonus: don't keep waking the phone for them indefinitely.
                !extrasDone && runAttemptCount < MAX_EXTRA_ATTEMPTS -> Result.retry()
                else -> Result.success()
            }
        } catch (e: CloudAuthRequiredException) {
            notConnected(prefs, e)
        } catch (e: CloudFullException) {
            prefs.cloudFull = true
            recordError(prefs, "Upload stopped", e)
            Notifications.warn(applicationContext, Health.Warning.CLOUD_FULL)
            Result.retry()
        }
    }

    /** The recording in progress goes first, so an old backlog can't hold up live footage. */
    private fun nextChunk(skip: Set<File>): File? {
        val live = RecordingService.currentSessionDir
        return ChunkStore.sessions(applicationContext).sortedByDescending { it == live }
            .firstNotNullOfOrNull { session -> ChunkStore.readyChunks(session).firstOrNull { it !in skip } }
    }

    private fun notConnected(prefs: Prefs, e: CloudAuthRequiredException): Result {
        recordError(prefs, "Cloud account not connected", e)
        Notifications.cloudNeedsAuth(applicationContext)
        return Result.failure()
    }

    /**
     * Gets a trusted timestamp for clips that don't have one. With [wait], clips are left to
     * collect for a while between requests, to be fair to a free public service. Returns false if
     * it should be tried again.
     */
    private fun stampSession(prefs: Prefs, session: File, wait: Boolean): Boolean {
        if (!prefs.trustedTimestamps) return true
        val now = System.currentTimeMillis()
        if (wait && now - lastStampMs < STAMP_INTERVAL_MS) return true
        return try {
            if (TimestampProofs().stampPending(session)) lastStampMs = now
            true
        } catch (e: Exception) {
            lastStampMs = now
            Diagnostics.log(applicationContext, "Trusted timestamp for ${session.name} failed", e)
            false
        }
    }

    /** Marks a finished recording with nothing left to stamp or upload, so later runs can skip it. */
    private fun settledFile(session: File) = File(session, "settled")

    /** Uploads proofs and, once a recording has ended, its GPS track. */
    private suspend fun uploadExtras(uploader: CloudUploader, session: File): Boolean {
        val log = File(session, "extras.log")
        val done = log.takeIf { it.exists() }?.readLines()?.toSet().orEmpty()
        val track = TrackLog.file(session).takeIf { it.exists() && session != RecordingService.currentSessionDir }
        for (file in TimestampProofs.files(session) + listOfNotNull(track)) {
            if (file.name in done) continue
            try {
                uploader.uploadExtra(session, file)
                log.appendText(file.name + "\n")
            } catch (e: CloudAuthRequiredException) {
                throw e
            } catch (e: CloudFullException) {
                throw e
            } catch (e: IOException) {
                Diagnostics.log(applicationContext, "Upload of ${session.name}/${file.name} failed", e)
                return false
            }
        }
        return true
    }

    private fun recordError(prefs: Prefs, what: String, e: Throwable) {
        prefs.lastUploadError = "$what: ${e.message ?: e.javaClass.simpleName}"
        Diagnostics.log(applicationContext, what, e)
    }

    /** Only used before Android 12, where expedited work runs as a foreground service. */
    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(
            Notifications.UPLOAD_ID,
            Notifications.uploading(applicationContext),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    private suspend fun uploadChunk(uploader: CloudUploader, prefs: Prefs, session: File, chunk: File) {
        val (sha256, md5) = ChunkStore.hashes(chunk)
        val meta = ChunkStore.readMeta(chunk)
        val description = buildString {
            append("WitnessCam recording chunk\n")
            append("Session: ${session.name}\n")
            meta.optString("startedAt").takeIf { it.isNotEmpty() }?.let { append("Chunk started: $it\n") }
            meta.optString("location").takeIf { it.isNotEmpty() }?.let { append("Location: $it\n") }
            append("SHA-256 (device): $sha256")
        }
        val props = mapOf(
            "sha256" to sha256,
            "session" to session.name,
            "startedAtMs" to meta.optLong("startedAtMs").toString(),
        )

        // Stored before uploading, so the clip can be timestamped even if the upload fails.
        ChunkStore.writeMeta(chunk, meta.put("file", chunk.name).put("sha256", sha256))

        val remote = uploader.upload(ChunkUpload(session, chunk, sha256, md5, description, props))
        Log.i(TAG, "Uploaded ${session.name}/${chunk.name} -> $remote")

        File(session, "uploaded.log").appendText("${chunk.name}\t$remote\t$sha256\n")
        ChunkStore.writeMeta(chunk, ChunkStore.readMeta(chunk).put("uploadedAtMs", System.currentTimeMillis()))
        if (prefs.deleteAfterUpload) {
            chunk.delete()
        } else {
            chunk.renameTo(File(session, chunk.name + ".uploaded"))
        }
    }

    companion object {
        private const val TAG = "UploadWorker"
        private const val STAMP_INTERVAL_MS = 30_000L
        private const val MAX_EXTRA_ATTEMPTS = 10

        @Volatile
        private var lastStampMs = 0L
        private const val UNIQUE = "witnesscam-upload"

        fun enqueue(context: Context) = enqueue(context, ExistingWorkPolicy.APPEND_OR_REPLACE)

        /**
         * Starts uploading right away: skips any retry back-off that's waiting, but doesn't
         * interrupt an upload that's already running.
         */
        suspend fun uploadNow(context: Context) = withContext(Dispatchers.IO) {
            val running = WorkManager.getInstance(context).getWorkInfosForUniqueWork(UNIQUE).get()
                .any { it.state == WorkInfo.State.RUNNING }
            enqueue(context, if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE)
        }

        private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
            val network = if (Prefs(context).wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                // Ask Android to run it now rather than whenever battery management allows.
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE, policy, request)
        }
    }
}

package com.oooshk.witnesscam

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/** The user must (re)connect their cloud account before uploads can continue. */
class CloudAuthRequiredException(message: String) : IOException(message)

/** The cloud account has no room left; nothing more can be uploaded until space is freed. */
class CloudFullException : IOException("Dropbox is full")

data class CloudSpace(val usedBytes: Long, val totalBytes: Long) {
    val freeBytes: Long get() = (totalBytes - usedBytes).coerceAtLeast(0)
}

/** One recorded chunk plus everything worth storing alongside it. */
class ChunkUpload(
    val session: File,
    val file: File,
    val sha256: String,
    val md5: String,
    val description: String,
    val properties: Map<String, String>,
)

/** A cloud storage destination. Implementations must verify the stored bytes before returning. */
interface CloudUploader {
    /** Uploads [chunk] and returns the remote id or path. */
    suspend fun upload(chunk: ChunkUpload): String

    /** Uploads a supporting file (timestamp proof, GPS track) into the session's folder. */
    suspend fun uploadExtra(session: File, file: File)

    suspend fun space(): CloudSpace

    /** Makes the session's folder viewable by link and returns that link. */
    suspend fun shareSessionLink(session: File): String
}

/** Uploads go to the user's Dropbox (the app's own folder in it). */
object Cloud {
    fun isConnected(context: Context): Boolean = Prefs(context).dropboxRefreshToken != null

    /** Returns the uploader, or throws if the user hasn't signed in to Dropbox. */
    fun uploader(context: Context): CloudUploader {
        if (!isConnected(context)) throw CloudAuthRequiredException("Dropbox not connected")
        return DropboxUploader(context.applicationContext)
    }

    /**
     * Looks up the free space and remembers it for [Health]. Best effort: does nothing when
     * offline or signed out.
     */
    suspend fun refreshSpace(context: Context) {
        try {
            val space = uploader(context).space()
            Prefs(context).apply {
                cloudSpace = space
                // Enough for several clips, so the warning doesn't flicker on a nearly full account.
                if (space.freeBytes > 50_000_000) cloudFull = false
            }
        } catch (e: Exception) {
            Log.i("Cloud", "Couldn't check Dropbox space", e)
        }
    }
}

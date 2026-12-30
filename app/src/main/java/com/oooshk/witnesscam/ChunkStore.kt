package com.oooshk.witnesscam

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * On-device queue of recorded chunks waiting for upload.
 *
 * Layout: pending/<session>/seg_0001.mp4 (+ seg_0001.json metadata). A chunk is written as
 * `.mp4.part` while recording and renamed to `.mp4` once finalized, which makes it eligible
 * for upload. The `.json` metadata is kept after the clip itself is deleted, because incident
 * reports are built from it.
 */
object ChunkStore {
    fun root(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "pending").apply { mkdirs() }

    fun newSessionDir(context: Context, sessionName: String): File =
        File(root(context), sessionName).apply { mkdirs() }

    fun sessions(context: Context): List<File> =
        root(context).listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: emptyList()

    fun readyChunks(session: File): List<File> =
        session.listFiles { f -> READY.matches(f.name) }?.sortedBy { it.name } ?: emptyList()

    fun pendingCount(context: Context): Int = sessions(context).sumOf { readyChunks(it).size }

    fun partFile(session: File, index: Int, camera: String) =
        File(session, "seg_%04d_%s.%s.part".format(index, camera, if (camera == TAG_AUDIO) "m4a" else "mp4"))

    fun metaFile(chunk: File) = File(chunk.parentFile, chunk.name.substringBefore('.') + ".json")

    fun writeMeta(chunk: File, meta: JSONObject) = replaceText(metaFile(chunk), meta.toString())
    fun readMeta(chunk: File): JSONObject =
        metaFile(chunk).takeIf { it.exists() }
            ?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: JSONObject()

    /** Every clip's metadata in the session, in recording order. */
    fun metas(session: File): List<Pair<File, JSONObject>> =
        session.listFiles { f -> META.matches(f.name) }?.sortedBy { it.name }.orEmpty()
            .mapNotNull { f -> runCatching { f to JSONObject(f.readText()) }.getOrNull() }

    /** Writes via a temporary file so a crash can't leave half-written metadata. */
    fun replaceText(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) file.writeText(text)
    }

    /** Deletes clips that are safely in Dropbox, oldest first, until [neededBytes] are freed. */
    fun deleteUploaded(context: Context, neededBytes: Long): Long {
        var freed = 0L
        for (session in sessions(context)) {
            for (clip in session.listFiles { f -> f.name.endsWith(".uploaded") }.orEmpty().sortedBy { it.name }) {
                if (freed >= neededBytes) return freed
                val size = clip.length()
                if (clip.delete()) freed += size
            }
        }
        return freed
    }

    /** A recording session as shown on the Recordings screen. */
    class SessionSummary(
        val dir: File,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val dualCamera: Boolean,
        val rearClips: List<File>,
        val frontClips: List<File>,
        val audioClips: List<File>,
        val uploadedCount: Int,
        val pendingCount: Int,
        val isRecording: Boolean,
    )

    const val TAG_AUDIO = "audio"
    private val READY = Regex("""seg_\d+(_(rear|front|audio))?\.(mp4|m4a)""")
    private val CLIP = Regex("""seg_\d+(_(rear|front|audio))?\.(mp4|m4a)(\.uploaded)?""")
    private val META = Regex("""seg_\d+(_(rear|front|audio))?\.json""")

    fun summaries(context: Context): List<SessionSummary> =
        sessions(context).mapNotNull { summary(it) }.sortedByDescending { it.startedAtMs }

    fun summary(dir: File): SessionSummary? {
        if (!dir.isDirectory) return null
        val info = File(dir, "session.json").takeIf { it.exists() }
            ?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val files = dir.listFiles()?.toList().orEmpty()
        val clips = files.filter { CLIP.matches(it.name) }.sortedBy { it.name }
        val uploaded = File(dir, "uploaded.log").takeIf { it.exists() }?.readLines()?.count { it.isNotBlank() } ?: 0
        val started = info?.optLong("startedAtMs")?.takeIf { it > 0 } ?: dir.lastModified()
        // Notes, proofs and reports are written later, so only the clips say when it ended.
        val ended = info?.optLong("endedAtMs")?.takeIf { it > 0 }
            ?: clips.maxOfOrNull { it.lastModified() }
            ?: metas(dir).maxOfOrNull { (_, m) -> m.optLong("endedAtMs") }
            ?: started
        return SessionSummary(
            dir = dir,
            startedAtMs = started,
            endedAtMs = maxOf(started, ended),
            dualCamera = info?.optBoolean("dualCamera") ?: false,
            rearClips = clips.filter { "_front" !in it.name && "_audio" !in it.name },
            frontClips = clips.filter { "_front" in it.name },
            audioClips = clips.filter { "_audio" in it.name },
            uploadedCount = uploaded,
            pendingCount = readyChunks(dir).size,
            isRecording = RecordingService.currentSessionDir == dir,
        )
    }

    fun hashes(file: File): Pair<String, String> {
        val sha = MessageDigest.getInstance("SHA-256")
        val md5 = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                sha.update(buf, 0, n)
                md5.update(buf, 0, n)
            }
        }
        return sha.digest().toHex() to md5.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}

fun ChunkStore.writeSessionInfo(session: File, startedAtMs: Long, dualCamera: Boolean) {
    replaceText(
        File(session, "session.json"),
        JSONObject().put("startedAtMs", startedAtMs).put("dualCamera", dualCamera).toString(),
    )
}

fun ChunkStore.markSessionEnded(session: File, endedAtMs: Long) {
    val file = File(session, "session.json")
    val info = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    replaceText(file, info.put("endedAtMs", endedAtMs).toString())
}

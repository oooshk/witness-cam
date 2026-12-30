package com.oooshk.witnesscam

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** Records sound-only chunks. CameraX can't record without a camera, so this uses MediaRecorder. */
class AudioChunkRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null

    @SuppressLint("MissingPermission")
    fun start(file: File) {
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(96_000)
            r.setOutputFile(file)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            throw e
        }
        recorder = r
    }

    /** Finishes the current file. Returns false if it holds no usable sound. */
    fun stop(): Boolean {
        val r = recorder ?: return false
        recorder = null
        return try {
            r.stop()
            true
        } catch (e: RuntimeException) {
            // Thrown when nothing was captured, e.g. stopped immediately after starting.
            false
        } finally {
            r.release()
        }
    }
}

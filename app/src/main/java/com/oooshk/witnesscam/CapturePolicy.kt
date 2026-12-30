package com.oooshk.witnesscam

/** How the current recording is being captured. */
enum class CaptureMode {
    /** Best quality, both cameras if available. */
    FULL,

    /** Same cameras at a lower quality, so uploads can keep up on a weak signal. */
    REDUCED,

    /** Rear camera only at a lower quality: the phone is nearly out of storage. */
    REAR_ONLY,

    /** No video. */
    AUDIO,
}

/** Decides when to trade quality for keeping the recording and its uploads going. */
object CapturePolicy {
    const val STORAGE_LOW_BYTES = 1_000_000_000L
    const val STORAGE_CRITICAL_BYTES = 300_000_000L
    private const val STORAGE_RECOVERED_BYTES = 800_000_000L

    /** Switching restarts the cameras (a second or two of lost footage), so don't flip-flop. */
    private const val MIN_BEFORE_REDUCING_MS = 60_000L
    private const val MIN_BEFORE_RAISING_MS = 180_000L

    data class Input(
        val current: CaptureMode,
        val freeStorageBytes: Long,
        /** Footage from this recording that hasn't been uploaded yet. */
        val backlogSeconds: Int,
        val segmentSeconds: Int,
        /** Uploads are possible right now (signed in, online, Dropbox not full). */
        val canUpload: Boolean,
        val adaptToSignal: Boolean,
        val sinceChangeMs: Long,
    )

    fun next(i: Input): CaptureMode {
        if (i.current == CaptureMode.AUDIO) return CaptureMode.AUDIO

        val threshold = if (i.current == CaptureMode.REAR_ONLY) STORAGE_RECOVERED_BYTES else STORAGE_CRITICAL_BYTES
        if (i.freeStorageBytes < threshold) return CaptureMode.REAR_ONLY
        if (i.current == CaptureMode.REAR_ONLY || !i.adaptToSignal) return CaptureMode.FULL

        // With no uploads possible, a lower quality gains nothing: leave things as they are.
        if (!i.canUpload) return i.current

        return when (i.current) {
            CaptureMode.FULL -> {
                val behind = i.backlogSeconds > maxOf(60, i.segmentSeconds * 4)
                if (behind && i.sinceChangeMs >= MIN_BEFORE_REDUCING_MS) CaptureMode.REDUCED else CaptureMode.FULL
            }
            else -> {
                val caughtUp = i.backlogSeconds <= i.segmentSeconds * 2
                if (caughtUp && i.sinceChangeMs >= MIN_BEFORE_RAISING_MS) CaptureMode.FULL else CaptureMode.REDUCED
            }
        }
    }

    /** Rough upload size of a minute of recording, for "about N minutes left" estimates. */
    fun bytesPerMinute(audioOnly: Boolean, dualCamera: Boolean): Long = when {
        audioOnly -> 750_000L
        dualCamera -> 35_000_000L
        else -> 24_000_000L
    }
}

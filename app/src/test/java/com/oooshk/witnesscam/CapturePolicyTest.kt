package com.oooshk.witnesscam

import org.junit.Assert.assertEquals
import org.junit.Test

class CapturePolicyTest {
    private val healthy = CapturePolicy.Input(
        current = CaptureMode.FULL, freeStorageBytes = 5_000_000_000, backlogSeconds = 10, segmentSeconds = 10,
        canUpload = true, adaptToSignal = true, sinceChangeMs = 600_000,
    )

    private fun check(expected: CaptureMode, input: CapturePolicy.Input) = assertEquals(expected, CapturePolicy.next(input))

    @Test fun staysAtFullQualityWhenUploadsKeepUp() = check(CaptureMode.FULL, healthy)

    @Test fun reducesQualityWhenUploadsFallBehind() {
        check(CaptureMode.REDUCED, healthy.copy(backlogSeconds = 90))
        check(CaptureMode.FULL, healthy.copy(backlogSeconds = 90, sinceChangeMs = 30_000))
        check(CaptureMode.FULL, healthy.copy(backlogSeconds = 90, adaptToSignal = false))
    }

    @Test fun doesNotReduceWhenNothingCanUploadAnyway() =
        check(CaptureMode.FULL, healthy.copy(backlogSeconds = 900, canUpload = false))

    @Test fun raisesQualityOnlyAfterCatchingUpForAWhile() {
        val reduced = healthy.copy(current = CaptureMode.REDUCED)
        check(CaptureMode.FULL, reduced)
        check(CaptureMode.REDUCED, reduced.copy(sinceChangeMs = 100_000))
        check(CaptureMode.REDUCED, reduced.copy(backlogSeconds = 40))
        check(CaptureMode.REDUCED, reduced.copy(canUpload = false))
    }

    @Test fun nearlyFullStorageDropsToRearOnlyUntilThereIsRealRoom() {
        check(CaptureMode.REAR_ONLY, healthy.copy(freeStorageBytes = 200_000_000, sinceChangeMs = 0))
        val rearOnly = healthy.copy(current = CaptureMode.REAR_ONLY)
        check(CaptureMode.REAR_ONLY, rearOnly.copy(freeStorageBytes = 500_000_000))
        check(CaptureMode.FULL, rearOnly.copy(freeStorageBytes = 900_000_000))
    }

    @Test fun soundOnlyNeverTurnsIntoVideo() =
        check(CaptureMode.AUDIO, healthy.copy(current = CaptureMode.AUDIO, freeStorageBytes = 0))
}

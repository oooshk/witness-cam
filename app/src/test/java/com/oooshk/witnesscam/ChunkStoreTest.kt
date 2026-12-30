package com.oooshk.witnesscam

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ChunkStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val session = ChunkStore.newSessionDir(context, "2026-10-28_10-00-00")
    private fun file(name: String, size: Int = 1) = File(session, name).apply { writeBytes(ByteArray(size)) }

    @Test fun onlyFinishedClipsAreReadyToUpload() {
        file("seg_0001_rear.mp4"); file("seg_0001_front.mp4"); file("seg_0002_audio.m4a")
        file("seg_0003.mp4") // name used by the first releases
        file("seg_0004_rear.mp4.part"); file("seg_0000_rear.mp4.uploaded"); file("notes.txt"); file("track.csv")
        assertEquals(
            listOf("seg_0001_front.mp4", "seg_0001_rear.mp4", "seg_0002_audio.m4a", "seg_0003.mp4"),
            ChunkStore.readyChunks(session).map { it.name },
        )
        val summary = ChunkStore.summary(session)!!
        assertEquals(3, summary.rearClips.size)
        assertEquals(1, summary.frontClips.size)
        assertEquals(1, summary.audioClips.size)
    }

    @Test fun soundChunksGetTheirOwnFileType() {
        val part = ChunkStore.partFile(session, 7, ChunkStore.TAG_AUDIO)
        assertEquals("seg_0007_audio.m4a.part", part.name)
        assertEquals("seg_0007_audio.json", ChunkStore.metaFile(part).name)
    }

    @Test fun freeingSpaceRemovesOnlyUploadedClipsAndKeepsTheirDetails() {
        val old = file("seg_0001_rear.mp4.uploaded", 1000)
        val newer = file("seg_0002_rear.mp4.uploaded", 1000)
        val waiting = file("seg_0003_rear.mp4", 1000)
        ChunkStore.writeMeta(old, JSONObject().put("sha256", "abc"))
        assertEquals(1000, ChunkStore.deleteUploaded(context, 500))
        assertFalse(old.exists())
        assertTrue(newer.exists())
        ChunkStore.deleteUploaded(context, 1_000_000)
        assertFalse(newer.exists())
        assertTrue(waiting.exists())
        assertEquals("abc", ChunkStore.metas(session).single().second.getString("sha256"))
    }

    @Test fun endTimeIsNotMovedByLaterNotes() {
        ChunkStore.writeSessionInfo(session, 1_000, false)
        ChunkStore.markSessionEnded(session, 61_000)
        IncidentNotes.save(session, "written much later")
        val s = ChunkStore.summary(session)!!
        assertEquals(1_000, s.startedAtMs)
        assertEquals(61_000, s.endedAtMs)
    }
}

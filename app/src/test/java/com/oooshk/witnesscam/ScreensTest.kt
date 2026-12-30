package com.oooshk.witnesscam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Opens the real screens and report. Set SCREENS_OUT to a folder to save pictures of them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h850dp-xhdpi")
class ScreensTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val session = ChunkStore.newSessionDir(context, "2026-10-28_10-00-00")

    @Before fun recording() {
        val start = 1_793_181_600_000
        ChunkStore.writeSessionInfo(session, start, true)
        for (i in 1..14) for (cam in listOf("rear", "front")) {
            val clip = File(session, "seg_%04d_%s.mp4".format(i, cam))
            File(session, clip.name + ".uploaded").writeText("x")
            ChunkStore.writeMeta(clip, JSONObject().put("file", clip.name).put("camera", cam)
                .put("startedAtMs", start + i * 10_000).put("startedAt", "2026-10-28 10:%02d:%02d EDT".format(i / 6, i % 6 * 10))
                .put("sha256", "0123456789abcdef".repeat(4)).put("location", "38.889,-77.035")
                .apply { if (i < 13) put("proof", "proof_0001").put("provenAtMs", start + i * 10_000 + 25_000).put("provenBy", "timestamp.sectigo.com") })
            File(session, "uploaded.log").appendText("${clip.name}\n")
        }
        ChunkStore.markSessionEnded(session, start + 150_000)
        TrackLog.file(session).writeText((0..40).joinToString("\n") { "${start + it * 3000},${38.8890 + it * 0.0001},${-77.0350 + it * it * 0.000004},5" } + "\n")
        IncidentNotes.save(session, "Stopped on 14th Street. Officer J. Smith, badge 1234.\n\n" + "They asked to search the car and I said no. ".repeat(12))
    }

    @Test fun everyScreenOpens() {
        val dir = Intent().putExtra(IncidentActivity.EXTRA_DIR, session.absolutePath)
        save("main", Robolectric.buildActivity(MainActivity::class.java).setup().get())
        save("rights", Robolectric.buildActivity(RightsActivity::class.java).setup().get(), 1900)
        save("settings", Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), 2900)
        save("incident", Robolectric.buildActivity(IncidentActivity::class.java, dir).setup().get())
        val review = Robolectric.buildActivity(ReviewActivity::class.java).setup().get()
        Thread.sleep(500)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        save("review", review)
    }

    @Test fun rightsFollowTheCountryAndNeverMix() {
        fun shown(): Pair<Boolean, Boolean> {
            val screen = Robolectric.buildActivity(RightsActivity::class.java).setup().get()
            val uk = screen.findViewById<View>(R.id.uk)
            val us = screen.findViewById<View>(R.id.us)
            if (uk.visibility == View.VISIBLE) {
                save("rights_uk", screen, 2300)
                screen.findViewById<View>(R.id.country_us).performClick()
                assertEquals(View.GONE, uk.visibility)
                assertEquals(View.VISIBLE, us.visibility)
                return true to false
            }
            return false to (us.visibility == View.VISIBLE)
        }
        val phone = shadowOf(context.getSystemService(android.telephony.TelephonyManager::class.java))
        assertEquals(false to true, shown())
        phone.setNetworkCountryIso("gb")
        assertEquals(true to false, shown())
    }

    @Test fun incidentNotesSurviveLeavingTheScreen() {
        val dir = Intent().putExtra(IncidentActivity.EXTRA_DIR, session.absolutePath)
        val screen = Robolectric.buildActivity(IncidentActivity::class.java, dir).setup()
        screen.get().findViewById<android.widget.EditText>(R.id.notes).setText("new notes")
        screen.pause()
        assertEquals("new notes", IncidentNotes.read(session))
    }

    @Test fun reportCoversTheWholeRecording() {
        val pages = Pictures()
        val report = if (System.getenv("SCREENS_OUT") != null) {
            IncidentReport(context, session, newOutput = { pages })
        } else {
            IncidentReport(context, session, renderMap = { p, w, h ->
                RouteMap(p, w, h) { _, _, _ -> throw java.io.IOException("offline") }.render().also { assertEquals(false, it.second) }
            }, newOutput = { pages })
        }
        report.create()
        assertTrue(pages.pages.size > 2)
        assertTrue(pages.saved)
        System.getenv("SCREENS_OUT")?.let { out ->
            pages.pages.forEachIndexed { i, b -> File(out, "report$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    @Test fun reportWorksForAnEmptyRecording() {
        val pages = Pictures()
        IncidentReport(context, ChunkStore.newSessionDir(context, "empty"), newOutput = { pages }).create()
        assertTrue(pages.saved)
    }

    /** Draws report pages as pictures. */
    private class Pictures : IncidentReport.Output {
        val pages = mutableListOf<Bitmap>()
        var saved = false
        override fun startPage(number: Int): Canvas {
            val b = Bitmap.createBitmap(IncidentReport.PAGE_WIDTH * 2, IncidentReport.PAGE_HEIGHT * 2, Bitmap.Config.ARGB_8888)
            pages += b
            return Canvas(b).apply { drawColor(Color.WHITE); scale(2f, 2f) }
        }
        override fun finishPage() = Unit
        override fun save(file: File) { saved = true }
        override fun close() = Unit
    }

    private fun save(name: String, activity: Activity, heightDp: Int = 850) {
        val out = System.getenv("SCREENS_OUT") ?: return
        val d = activity.resources.displayMetrics.density
        val w = (400 * d).toInt(); val h = (heightDp * d).toInt()
        val view: View = activity.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.WHITE) }.also { view.draw(it) }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

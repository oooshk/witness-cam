package com.oooshk.witnesscam

import android.location.Location
import java.io.File
import java.util.Locale

/** The GPS route of a recording, one `time_ms,lat,lon,accuracy_m` line per fix. */
object TrackLog {
    data class Point(val timeMs: Long, val lat: Double, val lon: Double, val accuracyM: Float)

    fun file(session: File) = File(session, "track.csv")

    fun append(session: File, loc: Location) {
        file(session).appendText(
            "%d,%.6f,%.6f,%.0f\n".format(Locale.US, System.currentTimeMillis(), loc.latitude, loc.longitude, loc.accuracy)
        )
    }

    /** The route, or for recordings made before routes were logged, the clips' own positions. */
    fun read(session: File): List<Point> {
        val logged = file(session).takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { line ->
            val f = line.split(',')
            if (f.size < 4) return@mapNotNull null
            Point(
                f[0].toLongOrNull() ?: return@mapNotNull null,
                f[1].toDoubleOrNull() ?: return@mapNotNull null,
                f[2].toDoubleOrNull() ?: return@mapNotNull null,
                f[3].toFloatOrNull() ?: 0f,
            )
        }
        if (logged.isNotEmpty()) return logged
        return ChunkStore.metas(session).mapNotNull { (_, m) ->
            val (lat, lon) = m.optString("location").split(',').mapNotNull { it.toDoubleOrNull() }
                .takeIf { it.size == 2 } ?: return@mapNotNull null
            Point(m.optLong("startedAtMs"), lat, lon, 0f)
        }.distinctBy { it.timeMs }
    }
}

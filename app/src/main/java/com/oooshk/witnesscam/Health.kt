package com.oooshk.witnesscam

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.io.File

/** Checks for things that could cut a recording short or keep it from uploading. */
object Health {
    enum class Warning { CLOUD_FULL, CLOUD_LOW, STORAGE_LOW, BATTERY_LOW }

    private const val BATTERY_LOW_PERCENT = 15
    private const val CLOUD_LOW_BYTES = 500_000_000L

    data class State(
        val batteryPercent: Int,
        val charging: Boolean,
        val freeStorageBytes: Long,
        /** Dropbox space left once everything waiting has uploaded; null if unknown. */
        val cloudFreeBytes: Long?,
        val cloudFull: Boolean,
    )

    fun warnings(s: State): List<Warning> = buildList {
        if (s.cloudFull) {
            add(Warning.CLOUD_FULL)
        } else if (s.cloudFreeBytes != null && s.cloudFreeBytes < CLOUD_LOW_BYTES) {
            add(Warning.CLOUD_LOW)
        }
        if (s.freeStorageBytes < CapturePolicy.STORAGE_LOW_BYTES) add(Warning.STORAGE_LOW)
        if (s.batteryPercent in 0..BATTERY_LOW_PERCENT && !s.charging) add(Warning.BATTERY_LOW)
    }

    fun check(context: Context): List<Warning> = warnings(state(context))

    fun state(context: Context): State {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val prefs = Prefs(context)
        val connected = Cloud.isConnected(context)
        return State(
            batteryPercent = if (level < 0 || scale <= 0) -1 else level * 100 / scale,
            charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            freeStorageBytes = freeStorage(context),
            cloudFreeBytes = if (connected) cloudFreeAfterPending(context) else null,
            cloudFull = connected && prefs.cloudFull,
        )
    }

    fun freeStorage(context: Context): Long = ChunkStore.root(context).usableSpace

    private fun cloudFreeAfterPending(context: Context): Long? {
        val space = Prefs(context).cloudSpace ?: return null
        val waiting = ChunkStore.sessions(context).sumOf { s -> ChunkStore.readyChunks(s).sumOf(File::length) }
        return (space.freeBytes - waiting).coerceAtLeast(0)
    }

    /** Whether footage could be uploading right now. */
    fun canUpload(context: Context): Boolean {
        val prefs = Prefs(context)
        if (!Cloud.isConnected(context) || prefs.cloudFull) return false
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!prefs.wifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    fun describe(context: Context, warning: Warning): String {
        val prefs = Prefs(context)
        val perMinute = CapturePolicy.bytesPerMinute(prefs.audioOnly, prefs.dualCamera)
        return when (warning) {
            Warning.CLOUD_FULL -> context.getString(R.string.warn_cloud_full)
            Warning.CLOUD_LOW ->
                context.getString(R.string.warn_cloud_low, (cloudFreeAfterPending(context) ?: 0) / perMinute)
            Warning.STORAGE_LOW -> context.getString(R.string.warn_storage_low, freeStorage(context) / perMinute)
            Warning.BATTERY_LOW -> context.getString(R.string.warn_battery_low, state(context).batteryPercent)
        }
    }
}

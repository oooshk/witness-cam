package com.oooshk.witnesscam

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.oooshk.witnesscam.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens the share sheet with the diagnostics report (for emailing/texting it to whoever helps). */
fun shareDiagnostics(activity: android.app.Activity) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "WitnessCam diagnostics")
        .putExtra(Intent.EXTRA_TEXT, Diagnostics.report(activity))
    activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share_details)))
}

/** Starts Dropbox sign-in; the calling screen completes it in onResume via [DropboxAuth.finishSignIn]. */
fun signInToDropbox(activity: android.app.Activity) {
    if (!DropboxAuth.available) {
        Toast.makeText(activity, R.string.dropbox_no_key, Toast.LENGTH_LONG).show()
        return
    }
    DropboxAuth.startSignIn(activity)
}

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private var startWhenPermitted = false
    private var startAudioOnly = false
    private var countdown: AlertDialog? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (startWhenPermitted && hasCorePermissions()) {
                startWhenPermitted = false
                RecordingService.start(this, startAudioOnly)
            } else if (!hasCorePermissions()) {
                startWhenPermitted = false
                Toast.makeText(this, R.string.error_permissions, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Allow starting a recording from the lock screen (e.g. via the Quick Settings tile).
        setShowWhenLocked(true)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)

        binding.recordButton.setOnClickListener {
            if (RecordingService.status.value.recording) {
                startActivity(PinActivity.stopIntent(this))
            } else {
                startRecording()
            }
        }
        binding.settingsButton.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.rightsButton.setOnClickListener { startActivity(Intent(this, RightsActivity::class.java)) }
        binding.reviewButton.setOnClickListener { startActivity(Intent(this, ReviewActivity::class.java)) }
        binding.cloudButton.setOnClickListener { signInToDropbox(this) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                RecordingService.status.collect { render(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    renderElapsed()
                    delay(1000)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val warnings = withContext(Dispatchers.IO) {
                        Health.check(this@MainActivity).map { Health.describe(this@MainActivity, it) }
                    }
                    binding.warningText.isVisible = warnings.isNotEmpty()
                    binding.warningText.text = warnings.joinToString("\n")
                    delay(10_000)
                }
            }
        }

        requestCorePermissions()
        // Not when Android recreates the screen (e.g. on rotation): that isn't a new request.
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == RecordingService.ACTION_START) {
            intent.action = null
            // A tap on a widget that was armed too long ago just opens the app.
            if (RecordWidgetProvider.consumeArmedTap(this, intent)) {
                startRecording(intent.getBooleanExtra(RecordingService.EXTRA_AUDIO_ONLY, false))
            }
        } else if (intent?.action == Intent.ACTION_MAIN && prefs.startOnOpen) {
            startAfterCountdown()
        }
    }

    /** "Start recording when the app opens": leaves a moment to cancel. */
    private fun startAfterCountdown() {
        val busy = RecordingService.status.value.recording || countdown != null
        // Reopening from the recent-apps list isn't a request to record.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (busy || fromRecents || !hasCorePermissions()) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.countdown_title)
            .setMessage(getString(R.string.countdown_message, COUNTDOWN_SECONDS))
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        countdown = dialog
        val job = lifecycleScope.launch {
            for (left in COUNTDOWN_SECONDS downTo 1) {
                dialog.setMessage(getString(R.string.countdown_message, left))
                delay(1000)
            }
            // Recording can only start while the app is on screen.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startRecording()
            dialog.dismiss()
        }
        dialog.setOnDismissListener {
            job.cancel()
            countdown = null
        }
    }

    override fun onStart() {
        super.onStart()
        RecordingService.setPreviewSurfaces(binding.preview.surfaceProvider, binding.frontPreview.surfaceProvider)
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        binding.settingsButton.isVisible = !locked
        binding.reviewButton.isVisible = !locked
        binding.cloudButton.isVisible = !locked && !Cloud.isConnected(this)
        RecordingService.notifyUploadProgress(this)
        if (Cloud.isConnected(this)) {
            lifecycleScope.launch(Dispatchers.IO) { Cloud.refreshSpace(this@MainActivity) }
        }
        // Opening the app is a good moment to push anything still waiting.
        if (Cloud.isConnected(this) && ChunkStore.pendingCount(this) > 0) {
            lifecycleScope.launch { UploadWorker.uploadNow(this@MainActivity) }
        }
        showCrashNoticeIfAny()
    }

    /** After a crash (or an automatic switch to one camera), explain and offer to share details. */
    private fun showCrashNoticeIfAny() {
        val crashed = Diagnostics.crashFile(this).exists()
        val dualOff = prefs.dualDisabledAfterCrash
        if (!crashed && !dualOff) return
        val message = buildString {
            append(getString(R.string.crash_message))
            if (dualOff) append("\n\n").append(getString(R.string.crash_dual_off))
        }
        fun dismiss() {
            Diagnostics.crashFile(this).delete()
            prefs.dualDisabledAfterCrash = false
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.crash_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.share_details) { _, _ ->
                shareDiagnostics(this)
                dismiss()
            }
            .setNegativeButton(R.string.close) { _, _ -> dismiss() }
            .show()
    }

    override fun onDestroy() {
        countdown?.dismiss()
        super.onDestroy()
    }

    override fun onStop() {
        RecordingService.setPreviewSurfaces(null, null)
        super.onStop()
    }

    private fun startRecording(audioOnly: Boolean = false) {
        startAudioOnly = audioOnly
        if (!hasCorePermissions()) {
            startWhenPermitted = true
            requestCorePermissions()
            return
        }
        if (!Cloud.isConnected(this)) {
            Toast.makeText(this, R.string.warn_cloud_not_connected, Toast.LENGTH_LONG).show()
        }
        RecordingService.start(this, audioOnly)
    }

    private fun render(status: RecorderStatus) {
        binding.recordButton.setImageResource(if (status.recording) R.drawable.ic_stop else R.drawable.ic_record)
        binding.recordButton.contentDescription = getString(if (status.recording) R.string.stop else R.string.record)
        binding.recordingDot.isVisible = status.recording
        binding.frontPreviewFrame.isVisible = status.recording && status.dualCamera
        binding.idleHint.isVisible = !status.recording
        if (status.recording) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        val cams = when {
            status.mode == CaptureMode.AUDIO -> getString(R.string.cams_audio)
            status.mode == CaptureMode.REAR_ONLY -> getString(R.string.cams_saving_storage)
            status.mode == CaptureMode.REDUCED -> getString(R.string.cams_weak_signal)
            status.dualCamera -> getString(R.string.cams_dual)
            else -> getString(R.string.cams_single)
        }
        binding.audioHint.isVisible = status.recording && status.mode == CaptureMode.AUDIO
        val uploads = if (status.pendingUploads == 0) {
            getString(R.string.status_uploaded)
        } else {
            resources.getQuantityString(R.plurals.notif_pending, status.pendingUploads, status.pendingUploads)
        }
        binding.statusText.text = if (status.recording) "$cams · $uploads" else uploads
        status.error?.let { binding.statusText.text = getString(R.string.error_prefix, it) }
    }

    private fun renderElapsed() {
        val status = RecordingService.status.value
        binding.elapsed.visibility = if (status.recording) View.VISIBLE else View.INVISIBLE
        if (status.recording) {
            val secs = (System.currentTimeMillis() - status.startedAtMs) / 1000
            binding.elapsed.text = "%02d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60)
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from approving access in Dropbox?
        if (DropboxAuth.finishSignIn(this)) {
            Toast.makeText(this, R.string.dropbox_connected, Toast.LENGTH_SHORT).show()
            binding.cloudButton.isVisible = false
            lifecycleScope.launch { UploadWorker.uploadNow(this@MainActivity) }
        }
    }

    private fun corePermissions() = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (prefs.contactList().isNotEmpty()) add(Manifest.permission.SEND_SMS)
    }

    private fun neededPermissions() = listOfNotNull(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.CAMERA.takeUnless { startAudioOnly || prefs.audioOnly },
    )

    private fun hasCorePermissions() = neededPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestCorePermissions() {
        val missing = corePermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    private companion object {
        const val COUNTDOWN_SECONDS = 3
    }
}

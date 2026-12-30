package com.oooshk.witnesscam

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.oooshk.witnesscam.databinding.ActivityIncidentBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Notes about a recording, and the PDF report made from them. */
class IncidentActivity : AppCompatActivity() {
    private lateinit var binding: ActivityIncidentBinding
    private var session: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIncidentBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val dir = File(intent.getStringExtra(EXTRA_DIR).orEmpty())
        if (!dir.isDirectory) {
            finish()
            return
        }
        session = dir
        if (savedInstanceState == null) binding.notes.setText(IncidentNotes.read(dir))
        binding.openReport.setOnClickListener { createReport(dir, share = false) }
        binding.shareReport.setOnClickListener { createReport(dir, share = true) }
    }

    /** Notes save themselves, so leaving the screen can't lose them. */
    override fun onPause() {
        super.onPause()
        saveNotes()
    }

    private fun saveNotes() {
        session?.takeIf { it.isDirectory }?.let { IncidentNotes.save(it, binding.notes.text.toString()) }
    }

    private fun createReport(dir: File, share: Boolean) {
        saveNotes()
        setBusy(true)
        lifecycleScope.launch {
            try {
                val pdf = withContext(Dispatchers.IO) { IncidentReport(this@IncidentActivity, dir).create() }
                open(pdf, share)
            } catch (e: Exception) {
                Diagnostics.log(this@IncidentActivity, "Creating the incident report failed", e)
                Toast.makeText(this@IncidentActivity, R.string.report_failed, Toast.LENGTH_LONG).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.progress.isVisible = busy
        binding.openReport.isEnabled = !busy
        binding.shareReport.isEnabled = !busy
    }

    private fun open(pdf: File, share: Boolean) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", pdf)
        val intent = if (share) {
            val send = Intent(Intent.ACTION_SEND).setType(PDF).putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, pdf.nameWithoutExtension)
            send.clipData = android.content.ClipData.newRawUri(null, uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Intent.createChooser(send, getString(R.string.report_share))
        } else {
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, PDF)
        }
        try {
            startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.report_no_viewer, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val EXTRA_DIR = "dir"
        private const val PDF = "application/pdf"
    }
}

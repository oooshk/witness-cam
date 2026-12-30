package com.oooshk.witnesscam

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.oooshk.witnesscam.databinding.ActivityRightsBinding

/** General know-your-rights reminders for a traffic stop, with links to the ACLU's own pages. */
class RightsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityRightsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.acluRecording.setOnClickListener {
            open("https://www.aclu.org/know-your-rights/recording-and-documenting-police-and-federal-agents")
        }
        binding.acluStopped.setOnClickListener { open("https://www.aclu.org/know-your-rights/stopped-by-police") }
        binding.acluState.setOnClickListener { open("https://www.aclu.org/affiliates") }
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }
}

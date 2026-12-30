package com.oooshk.witnesscam

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telephony.TelephonyManager
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.oooshk.witnesscam.databinding.ActivityRightsBinding

/**
 * General know-your-rights reminders for a police stop. UK and US rules contradict each other in
 * places, so only one country is ever shown at a time.
 */
class RightsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityRightsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fun show(countryButton: Int) {
            binding.uk.isVisible = countryButton == R.id.country_uk
            binding.us.isVisible = countryButton == R.id.country_us
        }
        binding.country.addOnButtonCheckedListener { _, id, checked -> if (checked) show(id) }
        binding.country.check(if (isInUk()) R.id.country_uk else R.id.country_us)
        show(binding.country.checkedButtonId)

        mapOf(
            binding.ukLinkDriving to "https://www.gov.uk/stopped-by-police-while-driving-your-rights",
            binding.ukLinkSearch to "https://www.gov.uk/police-powers-to-stop-and-search-your-rights",
            binding.ukLinkArrest to "https://www.gov.uk/arrested-your-rights",
            binding.ukLinkScotland to "https://www.gov.scot/publications/guide-stop-search-scotland/",
            binding.ukLinkNi to "https://www.nidirect.gov.uk/articles/stop-and-search",
            binding.acluRecording to
                "https://www.aclu.org/know-your-rights/recording-and-documenting-police-and-federal-agents",
            binding.acluStopped to "https://www.aclu.org/know-your-rights/stopped-by-police",
            binding.acluState to "https://www.aclu.org/affiliates",
        ).forEach { (button: View, url) -> button.setOnClickListener { open(url) } }
    }

    /** Where the phone is now, going by its mobile network, or else its region setting. */
    private fun isInUk(): Boolean {
        val phone = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager?
        val country = phone?.networkCountryIso.orEmpty().ifEmpty { resources.configuration.locales[0].country }
        return country.equals("GB", ignoreCase = true)
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }
}

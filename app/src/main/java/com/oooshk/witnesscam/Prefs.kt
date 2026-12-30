package com.oooshk.witnesscam

import android.content.Context

/** Thin wrapper over SharedPreferences for the user's settings. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("witnesscam", Context.MODE_PRIVATE)

    /** Length of each recorded chunk. Shorter chunks reach the cloud sooner. */
    var segmentSeconds: Int
        get() = sp.getInt("segment_seconds", 10)
        set(v) = sp.edit().putInt("segment_seconds", v.coerceIn(5, 60)).apply()

    /** Also record the front camera (to separate files) when the phone supports it. */
    var dualCamera: Boolean
        get() = sp.getBoolean("dual_camera", true)
        set(v) = sp.edit().putBoolean("dual_camera", v).commit().let { }

    /** The home-screen widget needs a confirming second tap. */
    var widgetDoubleTap: Boolean
        get() = sp.getBoolean("widget_double_tap", true)
        set(v) = sp.edit().putBoolean("widget_double_tap", v).apply()

    /** While in the future, the widget is armed and the next tap acts. */
    var widgetArmedUntilMs: Long
        get() = sp.getLong("widget_armed_until", 0)
        set(v) = sp.edit().putLong("widget_armed_until", v).apply()

    /** Set while a dual-camera recording is starting up; still set after a crash means it failed. */
    var dualAttemptActive: Boolean
        get() = sp.getBoolean("dual_attempt_active", false)
        set(v) = sp.edit().putBoolean("dual_attempt_active", v).commit().let { }

    /** Dual camera was switched off automatically; tell the user once. */
    var dualDisabledAfterCrash: Boolean
        get() = sp.getBoolean("dual_disabled_after_crash", false)
        set(v) = sp.edit().putBoolean("dual_disabled_after_crash", v).commit().let { }

    /** Off by default so recordings can be reviewed on the phone. */
    var deleteAfterUpload: Boolean
        get() = sp.getBoolean("delete_after_upload", false)
        set(v) = sp.edit().putBoolean("delete_after_upload", v).apply()

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", false)
        set(v) = sp.edit().putBoolean("wifi_only", v).apply()

    data class Contact(val name: String, val number: String)

    /** People who get text alerts. Older versions stored comma-separated numbers; those are migrated. */
    var contacts: List<Contact>
        get() {
            val json = sp.getString("emergency_contacts_v2", null)
            if (json == null) {
                return (sp.getString("emergency_contacts", "") ?: "")
                    .split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                    .map { Contact("", it) }
            }
            val arr = org.json.JSONArray(json)
            return (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Contact(o.optString("name"), o.getString("number"))
            }
        }
        set(v) {
            val arr = org.json.JSONArray()
            v.forEach { arr.put(org.json.JSONObject().put("name", it.name).put("number", it.number)) }
            sp.edit().putString("emergency_contacts_v2", arr.toString()).remove("emergency_contacts").apply()
        }

    var alertMessage: String
        get() = sp.getString("alert_message", null)
            ?: "I've been stopped by police and am recording. Video is uploading to my Dropbox."
        // Blank resets to the default message.
        set(v) = sp.edit().apply { if (v.isBlank()) remove("alert_message") else putString("alert_message", v) }.apply()

    /** Set while the user is away approving access in Dropbox. */
    var dropboxSignInPending: Boolean
        get() = sp.getBoolean("dropbox_sign_in_pending", false)
        set(v) = sp.edit().putBoolean("dropbox_sign_in_pending", v).apply()

    var dropboxAccountName: String?
        get() = sp.getString("dropbox_account_name", null)
        set(v) = sp.edit().putString("dropbox_account_name", v).apply()

    var dropboxRefreshToken: String?
        get() = sp.getString("dropbox_refresh_token", null)
        set(v) = sp.edit().putString("dropbox_refresh_token", v).apply()

    var dropboxAccessToken: String?
        get() = sp.getString("dropbox_access_token", null)
        set(v) = sp.edit().putString("dropbox_access_token", v).apply()

    var dropboxAccessExpiryMs: Long
        get() = sp.getLong("dropbox_access_expiry", 0)
        set(v) = sp.edit().putLong("dropbox_access_expiry", v).apply()

    /** Why the last upload attempt failed, or null if the last one succeeded. */
    var lastUploadError: String?
        get() = sp.getString("last_upload_error", null)
        set(v) = sp.edit().putString("last_upload_error", v).apply()

    var lastUploadAtMs: Long
        get() = sp.getLong("last_upload_at", 0)
        set(v) = sp.edit().putLong("last_upload_at", v).apply()

    /** Dropbox space when last checked, or null if it never has been. */
    var cloudSpace: CloudSpace?
        get() = sp.getLong("cloud_total", -1).takeIf { it >= 0 }?.let { CloudSpace(sp.getLong("cloud_used", 0), it) }
        set(v) = sp.edit().apply {
            if (v == null) remove("cloud_total") else putLong("cloud_used", v.usedBytes).putLong("cloud_total", v.totalBytes)
        }.apply()

    /** Dropbox refused an upload because the account is full. */
    var cloudFull: Boolean
        get() = sp.getBoolean("cloud_full", false)
        set(v) = sp.edit().putBoolean("cloud_full", v).apply()

    /** Record sound only: far smaller, and useful in the dark or from a pocket. */
    var audioOnly: Boolean
        get() = sp.getBoolean("audio_only", false)
        set(v) = sp.edit().putBoolean("audio_only", v).apply()

    /** Lower the video quality when uploads can't keep up. */
    var adaptToSignal: Boolean
        get() = sp.getBoolean("adapt_to_signal", true)
        set(v) = sp.edit().putBoolean("adapt_to_signal", v).apply()

    /** When storage is nearly full, delete clips that are already in Dropbox. */
    var autoFreeStorage: Boolean
        get() = sp.getBoolean("auto_free_storage", false)
        set(v) = sp.edit().putBoolean("auto_free_storage", v).apply()

    /** Have an independent service certify when each clip existed. */
    var trustedTimestamps: Boolean
        get() = sp.getBoolean("trusted_timestamps", true)
        set(v) = sp.edit().putBoolean("trusted_timestamps", v).apply()

    /** Begin recording (after a short countdown) whenever the app is opened from its icon or by voice. */
    var startOnOpen: Boolean
        get() = sp.getBoolean("start_on_open", false)
        set(v) = sp.edit().putBoolean("start_on_open", v).apply()

    /** Text contacts again when recording stops. */
    var smsOnStop: Boolean
        get() = sp.getBoolean("sms_on_stop", true)
        set(v) = sp.edit().putBoolean("sms_on_stop", v).apply()

    /** While recording, text an updated location every N minutes (0 = off). */
    var locationUpdateMinutes: Int
        get() = sp.getInt("location_update_minutes", 0)
        set(v) = sp.edit().putInt("location_update_minutes", v.coerceIn(0, 120)).apply()

    /** Make the session's Dropbox folder viewable by link and text that link to contacts. */
    var shareFootageLink: Boolean
        get() = sp.getBoolean("share_footage_link", false)
        set(v) = sp.edit().putBoolean("share_footage_link", v).apply()

    val hasPin: Boolean get() = sp.contains("pin_hash")

    /** Accept fingerprint/face instead of typing the PIN. */
    var biometricUnlock: Boolean
        get() = sp.getBoolean("biometric_unlock", false)
        set(v) = sp.edit().putBoolean("biometric_unlock", v).apply()

    /** Stores a salted PBKDF2 hash of [pin]; a blank pin removes protection. */
    fun setPin(pin: String) {
        if (pin.isBlank()) {
            sp.edit().remove("pin_hash").remove("pin_salt").apply()
            return
        }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        sp.edit()
            .putString("pin_salt", salt.b64())
            .putString("pin_hash", hashPin(pin, salt).b64())
            .apply()
    }

    fun checkPin(pin: String): Boolean {
        val salt = sp.getString("pin_salt", null)?.unb64() ?: return true
        val expected = sp.getString("pin_hash", null)?.unb64() ?: return true
        return java.security.MessageDigest.isEqual(hashPin(pin, salt), expected)
    }

    /** Wrong-PIN lockout state, persisted so restarting the app doesn't reset it. */
    var pinFailures: Int
        get() = sp.getInt("pin_failures", 0)
        set(v) = sp.edit().putInt("pin_failures", v).apply()

    var pinLockedUntilMs: Long
        get() = sp.getLong("pin_locked_until", 0)
        set(v) = sp.edit().putLong("pin_locked_until", v).apply()

    private fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun ByteArray.b64() = android.util.Base64.encodeToString(this, android.util.Base64.NO_WRAP)
    private fun String.unb64() = android.util.Base64.decode(this, android.util.Base64.NO_WRAP)

    fun contactList(): List<String> = contacts.map { it.number }
}

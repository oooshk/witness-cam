package com.oooshk.witnesscam

import org.json.JSONObject
import java.io.File
import java.util.Date

/**
 * Independent proof of when footage existed. Clips are stamped in small batches: `proof_0001.txt`
 * lists clip hashes in `sha256sum` format and `proof_0001.tsr` is a timestamp authority's signed
 * answer for that list, so anyone can check both with standard tools.
 */
class TimestampProofs(private val client: TimestampClient = TimestampClient()) {

    /** Stamps every hashed clip that has no proof yet. Returns false if there was nothing to do. */
    fun stampPending(session: File): Boolean {
        val pending = ChunkStore.metas(session).filter { (_, m) -> m.optString("sha256").isNotEmpty() && !m.has("proof") }
        if (pending.isEmpty()) return false

        val number = (session.listFiles { f -> TSR.matches(f.name) }?.size ?: 0) + 1
        val name = "proof_%04d".format(number)
        val list = pending.joinToString("") { (_, m) -> "${m.getString("sha256")}  ${m.getString("file")}\n" }
        val token = client.stamp(list.toByteArray())

        File(session, "$name.txt").writeText(list)
        File(session, "$name.tsr").writeBytes(token.encoded)
        for ((file, meta) in pending) {
            meta.put("proof", name).put("provenAtMs", token.timeMs).put("provenBy", token.authority)
            ChunkStore.replaceText(file, meta.toString())
        }
        return true
    }

    companion object {
        private val TSR = Regex("""proof_\d+\.tsr""")
        private val PROOF = Regex("""proof_\d+\.(txt|tsr)""")

        fun files(session: File): List<File> =
            session.listFiles { f -> PROOF.matches(f.name) }?.sortedBy { it.name } ?: emptyList()

        fun describe(meta: JSONObject): String? {
            val at = meta.optLong("provenAtMs").takeIf { it > 0 } ?: return null
            return "${meta.optString("provenBy")} at ${UTC.get()!!.format(Date(at))}"
        }

        private val UTC = object : ThreadLocal<java.text.SimpleDateFormat>() {
            override fun initialValue() = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        }
    }
}

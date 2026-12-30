package com.oooshk.witnesscam

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponse
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Gets RFC 3161 timestamps: an independent authority signs "this hash existed at this time".
 * Only the hash is sent, never any footage.
 */
class TimestampClient(private val urls: List<String> = SERVICES) {
    class Token(val encoded: ByteArray, val timeMs: Long, val authority: String)

    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Stamps [data] with the first service that gives a valid answer. Blocking. */
    fun stamp(data: ByteArray): Token {
        var last: Exception? = null
        for (url in urls) {
            try {
                return request(url, data)
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("No timestamp service answered: ${last?.message}", last)
    }

    private fun request(url: String, data: ByteArray): Token {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        val query = TimeStampRequestGenerator().apply { setCertReq(true) }
            .generate(NISTObjectIdentifiers.id_sha256, digest, BigInteger(64, SecureRandom()))
        val req = Request.Builder().url(url)
            .post(query.encoded.toRequestBody("application/timestamp-query".toMediaType()))
            .build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} from $url")
            resp.body!!.bytes()
        }
        val response = TimeStampResponse(body)
        // Checks that the answer is for our hash and our nonce.
        response.validate(query)
        val token = response.timeStampToken ?: throw IOException("Refused by $url: ${response.statusString}")
        verifySignature(token)
        return Token(body, token.timeStampInfo.genTime.time, url.substringAfter("://").substringBefore('/'))
    }

    private fun verifySignature(token: org.bouncycastle.tsp.TimeStampToken) {
        @Suppress("UNCHECKED_CAST")
        val signer = token.certificates.getMatches(
            token.sid as org.bouncycastle.util.Selector<org.bouncycastle.cert.X509CertificateHolder>
        ).firstOrNull() ?: throw IOException("Timestamp has no signing certificate")
        val cert = JcaX509CertificateConverter().getCertificate(signer)
        token.validate(JcaSimpleSignerInfoVerifierBuilder().build(cert))
    }

    companion object {
        /** HTTPS only. Sectigo is a commercial certificate authority; FreeTSA is the fallback. */
        val SERVICES = listOf("https://timestamp.sectigo.com", "https://freetsa.org/tsr")
    }
}

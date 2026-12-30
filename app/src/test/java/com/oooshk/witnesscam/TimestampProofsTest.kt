package com.oooshk.witnesscam

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder
import org.bouncycastle.operator.DefaultDigestAlgorithmIdentifierFinder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponseGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.util.Date

/** Runs against a miniature timestamp authority, so no network is needed. */
@RunWith(RobolectricTestRunner::class)
class TimestampProofsTest {
    private val stampTime = Date(1_790_000_000_000)
    private var tamper: (TimeStampRequest) -> TimeStampRequest = { it }
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/down") return MockResponse().setResponseCode(503)
                return MockResponse().setBody(Buffer().write(answer(tamper(TimeStampRequest(request.body.readByteArray())))))
            }
        }
    }
    private val session = ChunkStore.newSessionDir(ApplicationProvider.getApplicationContext<Context>(), "s")
    private val proofs = TimestampProofs(TimestampClient(listOf(server.url("/tsr").toString())))

    @After fun stop() = server.shutdown()

    private fun clip(n: Int, sha: String?) = File(session, "seg_%04d_rear.mp4".format(n)).also {
        ChunkStore.writeMeta(it, JSONObject().put("file", it.name).apply { sha?.let { h -> put("sha256", h) } })
    }

    @Test fun stampsNewClipsInOneBatchAndOnlyOnce() {
        clip(1, "aa"); clip(2, "bb"); val unhashed = clip(3, null)
        assertTrue(proofs.stampPending(session))
        assertEquals("aa  seg_0001_rear.mp4\nbb  seg_0002_rear.mp4\n", File(session, "proof_0001.txt").readText())
        assertEquals(stampTime.time, ChunkStore.readMeta(clipFile(1)).getLong("provenAtMs"))
        assertFalse(ChunkStore.readMeta(unhashed).has("proof"))
        assertFalse(proofs.stampPending(session))

        clip(3, "cc")
        assertTrue(proofs.stampPending(session))
        assertEquals("cc  seg_0003_rear.mp4\n", File(session, "proof_0002.txt").readText())
        assertEquals(4, TimestampProofs.files(session).size)
    }

    @Test fun rejectsAnAnswerForDifferentFootage() {
        tamper = { TimeStampRequestGenerator().apply { setCertReq(true) }.generate(TSPAlgorithms.SHA256, ByteArray(32), it.nonce) }
        clip(1, "aa")
        assertThrows(IOException::class.java) { proofs.stampPending(session) }
        assertTrue(TimestampProofs.files(session).isEmpty())
        assertFalse(ChunkStore.readMeta(clipFile(1)).has("proof"))
    }

    @Test fun rejectsAReplayedAnswer() {
        tamper = { TimeStampRequestGenerator().apply { setCertReq(true) }.generate(TSPAlgorithms.SHA256, it.messageImprintDigest, BigInteger.ONE) }
        assertThrows(IOException::class.java) { TimestampClient(listOf(server.url("/tsr").toString())).stamp(byteArrayOf(1)) }
    }

    @Test fun fallsBackToTheNextService() {
        val client = TimestampClient(listOf(server.url("/down").toString(), server.url("/tsr").toString()))
        assertEquals(stampTime.time, client.stamp(byteArrayOf(1)).timeMs)
    }

    /** Set LIVE_TIMESTAMP_OUT to a folder to check the real services and keep their answers. */
    @Test fun realServicesAnswer() {
        val out = System.getenv("LIVE_TIMESTAMP_OUT")
        assumeTrue(out != null)
        TimestampClient.SERVICES.forEachIndexed { i, url ->
            val token = TimestampClient(listOf(url)).stamp("hello".toByteArray())
            assertTrue(Math.abs(token.timeMs - System.currentTimeMillis()) < 300_000)
            File(out!!, "live$i.tsr").writeBytes(token.encoded)
        }
    }

    private fun clipFile(n: Int) = File(session, "seg_%04d_rear.mp4".format(n))

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val signer = JcaContentSignerBuilder("SHA256withRSA").build(keys.private)
    private val cert = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(
            X500Name("CN=Test TSA"), BigInteger.ONE, Date(0), Date(4_000_000_000_000), X500Name("CN=Test TSA"), keys.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping)).build(signer)
    )

    private fun answer(request: TimeStampRequest): ByteArray {
        val digests = JcaDigestCalculatorProviderBuilder().build()
        val tokens = TimeStampTokenGenerator(
            JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withRSA", keys.private, cert),
            digests.get(DefaultDigestAlgorithmIdentifierFinder().find("SHA-256")), ASN1ObjectIdentifier("1.2.3"),
        ).apply { addCertificates(JcaCertStore(listOf(cert))) }
        return TimeStampResponseGenerator(tokens, TSPAlgorithms.ALLOWED).generate(request, BigInteger.TEN, stampTime).encoded
    }
}

package com.scrcpy.remote.scrcpy

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

data class DirectBridgeIdentity(
    val sslContext: SSLContext,
    val certFingerprintSha256: String,
)

object DirectBridgeTls {
    private val random = SecureRandom()

    fun generateAuthSecret(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun generatePin(): String = "%06d".format(random.nextInt(1_000_000))

    fun generateServerIdentity(): DirectBridgeIdentity {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(java.security.spec.ECGenParameterSpec("secp256r1"), random)
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + 7L * 24 * 60 * 60 * 1000L)
        val subject = X500Name("CN=scrcpy-watch-host")
        val certHolder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger(64, random).abs().max(BigInteger.ONE),
            notBefore,
            notAfter,
            subject,
            kp.public,
        ).build(JcaContentSignerBuilder("SHA256withECDSA").build(kp.private))

        val cert = JcaX509CertificateConverter().getCertificate(certHolder)
        val fingerprint = sha256Hex(cert.encoded)

        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("bridge", kp.private, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, CharArray(0))
        }
        val ctx = createTlsContext()
        ctx.init(kmf.keyManagers, null, random)
        return DirectBridgeIdentity(ctx, fingerprint)
    }

    fun createClientSslContext(expectedFingerprintSha256: String?): SSLContext {
        val tm = object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = verify(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = verify(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = verify(chain)

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

            private fun verify(chain: Array<out X509Certificate>?) {
                val cert = chain?.firstOrNull() ?: throw CertificateException("Empty server certificate chain")
                val expected = expectedFingerprintSha256?.takeIf { it.isNotBlank() } ?: return
                val actual = sha256Hex(cert.encoded)
                if (!actual.equals(expected, ignoreCase = true)) {
                    throw CertificateException("Watch Host certificate fingerprint mismatch")
                }
            }
        }
        return createTlsContext().apply {
            init(null, arrayOf(tm), random)
        }
    }

    private fun createTlsContext(): SSLContext = runCatching {
        SSLContext.getInstance("TLSv1.3")
    }.getOrElse {
        SSLContext.getInstance("TLS")
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

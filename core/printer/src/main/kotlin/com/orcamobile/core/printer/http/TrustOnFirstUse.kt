package com.orcamobile.core.printer.http

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** The certificate each printer showed first, by host: what it must keep showing. */
interface CertificatePins {
    fun pinned(host: String): String?

    fun pin(host: String, fingerprint: String)
}

/** [CertificatePins] in the app's private preferences. */
@Singleton
internal class PreferenceCertificatePins @Inject constructor(@ApplicationContext context: Context) : CertificatePins {
    private val prefs = context.getSharedPreferences("printer_certificates", Context.MODE_PRIVATE)

    override fun pinned(host: String): String? = prefs.getString(host, null)

    override fun pin(host: String, fingerprint: String) {
        prefs.edit().putString(host, fingerprint).apply()
    }
}

/**
 * Trust on first use, as SSH does with host keys: printers on the local network
 * present certificates no public authority signed (Bambu's are signed by its own
 * CA, which the app doesn't carry). The first certificate a host shows is
 * remembered; a different one later is refused, so nobody on the network can
 * stand in for the printer and learn its access code.
 */
internal class TrustOnFirstUse(private val host: String, private val pins: CertificatePins) : X509TrustManager {

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("The printer sent no certificate")
        val fingerprint = fingerprint(leaf)
        val pinned = pins.pinned(host)
        when {
            pinned == null -> pins.pin(host, fingerprint)
            pinned != fingerprint -> throw CertificateException(
                "The printer at $host shows a different certificate than before. If it was reset or replaced, remove it and add it again.",
            )
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    /** Sockets that trust [host] this way; one context per host keeps TLS sessions to resume (FTPS data connections need that). */
    fun socketFactory(): SSLSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@TrustOnFirstUse), SecureRandom()) }.socketFactory

    internal companion object {
        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }
    }
}

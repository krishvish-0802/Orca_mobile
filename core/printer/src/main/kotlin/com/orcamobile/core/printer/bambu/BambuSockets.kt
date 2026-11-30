package com.orcamobile.core.printer.bambu

import com.orcamobile.core.printer.http.CertificatePins
import com.orcamobile.core.printer.http.TrustOnFirstUse
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * TLS connections to one Bambu printer, on the phone's Wi-Fi ([plain] binds
 * them there), trusting the certificate it showed first ([TrustOnFirstUse]).
 */
internal class BambuSockets(val host: String, private val plain: SocketFactory, pins: CertificatePins) {
    /** One factory for every connection, so TLS sessions can be resumed. */
    private val tls: SSLSocketFactory = TrustOnFirstUse(host, pins).socketFactory()

    fun open(port: Int, timeoutMillis: Int = CONNECT_MILLIS): SSLSocket {
        val socket = connectPlain(port, timeoutMillis)
        try {
            return secure(socket, port)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    /** A plain connection on the Wi-Fi, to be secured with [secure] once the server expects it. */
    fun connectPlain(port: Int, timeoutMillis: Int = CONNECT_MILLIS): Socket {
        val socket = plain.createSocket()
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMillis)
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    /**
     * Wraps a connected socket in TLS as if it went to [sessionPort]: naming the
     * control connection's port lets the data connection resume its session,
     * which the printer's FTP server requires.
     */
    fun secure(socket: Socket, sessionPort: Int): SSLSocket =
        (tls.createSocket(socket, host, sessionPort, true) as SSLSocket).apply {
            useClientMode = true
            soTimeout = READ_MILLIS
            startHandshake()
        }

    internal companion object {
        const val CONNECT_MILLIS = 5_000
        const val READ_MILLIS = 15_000
    }
}

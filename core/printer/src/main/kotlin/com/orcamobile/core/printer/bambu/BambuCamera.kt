package com.orcamobile.core.printer.bambu

import com.orcamobile.core.model.CameraFeed
import com.orcamobile.core.printer.http.CertificatePins
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.net.SocketFactory

/**
 * The camera of Bambu's P1 and A1 series: JPEG frames over TLS on port 6000,
 * after an 80-byte sign-in ("bblp" and the access code), each frame behind a
 * 16-byte header whose first four bytes (little-endian) give its size.
 */
internal class BambuCamera @Inject constructor(private val pins: CertificatePins) {

    /** Frames from [feed], for as long as they're collected. [plain] puts the connection on the Wi-Fi. */
    fun frames(feed: CameraFeed.Socket, plain: SocketFactory): Flow<ByteArray> = flow {
        BambuSockets(feed.host, plain, pins).open(feed.port).use { socket ->
            socket.soTimeout = READ_MILLIS
            socket.getOutputStream().apply {
                write(signIn(feed.user, feed.password))
                flush()
            }
            val input = DataInputStream(socket.getInputStream().buffered())
            val header = ByteArray(HEADER_BYTES)
            while (currentCoroutineContext().isActive) {
                input.readFully(header)
                val size = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (size <= 0 || size > MAX_FRAME_BYTES) throw IOException("The camera sent a frame of $size bytes")
                val frame = ByteArray(size)
                input.readFully(frame)
                emit(frame)
            }
        }
    }

    internal companion object {
        const val PROTOCOL = "bambu-jpeg"
        const val PORT = 6000
        private const val HEADER_BYTES = 16
        private const val MAX_FRAME_BYTES = 8 * 1024 * 1024
        private const val READ_MILLIS = 15_000
        private const val FIELD_BYTES = 32

        /** The sign-in packet: 0x40, 0x3000, two zeros (little-endian ints), then the user and password in 32 bytes each. */
        fun signIn(user: String, password: String): ByteArray = ByteBuffer.allocate(16 + 2 * FIELD_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x40)
            putInt(0x3000)
            putInt(0)
            putInt(0)
            put(user.toByteArray(Charsets.US_ASCII).copyOf(FIELD_BYTES))
            put(password.toByteArray(Charsets.US_ASCII).copyOf(FIELD_BYTES))
        }.array()
    }
}

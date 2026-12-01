package com.orcamobile.core.printer.bambu

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/**
 * Just enough MQTT 3.1.1 for a printer's own broker: connect with a user and
 * password, subscribe, publish at QoS 0, and ping. Blocking; one thread reads
 * ([read]) while others may write.
 */
internal class MqttSession(private val socket: Socket) : AutoCloseable {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output: OutputStream = socket.getOutputStream()
    private var nextPacketId = 1

    /** A packet from the broker. */
    sealed interface Packet {
        data class Message(val topic: String, val payload: ByteArray) : Packet

        data object Pong : Packet

        /** Anything this client doesn't act on (SUBACK…). */
        data class Other(val type: Int) : Packet
    }

    fun connect(clientId: String, user: String, password: String, keepAliveSeconds: Int) {
        val body = ByteArrayOutputStream().apply {
            writeString("MQTT")
            write(PROTOCOL_LEVEL)
            write(FLAG_USER or FLAG_PASSWORD or FLAG_CLEAN_SESSION)
            write(keepAliveSeconds shr 8)
            write(keepAliveSeconds and 0xFF)
            writeString(clientId)
            writeString(user)
            writeString(password)
        }.toByteArray()
        send(CONNECT, body)
        val (type, payload) = readRaw()
        if (type != CONNACK || payload.size < 2) throw IOException("The printer answered the sign-in with something else")
        when (val code = payload[1].toInt()) {
            0 -> Unit
            4, 5 -> throw IOException("The printer refused the access code")
            else -> throw IOException("The printer refused the connection (MQTT code $code)")
        }
    }

    fun subscribe(topic: String) {
        val id = nextPacketId++
        val body = ByteArrayOutputStream().apply {
            write(id shr 8)
            write(id and 0xFF)
            writeString(topic)
            write(0)
        }.toByteArray()
        send(SUBSCRIBE, body)
    }

    fun publish(topic: String, payload: ByteArray) {
        val body = ByteArrayOutputStream().apply {
            writeString(topic)
            write(payload)
        }.toByteArray()
        send(PUBLISH, body)
    }

    fun ping() = send(PINGREQ, ByteArray(0))

    /** The next packet; blocks until one comes. */
    fun read(): Packet {
        val (type, body) = readRaw()
        return when (type shr 4) {
            PUBLISH shr 4 -> {
                val length = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                val topic = String(body, 2, length, Charsets.UTF_8)
                var offset = 2 + length
                // QoS 1 and 2 carry a packet id; the printer publishes at 0.
                if ((type shr 1) and 0x03 != 0) offset += 2
                Packet.Message(topic, body.copyOfRange(offset, body.size))
            }
            PINGRESP shr 4 -> Packet.Pong
            else -> Packet.Other(type shr 4)
        }
    }

    override fun close() {
        runCatching { send(DISCONNECT, ByteArray(0)) }
        runCatching { socket.close() }
    }

    @Synchronized
    private fun send(header: Int, body: ByteArray) {
        val packet = ByteArrayOutputStream(body.size + 5)
        packet.write(header)
        encodeLength(body.size, packet)
        packet.write(body)
        output.write(packet.toByteArray())
        output.flush()
    }

    private fun readRaw(): Pair<Int, ByteArray> {
        val type = input.read()
        if (type < 0) throw EOFException("The printer closed the connection")
        val length = decodeLength(input)
        val body = ByteArray(length)
        input.readFully(body)
        return type to body
    }

    private fun ByteArrayOutputStream.writeString(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        write(bytes.size shr 8)
        write(bytes.size and 0xFF)
        write(bytes)
    }

    internal companion object {
        const val CONNECT = 0x10
        const val CONNACK = 0x20
        const val PUBLISH = 0x30
        const val SUBSCRIBE = 0x82
        const val PINGREQ = 0xC0
        const val PINGRESP = 0xD0
        const val DISCONNECT = 0xE0
        private const val PROTOCOL_LEVEL = 4
        private const val FLAG_USER = 0x80
        private const val FLAG_PASSWORD = 0x40
        private const val FLAG_CLEAN_SESSION = 0x02

        /** MQTT's variable-length "remaining length". */
        fun encodeLength(value: Int, out: OutputStream) {
            var rest = value
            do {
                var digit = rest % 128
                rest /= 128
                if (rest > 0) digit = digit or 0x80
                out.write(digit)
            } while (rest > 0)
        }

        fun decodeLength(input: InputStream): Int {
            var value = 0
            var multiplier = 1
            repeat(4) {
                val digit = input.read()
                if (digit < 0) throw EOFException("The printer closed the connection")
                value += (digit and 0x7F) * multiplier
                if (digit and 0x80 == 0) return value
                multiplier *= 128
            }
            throw IOException("Malformed MQTT packet length")
        }
    }
}

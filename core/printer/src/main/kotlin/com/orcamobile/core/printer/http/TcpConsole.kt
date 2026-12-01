package com.orcamobile.core.printer.http

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import javax.net.SocketFactory

/**
 * G-code over a plain TCP connection, as desktop OrcaSlicer's TCPConsole: each
 * command is sent with a newline and answered by lines until one reads "ok";
 * data is sent as is, without waiting. For MKS Wi-Fi modules and Flashforge's
 * older protocol.
 */
internal class TcpConsole(
    private val host: String,
    private val port: Int,
    private val sockets: SocketFactory,
    private val connectTimeoutMillis: Int = 5_000,
    private val readTimeoutMillis: Int = 10_000,
) {
    sealed interface Message {
        /** A command: sent with a newline, then answered up to "ok". */
        data class Command(val text: String) : Message

        /** Raw bytes, sent without waiting for an answer. */
        class Data(val bytes: ByteArray, val offset: Int = 0, val length: Int = bytes.size) : Message
    }

    /**
     * Sends [messages] in order over one connection, [gapMillis] apart, and
     * returns what the commands were answered (the lines before each "ok").
     */
    suspend fun run(messages: List<Message>, gapMillis: Long = 0, onSent: (Int) -> Unit = {}): List<String> = withContext(Dispatchers.IO) {
        val answers = mutableListOf<String>()
        try {
            sockets.createSocket().use { socket ->
                socket.connect(InetSocketAddress(host, port), connectTimeoutMillis)
                socket.soTimeout = readTimeoutMillis
                val output = socket.getOutputStream()
                val input = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                messages.forEachIndexed { index, message ->
                    if (gapMillis > 0) delay(gapMillis)
                    when (message) {
                        is Message.Command -> {
                            output.write((message.text + NEWLINE).toByteArray(Charsets.UTF_8))
                            output.flush()
                            val lines = StringBuilder()
                            while (true) {
                                val line = input.readLine() ?: throw IOException("$host closed the connection")
                                if (line.trim().equals(DONE, ignoreCase = true)) break
                                lines.appendLine(line.trim())
                            }
                            answers += lines.toString().trim()
                        }
                        is Message.Data -> {
                            output.write(message.bytes, message.offset, message.length)
                            output.flush()
                        }
                    }
                    onSent(index)
                }
            }
        } catch (e: SocketTimeoutException) {
            throw IOException("$host:$port didn't answer in time", e)
        }
        answers
    }

    private companion object {
        const val NEWLINE = "\n"
        const val DONE = "ok"
    }
}

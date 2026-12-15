package com.orcamobile.core.printer

import com.orcamobile.core.model.BuildPlateSide
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.printer.elegoo.ElegooLinkClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// runBlocking, not runTest: the WebSocket answers on real threads, and runTest's
// virtual clock would expire the session's timeouts while it waits for them.
class ElegooLinkClientTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun client(partAnswerMillis: Long = ElegooLinkClient.PART_ANSWER_MILLIS) = ElegooLinkClient(
        PrintHostConfig(PrintHostType.ELEGOO_LINK, server.hostName + ":" + server.port),
        http,
        sdcpPort = server.port,
        sdcpSettleMillis = 0,
        partAnswerMillis = partAnswerMillis,
        retryPauseMillis = 0,
    )

    private fun gcode(bytes: Int) = temp.newFile("cube.gcode").apply { writeBytes(Random(7).nextBytes(bytes)) }

    private val uploadOk = MockResponse().setBody("""{"code":"000000","messages":null,"data":{},"success":true}""")

    @Test
    fun `the connection test looks for an Elegoo page`() = runBlocking {
        server.enqueue(MockResponse().setBody("<html><title>ELEGOO Centauri Carbon</title></html>"))
        assertEquals("Elegoo printer (ElegooLink)", client().testConnection().getOrThrow().description)
        assertEquals("/", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("<html>Fluidd</html>"))
        assertTrue(client().testConnection().isFailure)
    }

    @Test
    fun `uploads in 1 MiB parts with the file's MD5, one id and the offsets`() = runBlocking {
        val file = gcode(2 * ElegooLinkClient.PART_BYTES + 1000)
        repeat(3) { server.enqueue(uploadOk) }
        var progress = 0L to 0L

        client().upload(file.path, "cube.gcode", startPrint = false) { sent, total -> progress = sent to total }.getOrThrow()

        val md5 = ElegooLinkClient.md5Hex(file)
        assertEquals(md5.uppercase(), md5)
        val parts = List(3) { server.takeRequest() }
        val bodies = parts.map { it.body.readUtf8() }
        assertEquals(1, bodies.map { field(it, "Uuid") }.toSet().size)
        parts.forEachIndexed { i, part ->
            assertEquals("/uploadFile/upload", part.path)
            val body = bodies[i]
            assertEquals("1", field(body, "Check"))
            assertEquals(md5, field(body, "S-File-MD5"))
            assertEquals((i.toLong() * ElegooLinkClient.PART_BYTES).toString(), field(body, "Offset"))
            assertEquals(file.length().toString(), field(body, "TotalSize"))
            assertTrue("filename=\"cube.gcode\"" in body)
        }
        assertEquals(file.length() to file.length(), progress)
    }

    @Test
    fun `each part is laid out as desktop OrcaSlicer's curl form, the file's bytes untouched`() = runBlocking {
        val file = gcode(ElegooLinkClient.PART_BYTES + 300)
        repeat(2) { server.enqueue(uploadOk) }
        client().upload(file.path, "Square pattern-Vase.gcode", startPrint = false).getOrThrow()

        val bytes = file.readBytes()
        listOf(0 until ElegooLinkClient.PART_BYTES, ElegooLinkClient.PART_BYTES until bytes.size).forEach { range ->
            val request = server.takeRequest()
            val boundary = request.getHeader("Content-Type").orEmpty().substringAfter("multipart/form-data; boundary=")
            assertTrue(boundary.isNotEmpty())
            val body = request.body.readByteArray()
            val text = String(body, Charsets.ISO_8859_1)
            // No per-part headers but the disposition and the file's type.
            assertTrue("Content-Length" !in text.substringBefore("Content-Type: application/octet-stream"))
            val fileHead = "Content-Disposition: form-data; name=\"File\"; filename=\"Square pattern-Vase.gcode\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n"
            val start = text.indexOf(fileHead) + fileHead.length
            val end = text.lastIndexOf("\r\n--$boundary--\r\n")
            assertTrue(start > fileHead.length && end == body.size - "\r\n--$boundary--\r\n".length)
            assertTrue(body.copyOfRange(start, end).contentEquals(bytes.copyOfRange(range.first, range.last + 1)))
            assertTrue(text.startsWith("--$boundary\r\nContent-Disposition: form-data; name=\"Check\"\r\n\r\n1\r\n"))
            assertEquals(body.size.toLong(), request.getHeader("Content-Length")?.toLong())
        }
    }

    @Test
    fun `reports what the printer says when it refuses a part`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"111111","messages":[{"field":"File","message":"No space"}]}"""))
        val error = client().upload(gcode(100).path, "cube.gcode", startPrint = false).exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("No space"), error?.message)
    }

    @Test
    fun `starts the print once the printer has checked the file`() = runBlocking {
        val printer = FakeSdcpPrinter(checkingRounds = 2, ack = 0)
        server.enqueue(uploadOk)
        server.enqueue(MockResponse().withWebSocketUpgrade(printer))

        val options = PrintStartOptions(timeLapse = true, heatedBedLeveling = false, plate = BuildPlateSide.SMOOTH)
        client().upload(gcode(100).path, "cube.gcode", startPrint = true, options = options).getOrThrow()

        assertEquals(3, printer.statusRequests)
        val start = printer.startRequests.single()
        assertEquals("/local/cube.gcode", start["Filename"]?.jsonPrimitive?.content)
        assertEquals(0, start["StartLayer"]?.jsonPrimitive?.int)
        assertEquals(1, start["Tlp_Switch"]?.jsonPrimitive?.int)
        assertEquals(0, start["Calibration_switch"]?.jsonPrimitive?.int)
        assertEquals(1, start["PrintPlatformType"]?.jsonPrimitive?.int)
    }

    @Test
    fun `explains a refused start`() = runBlocking {
        server.enqueue(uploadOk)
        server.enqueue(MockResponse().withWebSocketUpgrade(FakeSdcpPrinter(checkingRounds = 0, ack = 1)))
        val error = client().upload(gcode(100).path, "cube.gcode", startPrint = true).exceptionOrNull()
        assertTrue(error?.message.orEmpty().startsWith("The printer is busy"), error?.message)
    }

    @Test
    fun `an unanswered last part whose file arrived whole goes on to print`() = runBlocking {
        val file = gcode(ElegooLinkClient.PART_BYTES + 500)
        server.enqueue(uploadOk)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().withWebSocketUpgrade(FakeSdcpPrinter(0, 0, files = mapOf("other.gcode" to 9L, "cube.gcode" to file.length()))))
        val printer = FakeSdcpPrinter(checkingRounds = 0, ack = 0)
        server.enqueue(MockResponse().withWebSocketUpgrade(printer))

        client(partAnswerMillis = 300).upload(file.path, "cube.gcode", startPrint = true).getOrThrow()

        assertEquals("/local/cube.gcode", printer.startRequests.single()["Filename"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an unanswered last part whose file isn't there says where the upload stopped`() = runBlocking {
        val file = gcode(ElegooLinkClient.PART_BYTES + 500)
        server.enqueue(uploadOk)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        // Only part of it arrived.
        server.enqueue(MockResponse().withWebSocketUpgrade(FakeSdcpPrinter(0, 0, files = mapOf("cube.gcode" to 1000L))))

        val error = client(partAnswerMillis = 300).upload(file.path, "cube.gcode", startPrint = true).exceptionOrNull()

        assertTrue(error?.message.orEmpty().startsWith("The printer stopped answering the upload at 99%"), error?.message)
    }

    @Test
    fun `an unanswered middle part is sent again, then fails without asking the printer`() = runBlocking {
        repeat(ElegooLinkClient.PART_TRIES) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
        val error = client(partAnswerMillis = 300).upload(gcode(ElegooLinkClient.PART_BYTES + 500).path, "cube.gcode", startPrint = false)
            .exceptionOrNull()
        assertTrue(error?.message.orEmpty().startsWith("The printer stopped answering the upload at 0%"), error?.message)
        assertEquals(ElegooLinkClient.PART_TRIES, server.requestCount)
    }

    @Test
    fun `a dropped part is sent again at its offset and the upload goes on`() = runBlocking {
        val file = gcode(ElegooLinkClient.PART_BYTES + 500)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        repeat(2) { server.enqueue(uploadOk) }

        client().upload(file.path, "cube.gcode", startPrint = false).getOrThrow()

        val offsets = List(server.requestCount) { server.takeRequest() }.mapNotNull { request ->
            request.body.readUtf8().takeIf { it.isNotEmpty() }?.let { field(it, "Offset") }
        }
        // Only two answers were waiting after the dropped one: the first part went again.
        assertEquals(listOf("0", ElegooLinkClient.PART_BYTES.toString()), offsets.takeLast(2))
    }

    /** A multipart form field's value. */
    private fun field(body: String, name: String): String =
        Regex("name=\"${Regex.escape(name)}\"\\r\\n(?:[^\\r\\n]+\\r\\n)*\\r\\n([^\\r\\n]*)\\r\\n").find(body)?.groupValues?.get(1)
            ?: error("No field $name")

    /** The printer's SDCP side: reports "checking file" (8) for [checkingRounds] status requests, then idle. */
    private class FakeSdcpPrinter(
        private val checkingRounds: Int,
        private val ack: Int,
        private val files: Map<String, Long> = emptyMap(),
    ) : WebSocketListener() {
        @Volatile var statusRequests = 0
        val startRequests = CopyOnWriteArrayList<JsonObject>()

        override fun onMessage(webSocket: WebSocket, text: String) {
            val data = Json.parseToJsonElement(text).jsonObject.getValue("Data").jsonObject
            when (data.getValue("Cmd").jsonPrimitive.int) {
                0 -> {
                    statusRequests++
                    val status = if (statusRequests <= checkingRounds) 8 else 0
                    webSocket.send("""{"Status":{"CurrentStatus":[$status]},"Topic":"sdcp/status/X"}""")
                }
                258 -> {
                    val list = files.entries.joinToString(",") { (name, size) -> """{"name":"/local/$name","usedSize":$size,"type":1}""" }
                    webSocket.send("""{"Id":"x","Data":{"Cmd":258,"Data":{"Ack":0,"FileList":[$list]},"RequestID":"r"},"Topic":"sdcp/response/X"}""")
                }
                128 -> {
                    startRequests += data.getValue("Data").jsonObject
                    webSocket.send("""{"Id":"x","Data":{"Cmd":128,"Data":{"Ack":$ack},"RequestID":"r"},"Topic":"sdcp/response/X"}""")
                }
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = Unit

        // Finish the close handshake the client starts, so the server can shut down.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }
    }
}

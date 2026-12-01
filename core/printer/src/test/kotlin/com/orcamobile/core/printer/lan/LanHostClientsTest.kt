package com.orcamobile.core.printer.lan

import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.printer.creality.CrealityPrintClient
import com.orcamobile.core.printer.duet.DuetClient
import com.orcamobile.core.printer.esp3d.Esp3dClient
import com.orcamobile.core.printer.flashair.FlashAirClient
import com.orcamobile.core.printer.flashforge.FlashforgeClient
import com.orcamobile.core.printer.http.DigestAuthenticator
import com.orcamobile.core.printer.http.TcpConsole
import com.orcamobile.core.printer.prusalink.PrusaLinkClient
import com.orcamobile.core.printer.repetier.RepetierClient
import com.orcamobile.core.printer.ultimaker.GriffinHeader
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanHostClientsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val server = MockWebServer()
    private val http = OkHttpClient()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    @After
    fun tearDown() = server.shutdown()

    private fun serve(answer: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return answer(request)
            }
        }
        server.start()
    }

    private fun config(type: PrintHostType, apiKey: String? = null, user: String? = null, password: String? = null, device: String? = null) =
        PrintHostConfig(type, "${server.hostName}:${server.port}", apiKey, user, password, device)

    private fun gcode() = temp.newFile("cube.gcode").apply { writeText("G28\nG1 X10\n") }.path

    @Test
    fun `PrusaLink signs in by digest and uploads by PUT to the printer's storage`() = runBlocking {
        serve { request ->
            if (request.getHeader("Authorization") == null) {
                return@serve MockResponse().setResponseCode(401).addHeader("WWW-Authenticate", "Digest realm=\"Printer API\", nonce=\"abc\", qop=\"auth\"")
            }
            when (request.path) {
                "/api/version" -> MockResponse().setBody("""{"api":"2.0.0","server":"2.1.2","text":"PrusaLink","capabilities":{"upload-by-put":true}}""")
                "/api/v1/storage" -> MockResponse().setBody("""{"storage_list":[{"path":"/usb","name":"usb","read_only":false,"free_space":1000000,"available":true}]}""")
                else -> MockResponse().setResponseCode(201)
            }
        }
        val client = PrusaLinkClient(config(PrintHostType.PRUSA_LINK, user = "maker", password = "secret"), http)
        assertEquals("PrusaLink", client.testConnection().getOrThrow().description)
        assertTrue(client.upload(gcode(), "my cube.gcode", startPrint = true).isSuccess)
        val put = requests.last()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/files/usb/my%20cube.gcode", put.path)
        assertEquals("?1", put.getHeader("Print-After-Upload"))
        val auth = put.getHeader("Authorization")!!
        assertTrue(auth.startsWith("Digest username=\"maker\", realm=\"Printer API\", nonce=\"abc\""), auth)
    }

    @Test
    fun `PrusaLink refuses a host that is something else`() = runBlocking {
        serve { MockResponse().setBody("""{"api":"0.1","text":"OctoPi 1.0"}""") }
        val error = PrusaLinkClient(config(PrintHostType.PRUSA_LINK, apiKey = "k"), http).testConnection().exceptionOrNull()
        assertEquals("Mismatched type of print host: OctoPi 1.0", error?.message)
    }

    @Test
    fun `Duet connects with its password, uploads and starts with M32`() = runBlocking {
        serve { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/rr_connect") -> MockResponse().setBody(if ("password=secret" in path) """{"err":0}""" else """{"err":1}""")
                else -> MockResponse().setBody("""{"err":0}""")
            }
        }
        val client = DuetClient(config(PrintHostType.DUET, password = "secret"), http)
        assertTrue(client.upload(gcode(), "cube.gcode", startPrint = true).isSuccess)
        val paths = requests.map { it.path.orEmpty().substringBefore("&time=") }
        assertTrue(paths[1].startsWith("/rr_upload?name=0:/gcodes/cube.gcode"), paths[1])
        assertEquals("/rr_gcode?gcode=M32%20%220%3A%2Fgcodes%2Fcube.gcode%22", paths[2])
        assertEquals("/rr_disconnect", paths[3])
        assertEquals("Wrong password", DuetClient(config(PrintHostType.DUET, password = "nope"), http).testConnection().exceptionOrNull()?.message)
    }

    @Test
    fun `Repetier sends to its first printer, to print with autostart`() = runBlocking {
        serve { request ->
            when (request.path) {
                "/printer/info" -> MockResponse().setBody("""{"name":"My Server","software":"Repetier-Server","version":"1.4.0"}""")
                "/printer/list" -> MockResponse().setBody("""{"data":[{"slug":"Prusa_i3","name":"Prusa i3"}]}""")
                else -> MockResponse().setBody("{}")
            }
        }
        val client = RepetierClient(config(PrintHostType.REPETIER, apiKey = "key"), http)
        assertTrue(client.upload(gcode(), "cube.gcode", startPrint = true).isSuccess)
        val upload = requests.last()
        assertEquals("/printer/job/Prusa_i3", upload.path)
        assertEquals("key", upload.getHeader("X-Api-Key"))
        val body = upload.body.readUtf8()
        assertTrue("name=\"autostart\"" in body && "name=\"a\"" in body && "upload" in body, body.take(400))
    }

    @Test
    fun `FlashAir write-protects the card, picks the folder and uploads`() = runBlocking {
        serve { request -> MockResponse().setBody(if (request.path == "/command.cgi?op=118") "1" else "SUCCESS") }
        assertTrue(FlashAirClient(config(PrintHostType.FLASH_AIR), http).upload(gcode(), "cube.gcode", startPrint = false).isSuccess)
        val paths = requests.map { it.path.orEmpty() }
        assertTrue(paths[1].startsWith("/upload.cgi?WRITEPROTECT=ON&FTIME=0x"), paths[1])
        assertEquals("/upload.cgi?UPDIR=/", paths[2])
        assertEquals("/upload.cgi", paths[3])
        // 2024-05-17 13:46:30 packed as FAT does.
        assertEquals("0x58b16dcf", FlashAirClient.fatTime(LocalDateTime.of(2024, 5, 17, 13, 46, 30)))
    }

    @Test
    fun `small helpers port the desktop's rules`() {
        assertEquals("verylong.gco", Esp3dClient.shortName("plate/verylongname.gcode"))
        assertEquals("print__1_.gcode", FlashforgeClient.safeName("print (1).gcode", "gcode"))
        assertEquals(
            """{"method":"set","params":{"opGcodeFile":"printprt:/usr/data/printer_data/gcodes/cube.gcode","enableSelfTest":0}}""",
            CrealityPrintClient.startCommand("K1C", "cube.gcode", multiColour = true),
        )
        assertEquals(
            """{"method":"set","params":{"opGcodeFile":"printprt:/mnt/UDISK/printer_data/gcodes/cube.gcode"}}""",
            CrealityPrintClient.startCommand("F009", "cube.gcode", multiColour = false),
        )
        assertEquals(mapOf("realm" to "Printer API", "nonce" to "abc", "qop" to "auth,auth-int"), DigestAuthenticator.parseChallenge("Digest realm=\"Printer API\", nonce=\"abc\", qop=\"auth,auth-int\""))
        assertEquals("Flashforge local API error 1: Wrong check code", runCatching { FlashforgeClient.validate("""{"code":1,"message":"Wrong check code"}""") }.exceptionOrNull()?.message)
    }

    @Test
    fun `UltiMaker's header loses the extra colons and gets the print time in seconds`() {
        val file = temp.newFile("um.gcode").apply {
            writeText(";FLAVOR:Griffin\n;START_OF_HEADER\n; generated by OrcaSlicer 2.3.0 on 2024-05-17 at 13:45:30\n;PRINT.TIME:0\n;END_OF_HEADER\nG28\n; estimated printing time (normal mode) = 1h 2m 3s\n")
        }
        val fixed = GriffinHeader.compatible(file).readLines()
        assertEquals(";START_OF_HEADER", fixed[0])
        assertEquals("; generated by OrcaSlicer 2.3.0 on 2024-05-17 at 13-45-30", fixed[1])
        assertEquals(";PRINT.TIME:3723", fixed[2])
    }

    @Test
    fun `the TCP console sends commands, waits for ok, and sends data as is`() = runBlocking {
        val socket = ServerSocket(0)
        val received = StringBuilder()
        val printer = thread {
            socket.accept().use { client ->
                val input = client.getInputStream().bufferedReader()
                val output = client.getOutputStream().bufferedWriter()
                fun answer(text: String) = output.apply { write(text); flush() }
                received.appendLine(input.readLine())
                answer("CMD M105 Received.\r\nT:21 /0 B:20 /0\r\nok\r\n")
                val data = CharArray(5)
                input.read(data)
                received.appendLine(String(data))
                received.appendLine(input.readLine())
                answer("ok\r\n")
            }
        }
        val answers = TcpConsole("127.0.0.1", socket.localPort, SocketFactory.getDefault()).run(
            listOf(TcpConsole.Message.Command("M105"), TcpConsole.Message.Data("hello".toByteArray()), TcpConsole.Message.Command("M29")),
        )
        printer.join(5_000)
        socket.close()
        assertEquals(listOf("CMD M105 Received.\nT:21 /0 B:20 /0", ""), answers)
        assertEquals("M105\nhello\nM29\n", received.toString())
    }
}

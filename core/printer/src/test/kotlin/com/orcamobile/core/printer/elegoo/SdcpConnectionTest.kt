package com.orcamobile.core.printer.elegoo

import com.orcamobile.core.model.CameraFeed
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.Timelapse
import com.orcamobile.core.model.TimelapseState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

// runBlocking: the WebSocket answers on real threads.
class SdcpConnectionTest {

    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private lateinit var connection: SdcpConnection

    /** What the app sent, and how the fake printer answers each command (by number). */
    private val received = CopyOnWriteArrayList<JsonObject>()
    private val answers = mutableMapOf<Int, String>()

    /** A Centauri Carbon: answers commands, and pushes its status when asked. */
    private inner class FakePrinter : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text == "ping") {
                webSocket.send("pong")
                return
            }
            val message = Json.parseToJsonElement(text).jsonObject
            received += message
            val data = message["Data"]!!.jsonObject
            val cmd = data["Cmd"]!!.jsonPrimitive.int
            val id = data["RequestID"]!!.jsonPrimitive.content
            if (cmd == SdcpConnection.CMD_STATUS) {
                webSocket.send(
                    """{"Status":{"CurrentStatus":[1],"TempOfNozzle":210,"TempTargetNozzle":220,"PrintInfo":{"Status":13,"Filename":"/local/cube.gcode","Progress":25}},
                       "MainboardID":"board1","Topic":"sdcp/status/board1"}""",
                )
            }
            val reply = answers[cmd] ?: """{"Ack":0}"""
            webSocket.send("""{"Id":"","Data":{"Cmd":$cmd,"Data":$reply,"RequestID":"$id","MainboardID":"board1"},"Topic":"sdcp/response/board1"}""")
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = Unit

        // Finish the close handshake, as the printer does, so the server can shut down.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            enqueue(MockResponse().withWebSocketUpgrade(FakePrinter()))
            start()
        }
        connection = SdcpConnection(server.hostName, http, Dispatchers.IO, port = server.port, refreshMillis = 200, heartbeatMillis = 1_000)
    }

    @After
    fun tearDown() {
        connection.close()
        server.shutdown()
    }

    private fun sent(cmd: Int) = received.last { it["Data"]!!.jsonObject["Cmd"]!!.jsonPrimitive.int == cmd }["Data"]!!.jsonObject["Data"]!!.jsonObject

    @Test
    fun `the printer's status comes in as it is pushed`() = runBlocking {
        val state = withTimeout(5_000) { connection.state.first { it.machine == MachineState.PRINTING } }
        assertEquals(PrinterLink.Online, state.link)
        assertEquals("cube.gcode", state.job?.fileName)
        assertEquals(0.25, state.job?.progress)
        assertEquals(210.0, state.heaters.first { it.kind == HeaterKind.NOZZLE }.current)
    }

    @Test
    fun `commands go out with the printer's id and come back answered`() = runBlocking {
        withTimeout(5_000) { connection.state.first { it.link == PrinterLink.Online && it.machine != MachineState.UNKNOWN } }
        assertTrue(connection.jobs.pause().isSuccess)
        assertTrue(connection.temperatures.setTarget(HeaterKind.BED, 65).isSuccess)
        assertEquals(65, sent(SdcpConnection.CMD_CONTROL)["TempTargetHotbed"]!!.jsonPrimitive.int)
        assertEquals("board1", received.last()["Data"]!!.jsonObject["MainboardID"]!!.jsonPrimitive.content)
        assertTrue(connection.light.setLight(true).isSuccess)
        assertEquals(1, sent(SdcpConnection.CMD_CONTROL)["LightStatus"]!!.jsonObject["SecondLight"]!!.jsonPrimitive.int)
    }

    @Test
    fun `recent prints come newest first, with where their timelapses are on the printer`() = runBlocking {
        withTimeout(5_000) { connection.state.first { it.link == PrinterLink.Online } }
        // The printer lists its history newest first.
        answers[SdcpConnection.CMD_HISTORY] = """{"Ack":0,"HistoryData":["t1","t2","t3"]}"""
        answers[SdcpConnection.CMD_HISTORY_DETAILS] = """{"Ack":0,"HistoryDetailList":[
            {"TaskId":"t1","TaskName":"/local/cube.gcode","BeginTime":300,"TaskStatus":1,"TimeLapseVideoStatus":1,"TimeLapseVideoUrl":"/local/aic_tlp/cube-20261215.mp4"},
            {"TaskId":"t2","TaskName":"/local/vase.gcode","BeginTime":200,"TaskStatus":1,"TimeLapseVideoStatus":3,"TimeLapseVideoUrl":""},
            {"TaskId":"t3","TaskName":"/local/gear.gcode","BeginTime":100,"TaskStatus":3,"TimeLapseVideoStatus":0}
        ]}"""
        val prints = connection.history.recent().getOrThrow()
        assertEquals(listOf("cube.gcode", "vase.gcode", "gear.gcode"), prints.map { it.fileName })
        assertEquals(listOf("t1", "t2", "t3"), sent(SdcpConnection.CMD_HISTORY_DETAILS)["Id"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(Timelapse(TimelapseState.READY, "/local/aic_tlp/cube-20261215.mp4"), prints[0].timelapse)
        assertEquals(Timelapse(TimelapseState.MAKING), prints[1].timelapse)
        assertNull(prints[2].timelapse)
    }

    @Test
    fun `a timelapse is made ready by the printer, then downloaded from its web server`() = runBlocking {
        withTimeout(5_000) { connection.state.first { it.link == PrinterLink.Online } }
        val video = Timelapse(TimelapseState.READY, "/local/aic_tlp/cube 1-20261215.mp4")
        answers[SdcpConnection.CMD_EXPORT_TIMELAPSE] = """{"Ack":0,"Data":{"Data":["/local/aic_tlp/cube 1-20261215.mp4"]}}"""
        val url = connection.timelapses.downloadUrl(video).getOrThrow()
        assertEquals("http://${server.hostName}/local/aic_tlp/cube%201-20261215.mp4", url)
        // The printer is asked with the path, in a list.
        assertEquals("/local/aic_tlp/cube 1-20261215.mp4", sent(SdcpConnection.CMD_EXPORT_TIMELAPSE)["Url"]!!.jsonArray.single().jsonPrimitive.content)

        // An answer without a path: the video's own; one with an address: on the saved host.
        answers[SdcpConnection.CMD_EXPORT_TIMELAPSE] = """{"Ack":0}"""
        assertEquals("http://${server.hostName}/local/aic_tlp/cube%201-20261215.mp4", connection.timelapses.downloadUrl(video).getOrThrow())
        answers[SdcpConnection.CMD_EXPORT_TIMELAPSE] = """{"Ack":0,"Data":["http://192.168.1.40/local/aic_tlp/x.mp4"]}"""
        assertEquals("http://${server.hostName}/local/aic_tlp/x.mp4", connection.timelapses.downloadUrl(video).getOrThrow())

        answers[SdcpConnection.CMD_EXPORT_TIMELAPSE] = """{"Ack":1}"""
        assertTrue(connection.timelapses.downloadUrl(video).exceptionOrNull()?.message.orEmpty().contains("couldn't get the video ready"))
    }

    @Test
    fun `the camera's stream is the printer's, on the host the app reaches it by, and a refusal says why`() = runBlocking {
        withTimeout(5_000) { connection.state.first { it.link == PrinterLink.Online } }
        answers[SdcpConnection.CMD_VIDEO] = """{"Ack":0,"VideoUrl":"192.168.1.40:3031/video"}"""
        // The port and path the printer names, on the saved host (the same at home; what a VPN reaches away).
        assertEquals(CameraFeed.Mjpeg(SdcpConnection.streamUrl("192.168.1.40:3031/video", server.hostName)), connection.camera.open().getOrThrow())
        assertEquals(1, sent(SdcpConnection.CMD_VIDEO)["Enable"]!!.jsonPrimitive.int)

        answers[SdcpConnection.CMD_VIDEO] = """{"Ack":1}"""
        val refused = connection.camera.open().exceptionOrNull()
        assertTrue(refused?.message.orEmpty().contains("Too many people"), refused?.message)
    }

    @Test
    fun `the printer's files are listed with their paths`() = runBlocking {
        withTimeout(5_000) { connection.state.first { it.link == PrinterLink.Online } }
        answers[SdcpConnection.CMD_FILES] =
            """{"Ack":0,"FileList":[{"name":"/local/cube.gcode","usedSize":1048576,"type":1},{"name":"/local/parts","type":0}]}"""
        val files = connection.files.list().getOrThrow()
        assertEquals(listOf("/local/cube.gcode", "/local/parts"), files.map { it.path })
        assertEquals(listOf(false, true), files.map { it.isFolder })
        assertEquals("cube.gcode", files[0].name)
    }
}

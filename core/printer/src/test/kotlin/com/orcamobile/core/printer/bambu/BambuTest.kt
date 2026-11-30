package com.orcamobile.core.printer.bambu

import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrinterState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BambuTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    /** A P1S printing, as `pushall` reports it. */
    private val full = json(
        """{"gcode_state":"RUNNING","mc_percent":42,"mc_remaining_time":31,"layer_num":12,"total_layer_num":60,
           "subtask_name":"bracket","gcode_file":"/data/Metadata/plate_1.gcode","print_error":0,"hms":[],
           "nozzle_temper":219.5,"nozzle_target_temper":220,"bed_temper":64.8,"bed_target_temper":65,"chamber_temper":30,
           "cooling_fan_speed":"15","big_fan1_speed":"0","big_fan2_speed":"10","spd_lvl":2,
           "lights_report":[{"node":"chamber_light","mode":"on"}],
           "ams":{"tray_now":"1","ams":[{"id":"0","tray":[{"id":"0","tray_type":"PLA","tray_color":"FF0000FF","tray_sub_brands":"PLA Basic"},
                                                       {"id":"1","tray_type":"PETG","tray_color":"00FF00FF"},{"id":"2"}]}]}}""",
    )

    @Test
    fun `a full report reads as the job, heaters, fans, speed, light and AMS`() {
        val state = BambuStatus.apply(full, PrinterState())
        assertEquals(MachineState.PRINTING, state.machine)
        assertEquals("bracket", state.job?.fileName)
        assertEquals(0.42, state.job?.progress)
        assertEquals(1860L, state.job?.remainingSeconds)
        assertEquals(listOf(HeaterKind.NOZZLE, HeaterKind.BED, HeaterKind.CHAMBER), state.heaters.map { it.kind })
        assertEquals(listOf(100, 0, 67), state.fans.map { it.percent })
        assertEquals(FanKind.PART, state.fans[0].kind)
        assertEquals(100, state.speedPercent)
        assertEquals(true, state.lightOn)
        assertEquals(listOf("#FF0000", "#00FF00", null), state.filamentSlots.map { it.colour })
        assertEquals(listOf(false, true, false), state.filamentSlots.map { it.active })
        assertEquals(listOf(true, true, false), state.filamentSlots.map { it.loaded })
        assertNull(state.message)
    }

    @Test
    fun `later reports carry only changes, merged into what came before`() {
        val merged = BambuStatus.merge(full, json("""{"mc_percent":43,"gcode_state":"PAUSE"}"""))
        val state = BambuStatus.apply(merged, PrinterState())
        assertEquals(MachineState.PAUSED, state.machine)
        assertEquals(0.43, state.job?.progress)
        assertEquals(220.0, state.heaters.first().target)
        val stopped = BambuStatus.apply(BambuStatus.merge(full, json("""{"gcode_state":"FAILED","print_error":50348044}""")), PrinterState())
        assertEquals(MachineState.CANCELLED, stopped.machine)
        val failed = BambuStatus.apply(BambuStatus.merge(full, json("""{"gcode_state":"FAILED","print_error":83935248}""")), PrinterState())
        assertEquals("Printer error 0500-C010", failed.message)
    }

    @Test
    fun `commands are the JSON the printer takes`() {
        assertEquals("""{"print":{"sequence_id":"0","command":"pause"}}""", BambuCommands.job("pause"))
        assertEquals("""{"print":{"sequence_id":"0","command":"gcode_line","param":"M140 S60\n"}}""", BambuCommands.gcode("M140 S60"))
        val project = json(BambuCommands.projectFile("cube.gcode.3mf", "ABC", timeLapse = true, bedLeveling = false))["print"]!!.jsonObject
        assertEquals("\"ftp:///cube.gcode.3mf\"", project["url"].toString())
        assertEquals("\"Metadata/plate_1.gcode\"", project["param"].toString())
        assertEquals("true", project["timelapse"].toString())
        assertEquals("\"device/01P00A000000001/request\"", "\"" + BambuCommands.requestTopic("01P00A000000001") + "\"")
    }

    @Test
    fun `a printer's SSDP notice gives its serial, model and address`() {
        val notice = "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nServer: UPnP/1.0\r\nLocation: 192.168.1.77\r\n" +
            "NT: urn:bambulab-com:device:3dprinter:1\r\nUSN: 01P00A000000001\r\nDevModel.bambu.com: C12\r\nDevName.bambu.com: Workshop P1S\r\n\r\n"
        val found = BambuDiscovery.parse(notice, "192.168.1.77")!!
        assertEquals("Workshop P1S", found.name)
        assertEquals("Bambu Lab P1S", found.model)
        assertEquals(PrintHostType.BAMBU_LAN, found.host.type)
        assertEquals("01P00A000000001", found.host.device)
        assertNull(BambuDiscovery.parse("NOTIFY * HTTP/1.1\r\nNT: upnp:rootdevice\r\nUSN: x\r\n", "1.2.3.4"))
    }

    @Test
    fun `the G-code goes into a project as plate 1 with its MD5`() {
        val gcode = temp.newFile("cube.gcode").apply { writeText("G28\n") }
        val project = temp.newFile("cube.gcode.3mf")
        val md5 = GcodeProject.write(gcode, project)
        assertEquals("C2F0DC8B6F07A0A8B9A67E6C8D3C1A2B".length, md5.length)
        ZipFile(project).use { zip ->
            assertEquals("G28\n", zip.getInputStream(zip.getEntry("Metadata/plate_1.gcode")).readBytes().decodeToString())
            assertEquals(md5, zip.getInputStream(zip.getEntry("Metadata/plate_1.gcode.md5")).readBytes().decodeToString())
            assertTrue(zip.getEntry("3D/3dmodel.model") != null)
        }
    }

    @Test
    fun `FTP answers and listings are read as the printer's files`() {
        assertEquals(50000, BambuFtps.parsePassivePort("Entering Passive Mode (192,168,1,40,195,80)."))
        assertEquals("/cache/cube.gcode.3mf", BambuFtps.parseListLine("/cache", "-rw-rw-rw-   1 root  root   123456 Nov 30 12:00 cube.gcode.3mf")?.path)
        assertNull(BambuFtps.parseListLine("/", "drwxrwxrwx   1 root  root   0 Nov 30 12:00 timelapse"))
        assertNull(BambuFtps.parseListLine("/", "-rw-rw-rw-   1 root  root   10 Nov 30 12:00 notes.txt"))
    }

    @Test
    fun `the camera's sign-in is 80 bytes with the user and access code`() {
        val packet = BambuCamera.signIn("bblp", "12345678")
        assertEquals(80, packet.size)
        assertContentEquals(byteArrayOf(0x40, 0, 0, 0, 0, 0x30, 0, 0), packet.copyOfRange(0, 8))
        assertEquals("bblp", packet.copyOfRange(16, 20).decodeToString())
        assertEquals("12345678", packet.copyOfRange(48, 56).decodeToString())
    }

    @Test
    fun `MQTT signs in, subscribes, publishes and reads what the broker sends`() {
        val server = ServerSocket(0)
        val seen = ByteArrayOutputStream()
        val broker = thread {
            server.accept().use { client ->
                val input = DataInputStream(client.getInputStream())
                val output = client.getOutputStream()
                fun packet(): Pair<Int, ByteArray> {
                    val type = input.read()
                    val body = ByteArray(MqttSession.decodeLength(input))
                    input.readFully(body)
                    seen.write(type)
                    return type to body
                }
                val (connect, body) = packet()
                assertEquals(MqttSession.CONNECT, connect)
                assertTrue(String(body, Charsets.ISO_8859_1).contains("bblp"))
                output.write(byteArrayOf(0x20, 2, 0, 0))
                packet() // SUBSCRIBE
                packet() // PUBLISH
                val topic = "device/X/report".toByteArray()
                val payload = """{"print":{"gcode_state":"IDLE"}}""".toByteArray()
                val out = ByteArrayOutputStream()
                MqttSession.encodeLength(2 + topic.size + payload.size, out)
                output.write(byteArrayOf(0x30) + out.toByteArray() + byteArrayOf(0, topic.size.toByte()) + topic + payload)
                output.flush()
            }
        }
        MqttSession(Socket("127.0.0.1", server.localPort)).use { session ->
            session.connect("test", "bblp", "12345678", 60)
            session.subscribe("device/X/report")
            session.publish("device/X/request", "{}".toByteArray())
            val message = session.read() as MqttSession.Packet.Message
            assertEquals("device/X/report", message.topic)
            assertEquals("""{"print":{"gcode_state":"IDLE"}}""", message.payload.decodeToString())
        }
        broker.join(5_000)
        server.close()
        assertContentEquals(byteArrayOf(0x10, 0x82.toByte(), 0x30), seen.toByteArray())
    }
}

package com.orcamobile.core.printer

import com.orcamobile.core.model.FilamentSlotState
import com.orcamobile.core.printer.bambu.BambuCommands
import com.orcamobile.core.printer.creality.CrealityPrintClient
import com.orcamobile.core.printer.elegoo.putSlotMap
import com.orcamobile.core.printer.flashforge.FlashforgeClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.assertEquals
import org.junit.Test

class FilamentSlotsTest {

    @Test
    fun `Bambu maps filaments to AMS trays in filament order`() {
        assertEquals("[2,-1,4]", BambuCommands.amsMapping(mapOf(0 to 2, 2 to 4)).toString())
        val start = Json.parseToJsonElement(BambuCommands.projectFile("a.gcode.3mf", "", false, false, mapOf(0 to 1))).jsonObject["print"]!!.jsonObject
        assertEquals("true", start["use_ams"].toString())
        assertEquals("[1]", start["ams_mapping"].toString())
    }

    @Test
    fun `the Centauri's start carries a slot map only when there is one`() {
        assertEquals("""{"slot_map":[{"t":0,"canvas_id":0,"tray_id":2},{"t":1,"canvas_id":0,"tray_id":0}]}""", buildJsonObject { putSlotMap(mapOf(1 to 0, 0 to 2)) }.toString())
        assertEquals("{}", buildJsonObject { putSlotMap(emptyMap()) }.toString())
    }

    @Test
    fun `Creality's boxes read as slots, and a mapping starts with colorMatch`() {
        val boxes = """{"boxsInfo":{"materialBoxs":[
            {"id":0,"type":1,"materials":[{"id":0,"type":"PLA","color":"#0FFFFFF"}]},
            {"id":1,"type":0,"state":1,"materials":[{"id":0,"type":"PLA","color":"#0FF0000"},{"id":1,"type":"PETG","color":"#000FF00"},{"id":2,"type":""}]},
            {"id":2,"type":0,"state":0,"materials":[{"id":0,"type":"ABS","color":"#0000000"}]}]}}"""
        val slots = CrealityPrintClient.parseBoxes(boxes)
        assertEquals(listOf(0, 4, 5, 6), slots.map { it.index })
        assertEquals(listOf("#FFFFFF", "#FF0000", "#00FF00", null), slots.map { it.colour })
        assertEquals(listOf(true, true, true, false), slots.map { it.loaded })

        val commands = CrealityPrintClient.startCommands("F008", "cube.gcode", multiColour = true, mapping = mapOf(0 to 5, 1 to 4), slots = slots)
        assertEquals(
            """{"method":"set","params":{"colorMatch":{"path":"/mnt/UDISK/printer_data/gcodes/cube.gcode","list":[""" +
                """{"id":"T1A","type":"PETG","color":"#00FF00","boxId":1,"materialId":1},{"id":"T1B","type":"PLA","color":"#FF0000","boxId":1,"materialId":0}]}}}""",
            commands[0],
        )
        assertEquals("""{"method":"set","params":{"multiColorPrint":{"gcode":"/mnt/UDISK/printer_data/gcodes/cube.gcode","enableSelfTest":0}}}""", commands[1])
        // The spool holder: the plain start, as the desktop sends it.
        assertEquals(1, CrealityPrintClient.startCommands("F008", "cube.gcode", true, mapOf(0 to 0), slots).size)
    }

    @Test
    fun `Flashforge's station slots and the mapping the upload carries`() {
        val detail = Json.parseToJsonElement(
            """{"code":0,"detail":{"hasMatlStation":1,"matlStationInfo":{"slotCnt":4,"slotInfos":[
               {"slotId":1,"hasFilament":true,"materialName":"PLA","materialColor":"#ffffff"},{"slotId":2,"hasFilament":"0"}]}}}""",
        ).jsonObject
        val slots = FlashforgeClient.stationSlots(detail)
        assertEquals(listOf(FilamentSlotState(1, 0, true, "PLA", "#FFFFFF"), FilamentSlotState(2, 0, false)), slots)
        assertEquals(
            """[{"toolId":0,"slotId":1,"materialName":"PLA","toolMaterialColor":"#FFFFFF","slotMaterialColor":"#FFFFFF"}]""",
            kotlinx.serialization.json.JsonArray(FlashforgeClient.materialMappings(mapOf(0 to 1), slots)).toString(),
        )
    }
}

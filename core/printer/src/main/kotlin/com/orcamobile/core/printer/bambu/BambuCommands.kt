package com.orcamobile.core.printer.bambu

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The JSON a Bambu printer takes on its `device/<serial>/request` topic. */
internal object BambuCommands {
    private const val SEQUENCE = "0"

    fun reportTopic(serial: String) = "device/$serial/report"

    fun requestTopic(serial: String) = "device/$serial/request"

    /** Asks for the whole state, not just what changes. */
    fun pushAll(): String = buildJsonObject {
        putJsonObject("pushing") {
            put("sequence_id", SEQUENCE)
            put("command", "pushall")
        }
    }.toString()

    /** pause, resume or stop. */
    fun job(command: String): String = print(command)

    fun gcode(lines: String): String = print("gcode_line") { put("param", lines.trimEnd() + "\n") }

    fun speed(level: Int): String = print("print_speed") { put("param", level.toString()) }

    fun light(on: Boolean): String = buildJsonObject {
        putJsonObject("system") {
            put("sequence_id", SEQUENCE)
            put("command", "ledctrl")
            put("led_node", "chamber_light")
            put("led_mode", if (on) "on" else "off")
            put("led_on_time", 500)
            put("led_off_time", 500)
            put("loop_times", 0)
            put("interval_time", 0)
        }
    }.toString()

    /**
     * Prints [fileName] (a .3mf on the printer's storage) from its first plate,
     * as Bambu Studio's LAN send does. [slots] maps filaments to AMS trays
     * (unit × 4 + tray); empty prints from the external spool.
     */
    fun projectFile(fileName: String, md5: String, timeLapse: Boolean, bedLeveling: Boolean, slots: Map<Int, Int> = emptyMap()): String = print("project_file") {
        put("param", "Metadata/plate_1.gcode")
        put("url", "ftp:///$fileName")
        put("subtask_name", fileName.removeSuffix(".3mf").removeSuffix(".gcode"))
        put("md5", md5)
        put("project_id", "0")
        put("profile_id", "0")
        put("task_id", "0")
        put("subtask_id", "0")
        put("timelapse", timeLapse)
        put("bed_type", "auto")
        put("bed_leveling", bedLeveling)
        put("flow_cali", false)
        put("vibration_cali", false)
        put("layer_inspect", false)
        put("use_ams", slots.isNotEmpty())
        put("ams_mapping", amsMapping(slots))
    }

    /** One tray per filament, in filament order; -1 for a filament not mapped. */
    fun amsMapping(slots: Map<Int, Int>): JsonArray {
        val count = (slots.keys.maxOrNull() ?: -1) + 1
        return JsonArray((0 until count).map { JsonPrimitive(slots[it] ?: -1) })
    }

    /** Prints a plain G-code file already on the printer's storage. */
    fun gcodeFile(path: String): String = print("gcode_file") { put("param", path) }

    private fun print(command: String, extra: JsonObjectBuilder.() -> Unit = {}): String = buildJsonObject {
        putJsonObject("print") {
            put("sequence_id", SEQUENCE)
            put("command", command)
            extra()
        }
    }.toString()

    /** The `print` part of a report, if it has one. */
    fun printPart(report: JsonObject): JsonObject? = report["print"] as? JsonObject
}

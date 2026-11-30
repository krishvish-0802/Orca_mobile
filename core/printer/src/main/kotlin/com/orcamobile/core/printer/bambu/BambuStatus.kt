package com.orcamobile.core.printer.bambu

import com.orcamobile.core.model.FanKind
import com.orcamobile.core.model.FanState
import com.orcamobile.core.model.FilamentSlotState
import com.orcamobile.core.model.Heater
import com.orcamobile.core.model.HeaterKind
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrintJob
import com.orcamobile.core.model.PrinterState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt

/**
 * A Bambu printer's `print` report, as its MQTT `device/<serial>/report` topic
 * sends it (in full after `pushall`, then only what changed), read into a
 * [PrinterState]. Field names as the community's notes on the LAN protocol
 * (OpenBambuAPI, ha-bambulab) give them.
 */
internal object BambuStatus {

    /** Print speed levels (`spd_lvl`, `print_speed`) and the speed each runs at, in percent. */
    val SPEED_LEVELS = mapOf(1 to 50, 2 to 100, 3 to 124, 4 to 166)

    /** The error a stopped print reports. */
    private const val CANCELLED_ERROR = 50_348_044L

    /** [update] merged into [base]: objects key by key, anything else replaced. */
    fun merge(base: JsonObject, update: JsonObject): JsonObject = JsonObject(
        base + update.mapValues { (key, value) ->
            val old = base[key]
            if (old is JsonObject && value is JsonObject) merge(old, value) else value
        },
    )

    fun apply(print: JsonObject, previous: PrinterState): PrinterState {
        val error = print.number("print_error")?.toLong() ?: 0L
        val machine = machineState(print.text("gcode_state"), error)
        val hms = (print["hms"] as? JsonArray).orEmpty()
        val message = when {
            error != 0L && error != CANCELLED_ERROR -> "Printer error ${errorCode(error)}"
            hms.isNotEmpty() -> "The printer reports ${hms.size} health ${if (hms.size == 1) "alert" else "alerts"}; see its screen"
            else -> null
        }
        return previous.copy(
            machine = machine,
            job = job(print, machine),
            heaters = listOfNotNull(
                heater(print, "nozzle_temper", "nozzle_target_temper", HeaterKind.NOZZLE, NOZZLE_MAX),
                heater(print, "bed_temper", "bed_target_temper", HeaterKind.BED, BED_MAX),
                print.number("chamber_temper")?.let { Heater(HeaterKind.CHAMBER, it, 0.0) },
            ),
            fans = listOfNotNull(
                fan(print, "cooling_fan_speed", FanKind.PART),
                fan(print, "big_fan1_speed", FanKind.AUXILIARY),
                fan(print, "big_fan2_speed", FanKind.CHAMBER),
            ),
            speedPercent = print.number("spd_lvl")?.toInt()?.let(SPEED_LEVELS::get) ?: previous.speedPercent,
            lightOn = (print["lights_report"] as? JsonArray)?.filterIsInstance<JsonObject>()
                ?.firstOrNull { it.text("node") == "chamber_light" }?.text("mode")?.let { it == "on" } ?: previous.lightOn,
            message = message,
            firmware = print.text("ver")?.let { "Firmware $it" } ?: previous.firmware,
            filamentSlots = slots(print).ifEmpty { previous.filamentSlots },
        )
    }

    fun machineState(state: String?, error: Long): MachineState = when (state) {
        "IDLE" -> MachineState.IDLE
        "PREPARE", "SLICING", "INIT" -> MachineState.PREPARING
        "RUNNING" -> MachineState.PRINTING
        "PAUSE" -> MachineState.PAUSED
        "FINISH" -> MachineState.FINISHED
        "FAILED" -> if (error == CANCELLED_ERROR) MachineState.CANCELLED else MachineState.ERROR
        else -> MachineState.UNKNOWN
    }

    /** 0x0500400E → "0500-400E", as the printer's screen shows it. */
    fun errorCode(error: Long): String {
        val hex = "%08X".format(error)
        return "${hex.take(4)}-${hex.drop(4)}"
    }

    private fun job(print: JsonObject, machine: MachineState): PrintJob? {
        if (machine == MachineState.IDLE || machine == MachineState.UNKNOWN) return null
        val name = print.text("subtask_name")?.ifBlank { null } ?: print.text("gcode_file")?.substringAfterLast('/')?.ifBlank { null } ?: return null
        val percent = print.number("mc_percent")
        return PrintJob(
            fileName = name,
            progress = if (machine == MachineState.FINISHED) 1.0 else percent?.let { (it / 100).coerceIn(0.0, 1.0) },
            currentLayer = print.number("layer_num")?.toInt(),
            totalLayers = print.number("total_layer_num")?.toInt()?.takeIf { it > 0 },
            remainingSeconds = print.number("mc_remaining_time")?.let { (it * 60).toLong() },
        )
    }

    private fun heater(print: JsonObject, current: String, target: String, kind: HeaterKind, max: Double): Heater? {
        val now = print.number(current) ?: return null
        return Heater(kind, now, print.number(target) ?: 0.0, max)
    }

    /** Fan speeds come in steps of 0 to 15. */
    private fun fan(print: JsonObject, name: String, kind: FanKind): FanState? =
        print.number(name)?.let { FanState(kind, (it * 100 / FAN_STEPS).roundToInt().coerceIn(0, 100)) }

    /** The AMS units' trays: slot = unit × 4 + tray, as `tray_now` counts them. */
    private fun slots(print: JsonObject): List<FilamentSlotState> {
        val ams = print["ams"] as? JsonObject ?: return emptyList()
        val loaded = ams.text("tray_now")?.toIntOrNull()
        return (ams["ams"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().flatMap { unit ->
            val unitId = unit.text("id")?.toIntOrNull() ?: return@flatMap emptyList()
            (unit["tray"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { tray ->
                val trayId = tray.text("id")?.toIntOrNull() ?: return@mapNotNull null
                val index = unitId * TRAYS_PER_UNIT + trayId
                val type = tray.text("tray_type")?.ifBlank { null }
                FilamentSlotState(
                    index = index,
                    unit = unitId,
                    loaded = type != null,
                    type = type,
                    colour = tray.text("tray_color")?.takeIf { it.length >= 6 }?.let { "#" + it.take(6).uppercase() },
                    name = tray.text("tray_sub_brands")?.ifBlank { null },
                    active = loaded == index,
                )
            }
        }
    }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull

    /** Numbers come as numbers or as text. */
    private fun JsonObject.number(name: String): Double? = (get(name) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    const val TRAYS_PER_UNIT = 4
    private const val FAN_STEPS = 15.0
    private const val NOZZLE_MAX = 300.0
    private const val BED_MAX = 110.0
}

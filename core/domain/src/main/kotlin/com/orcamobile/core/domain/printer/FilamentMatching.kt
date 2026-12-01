package com.orcamobile.core.domain.printer

import com.orcamobile.core.model.FilamentSlotState

/** A filament of the plate, as matching sees it. */
data class PlateFilament(val type: String?, val colour: String?)

/**
 * Suggests a printer slot for each of the plate's filaments, as the desktop's
 * AMS and CANVAS mapping popups do: a loaded slot with the same material, the
 * nearest colour among them; else the nearest colour of any loaded slot.
 */
object FilamentMatching {

    /** Filament index → slot index; filaments with no loaded slot are left out. */
    fun match(filaments: List<PlateFilament>, slots: List<FilamentSlotState>): Map<Int, Int> {
        val loaded = slots.filter { it.loaded }
        if (loaded.isEmpty()) return emptyMap()
        return filaments.withIndex().associate { (index, filament) ->
            val sameType = loaded.filter { slot -> filament.type != null && sameMaterial(filament.type, slot.type) }
            val pick = (sameType.ifEmpty { loaded }).minBy { colourDistance(filament.colour, it.colour) }
            index to pick.index
        }
    }

    /** Whether a slot holds what a plate filament asks for: PLA takes "PLA Basic", "PLA+", "PLA Matte"… */
    fun sameMaterial(wanted: String, slot: String?): Boolean {
        val slotType = slot?.let(::materialOf) ?: return false
        return materialOf(wanted) == slotType
    }

    /** The material in a preset or slot name: "Generic PETG HF" → PETG, "Bambu PLA Basic" → PLA. */
    fun materialOf(name: String): String? {
        val words = name.uppercase().split(Regex("[^A-Z0-9-]+")).filter { it.isNotEmpty() }
        // A whole word first (PLA-CF before PLA), then a word it starts ("PETGHF").
        return MATERIALS.firstOrNull { it in words } ?: MATERIALS.firstOrNull { material -> words.any { it.startsWith(material) } }
    }

    /** Distance between two "#RRGGBB" colours (redmean, close to how eyes weigh them); unknown colours sort last. */
    fun colourDistance(a: String?, b: String?): Double {
        val first = rgb(a) ?: return Double.MAX_VALUE / 2
        val second = rgb(b) ?: return Double.MAX_VALUE / 2
        val meanRed = (first.first + second.first) / 2.0
        val dr = (first.first - second.first).toDouble()
        val dg = (first.second - second.second).toDouble()
        val db = (first.third - second.third).toDouble()
        return Math.sqrt((2 + meanRed / 256) * dr * dr + 4 * dg * dg + (2 + (255 - meanRed) / 256) * db * db)
    }

    private fun rgb(hex: String?): Triple<Int, Int, Int>? {
        val digits = hex?.removePrefix("#")?.take(6)?.takeIf { it.length == 6 } ?: return null
        val value = digits.toIntOrNull(16) ?: return null
        return Triple(value shr 16 and 0xFF, value shr 8 and 0xFF, value and 0xFF)
    }

    private val MATERIALS = listOf(
        "PLA-CF", "PETG-CF", "PA-CF", "PET-CF", "PAHT-CF", "ABS-GF", "ASA-CF", "PA6-CF", "PA6-GF",
        "PETG", "PCTG", "PLA", "ABS", "ASA", "TPU", "TPE", "PAHT", "PA6", "PA12", "PA", "PC", "PVA", "HIPS", "PET", "PPS", "PP", "PE", "BVOH",
    ).sortedByDescending { it.length }
}

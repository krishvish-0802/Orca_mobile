package com.orcamobile.core.domain

import com.orcamobile.core.domain.printer.FilamentMatching
import com.orcamobile.core.domain.printer.PlateFilament
import com.orcamobile.core.model.FilamentSlotState
import kotlin.test.assertEquals
import org.junit.Test

class FilamentMatchingTest {
    private val slots = listOf(
        FilamentSlotState(0, 0, loaded = true, type = "PLA", colour = "#FFFFFF"),
        FilamentSlotState(1, 0, loaded = true, type = "PETG", colour = "#FF0000"),
        FilamentSlotState(2, 0, loaded = true, type = "PLA Matte", colour = "#D00000"),
        FilamentSlotState(3, 0, loaded = false),
    )

    @Test
    fun `each filament goes to the nearest colour of the same material`() {
        val map = FilamentMatching.match(
            listOf(PlateFilament("PLA", "#E01010"), PlateFilament("PETG", "#000000"), PlateFilament("ABS", "#F8F8F8")),
            slots,
        )
        // Red PLA takes the red PLA; PETG the only PETG; ABS, with none loaded, the nearest colour.
        assertEquals(mapOf(0 to 2, 1 to 1, 2 to 0), map)
    }

    @Test
    fun `materials are read out of preset and slot names`() {
        assertEquals("PLA", FilamentMatching.materialOf("Bambu PLA Basic @BBL X1C"))
        assertEquals("PETG", FilamentMatching.materialOf("Generic PETG HF"))
        assertEquals("PLA-CF", FilamentMatching.materialOf("Elegoo PLA-CF"))
        assertEquals("PLA", FilamentMatching.materialOf("eSun PLA+"))
        assertEquals(null, FilamentMatching.materialOf("Mystery spool"))
        assertEquals(emptyMap(), FilamentMatching.match(listOf(PlateFilament("PLA", null)), listOf(FilamentSlotState(0, 0, loaded = false))))
    }
}

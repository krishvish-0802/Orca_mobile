package com.orcamobile.feature.settings

import com.orcamobile.core.model.ConfigOption
import com.orcamobile.core.model.OptionType
import com.orcamobile.core.model.PresetKind
import com.orcamobile.core.model.PresetOptionKeys
import kotlin.test.assertEquals
import org.junit.Test

class SettingsTabsTest {

    private val layout = SettingsTabs.parse(
        """{"source":"x","tabs":{"process":[{"page":"Quality","groups":[{"group":"Layer height","options":["layer_height"]}]}],
            "filament":[],"printer":[{"page":"Basic information","groups":[{"group":"Printable space","options":["printable_height"]}]}]}}""",
    )

    private fun option(key: String, label: String = key.replace('_', ' ')) =
        ConfigOption(key, OptionType.FLOAT, label, label, "", "", "", "")

    @Test
    fun `parses the generated layout`() {
        assertEquals(listOf("Quality"), layout.of(PresetKind.PROCESS).map { it.title })
        assertEquals(listOf("layer_height", "printable_height"), layout.keys)
    }

    @Test
    fun `every option of a preset kind ends up on a page`() {
        val presetKeys = PresetOptionKeys(
            process = listOf("layer_height", "ironing_expansion", "inherits", "unlabelled"),
            filament = listOf("filament_flush_temp"),
            printer = listOf("printable_height"),
        )
        val described = listOf(
            option("layer_height"), option("ironing_expansion"), option("inherits"), option("unlabelled", label = "unlabelled"),
            option("filament_flush_temp"), option("printable_height"),
        ).associateBy { it.key }

        val complete = layout.completedWith(presetKeys, described, "Other")

        val process = complete.of(PresetKind.PROCESS)
        assertEquals(listOf("Quality", "Other"), process.map { it.title })
        // Internal fields and options without a label stay out.
        assertEquals(listOf("ironing_expansion"), process.last().groups.single().keys)
        assertEquals(listOf("filament_flush_temp"), complete.of(PresetKind.FILAMENT).single().groups.single().keys)
        assertEquals(listOf("Basic information"), complete.of(PresetKind.PRINTER).map { it.title })
    }

    @Test
    fun `options sharing a desktop line keep its label, and show under it together`() {
        val tabs = SettingsTabs.parse(
            """{"source":"x","tabs":{"filament":[{"page":"Filament","groups":[{"group":"Bed temperature",
                "options":["cool_plate_temp_initial_layer","cool_plate_temp","eng_plate_temp_initial_layer","eng_plate_temp","filament_density"],
                "lines":{"cool_plate_temp_initial_layer":"Cool Plate","cool_plate_temp":"Cool Plate","eng_plate_temp_initial_layer":"Engineering Plate","eng_plate_temp":"Engineering Plate"}}]}]}}""",
        )
        val group = tabs.of(PresetKind.FILAMENT).single().groups.single()
        assertEquals("Cool Plate", group.lines["cool_plate_temp"])
        val rows = group.keys.map { SettingRow(option(it), "1", "1", line = group.lines[it]) }
        assertEquals(listOf(listOf("Cool Plate", "Cool Plate"), listOf("Engineering Plate", "Engineering Plate"), listOf(null)), rows.chunkedByLine().map { chunk -> chunk.map { it.line } })
    }

    @Test
    fun `the bundled layout names every plate's temperatures, and no page twice`() {
        val text = javaClass.classLoader!!.getResource("settings_layout.json")?.readText()
            ?: java.io.File("src/main/assets/settings_layout.json").readText()
        val tabs = SettingsTabs.parse(text)
        val bed = tabs.of(PresetKind.FILAMENT).flatMap { it.groups }.single { it.title == "Bed temperature" }
        assertEquals(bed.keys.toSet(), bed.lines.keys)
        for (kind in PresetKind.entries) {
            val titles = tabs.of(kind).map { it.title } + SettingsViewModel.OTHER_PAGE
            assertEquals(titles.size, titles.map { it.lowercase().removeSuffix("s") }.toSet().size, "$kind: $titles")
        }
    }
}

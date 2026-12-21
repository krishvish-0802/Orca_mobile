package com.orcamobile.core.printer

import com.orcamobile.core.printer.timelapse.MediaStoreTimelapses
import org.junit.Test
import kotlin.test.assertEquals

class TimelapseNameTest {
    @Test
    fun `a video's file name keeps its title, without what file systems refuse`() {
        assertEquals("cube timelapse 2026-12-16 09.30.mp4", MediaStoreTimelapses.videoFileName("cube timelapse 2026-12-16 09.30"))
        assertEquals("a_b_c_.mp4", MediaStoreTimelapses.videoFileName("a/b:c?"))
        assertEquals("Timelapse.mp4", MediaStoreTimelapses.videoFileName(" .. "))
    }
}

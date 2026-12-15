package com.orcamobile.core.domain

import com.orcamobile.core.domain.discover.ModelFiles
import com.orcamobile.core.domain.discover.ModelLinks
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class ModelLinksTest {

    @Test
    fun `the sites' open-in links give the file's address, as the desktop's Downloader reads them`() {
        val file = "https://files.printables.com/media/prints/1/stl/abc/vase.stl?token=1&x=2"
        val encoded = java.net.URLEncoder.encode(file, "UTF-8")
        assertEquals(file, ModelLinks.fileUrl("prusaslicer://open?file=$encoded"))
        assertEquals(file, ModelLinks.fileUrl("OrcaSlicer://open/?file=$encoded"))
        assertEquals(file, ModelLinks.fileUrl("bambustudio://open?file=$file"))
        assertEquals(file, ModelLinks.fileUrl("cura://open?file=${java.net.URLEncoder.encode(encoded, "UTF-8")}"))
        assertEquals(file, ModelLinks.fileUrl("bambustudioopen://$encoded"))
        assertNull(ModelLinks.fileUrl("orcaslicer://settings"))
        assertNull(ModelLinks.fileUrl("prusaslicer://open?file=javascript%3Aalert(1)"))
        assertNull(ModelLinks.fileUrl("https://makerworld.com/en/models/1"))
    }

    @Test
    fun `download names come from Content-Disposition, then the address`() {
        assertEquals("Vase – v2.3mf", ModelFiles.nameFromDisposition("attachment; filename=\"x.3mf\"; filename*=UTF-8''Vase%20%E2%80%93%20v2.3mf"))
        assertEquals("cube.stl", ModelFiles.nameFromDisposition("attachment; filename=\"cube.stl\""))
        assertEquals("cube.stl", ModelFiles.nameFromDisposition("attachment; filename=cube.stl"))
        assertEquals("evil.stl", ModelFiles.nameFromDisposition("attachment; filename=\"../../evil.stl\""))
        assertNull(ModelFiles.nameFromDisposition("inline"))
        assertEquals("Square pattern.stl", ModelFiles.nameFromUrl("https://cdn.example.com/a/Square%20pattern.stl?sig=1"))
        assertNull(ModelFiles.nameFromUrl("https://cdn.example.com/"))
    }

    @Test
    fun `an archive's models are opened, not its extras`() {
        val names = listOf("vase.stl", "parts/", "parts/lid.3mf", "README.txt", "__MACOSX/._vase.stl", "parts/._lid.3mf", "img/photo.jpg", "base.STEP")
        assertEquals(listOf("vase.stl", "parts/lid.3mf", "base.STEP"), ModelFiles.modelEntries(names))
        assertTrue(ModelFiles.isModel("A.OBJ"))
        assertFalse(ModelFiles.isModel("model.zip"))
    }
}

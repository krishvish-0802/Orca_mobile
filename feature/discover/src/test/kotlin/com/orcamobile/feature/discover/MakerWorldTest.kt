package com.orcamobile.feature.discover

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class MakerWorldTest {

    @Test
    fun `model pages are told by their address, with or without a language`() {
        assertEquals("https://makerworld.com" to 1234L, MakerWorld.model("https://makerworld.com/en/models/1234-square-vase#profileId-55"))
        assertEquals("https://makerworld.com" to 98L, MakerWorld.model("https://makerworld.com/models/98"))
        assertEquals("https://makerworld.com.cn" to 7L, MakerWorld.model("https://makerworld.com.cn/zh/models/7-x"))
        assertEquals("https://makerworld.com" to 5L, MakerWorld.model("https://makerworld.com/zh-hant/models/5"))
        assertNull(MakerWorld.model("https://makerworld.com/en/@someone/upload"))
        assertNull(MakerWorld.model("https://www.printables.com/model/1234"))
        assertNull(MakerWorld.model(null))
    }

    @Test
    fun `a profile's 3MF answer gives its link and name, wrapped or not`() {
        assertEquals("https://cdn.x/a.3mf" to "Vase.3mf", MakerWorld.profileFile("""{"name":"Vase.3mf","url":"https://cdn.x/a.3mf"}"""))
        assertEquals("https://cdn.x/b.3mf" to null, MakerWorld.profileFile("""{"code":0,"data":{"url":"https://cdn.x/b.3mf"}}"""))
        assertNull(MakerWorld.profileFile("""{"url":"javascript:alert(1)"}"""))
        assertNull(MakerWorld.profileFile("<html>"))
    }

    @Test
    fun `profiles come from the design's instances`() {
        assertEquals(listOf(PrintProfile(1, "A")), MakerWorld.profiles("""{"design":{"instances":[{"id":1,"title":"A"},{"title":"no id"}]}}"""))
        assertEquals(emptyList(), MakerWorld.profiles("""{"instances":[]}"""))
        assertEquals("Not found", MakerWorld.error("""{"message":"Not found"}"""))
    }
}

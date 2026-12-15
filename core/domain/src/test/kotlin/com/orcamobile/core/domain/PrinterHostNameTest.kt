package com.orcamobile.core.domain

import com.orcamobile.core.domain.printer.printerHostName
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class PrinterHostNameTest {
    @Test
    fun `finds the host in an address as people type it`() {
        assertEquals("192.168.1.5", printerHostName("192.168.1.5"))
        assertEquals("192.168.1.5", printerHostName("http://192.168.1.5:3030/"))
        assertEquals("printer.local", printerHostName(" printer.local:80 "))
        assertEquals("centauri.tail1234.ts.net", printerHostName("https://centauri.tail1234.ts.net"))
        assertEquals("fd7a:115c:a1e0::1", printerHostName("http://[fd7a:115c:a1e0::1]:80"))
        assertNull(printerHostName(""))
    }
}

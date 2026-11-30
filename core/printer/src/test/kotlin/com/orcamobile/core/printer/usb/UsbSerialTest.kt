package com.orcamobile.core.printer.usb

import kotlin.test.assertEquals
import org.junit.Test

class UsbSerialTest {

    @Test
    fun `lines are numbered with the XOR checksum the firmware checks`() {
        val line = GcodeLines.numbered(1, "G28")
        val body = "N1 G28"
        assertEquals("$body*${body.fold(0) { acc, c -> acc xor c.code }}", line)
        assertEquals("N3 T0*57", GcodeLines.numbered(3, "T0"))
    }

    @Test
    fun `comments and blank lines are dropped`() {
        assertEquals("G1 X10 Y10", GcodeLines.clean("G1 X10 Y10 ; travel"))
        assertEquals(null, GcodeLines.clean("; layer 2"))
        assertEquals(null, GcodeLines.clean("   "))
    }

    @Test
    fun `the firmware's answers are told apart`() {
        assertEquals(GcodeLines.Answer.Ok("ok"), GcodeLines.read("ok"))
        assertEquals(GcodeLines.Answer.Resend(12), GcodeLines.read("Resend: 12"))
        assertEquals(GcodeLines.Answer.Resend(7), GcodeLines.read("rs N7"))
        assertEquals(GcodeLines.Answer.Busy, GcodeLines.read("echo:busy: processing"))
        assertEquals(GcodeLines.Answer.Info("Error:Line Number is not Last Line Number+1, Last Line: 4"), GcodeLines.read("Error:Line Number is not Last Line Number+1, Last Line: 4"))
        assertEquals(GcodeLines.Answer.Error("Printer halted. kill() called!"), GcodeLines.read("Error:Printer halted. kill() called!"))
    }

    @Test
    fun `temperature reports give each heater's current and target`() {
        val temperatures = GcodeLines.temperatures("ok T:210.3 /210.0 B:60.1 /60.0 T0:210.3 /210.0 T1:25.0 /0.0 @:127 B@:0")
        assertEquals(210.3 to 210.0, temperatures['T'])
        assertEquals(60.1 to 60.0, temperatures['B'])
        assertEquals(null, temperatures['C'])
    }

    @Test
    fun `CH340 baud rates set its clock divisor as the chip expects`() {
        // As usb-serial-for-android computes them.
        assertEquals(0xCC08 to 0x83, Ch34xPort.ch34xDivisor(115_200))
        assertEquals(0x10000 - 6_130 to 0x83, Ch34xPort.ch34xDivisor(250_000))
        assertEquals(0xF300 to (7 or 0x80), Ch34xPort.ch34xDivisor(921_600))
    }
}

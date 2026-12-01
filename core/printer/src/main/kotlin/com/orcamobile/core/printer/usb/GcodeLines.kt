package com.orcamobile.core.printer.usb

/**
 * The serial G-code protocol Marlin, Prusa and RepRap firmwares speak, as
 * OctoPrint and Pronterface use it: numbered lines with a checksum, answered
 * "ok", "Resend: N" when one arrived garbled, "busy" while a long move runs,
 * and temperature reports.
 */
internal object GcodeLines {

    /** `G1 X10 ; move` → `G1 X10`; null for comments and blank lines. */
    fun clean(line: String): String? = line.substringBefore(';').trim().takeIf { it.isNotEmpty() }

    /** `N12 G28*cs`: the line numbered, with the XOR of its bytes after the star. */
    fun numbered(number: Int, command: String): String {
        val body = "N$number $command"
        val checksum = body.toByteArray(Charsets.US_ASCII).fold(0) { acc, byte -> acc xor (byte.toInt() and 0xFF) }
        return "$body*$checksum"
    }

    /** What a line from the printer means. */
    sealed interface Answer {
        /** Done with the last line; [line] may carry temperatures too. */
        data class Ok(val line: String) : Answer

        data class Resend(val from: Int) : Answer

        /** Still working (a long move or heating): wait longer. */
        data object Busy : Answer

        data class Error(val message: String) : Answer

        data class Info(val line: String) : Answer
    }

    private val RESEND = Regex("""^(?:Resend|rs)\s*:?\s*N?(\d+)""", RegexOption.IGNORE_CASE)

    fun read(line: String): Answer {
        val text = line.trim()
        RESEND.find(text)?.let { return Answer.Resend(it.groupValues[1].toInt()) }
        return when {
            text.startsWith("ok", ignoreCase = true) -> Answer.Ok(text)
            text.contains("busy:", ignoreCase = true) || text.startsWith("wait", ignoreCase = true) -> Answer.Busy
            // Line-number and checksum errors come with a resend, which is what is acted on.
            text.startsWith("Error:", ignoreCase = true) && !text.contains("Line Number", ignoreCase = true) && !text.contains("checksum", ignoreCase = true) ->
                Answer.Error(text.removePrefix("Error:").removePrefix("error:").trim())
            else -> Answer.Info(text)
        }
    }

    /** A heater report (`T:210.1 /210.0 B:60.2 /60.0 C:30.0 /0.0`): (current, target) by letter. */
    private val TEMPERATURE = Regex("""\b([TBC])(\d?):\s*(-?[\d.]+)\s*/\s*(-?[\d.]+)""")

    fun temperatures(line: String): Map<Char, Pair<Double, Double>> {
        val out = mutableMapOf<Char, Pair<Double, Double>>()
        for (match in TEMPERATURE.findAll(line)) {
            val (letter, index, current, target) = match.destructured
            // T0 duplicates T on single-extruder machines; the first nozzle stands for them.
            if (letter == "T" && index.isNotEmpty() && index != "0") continue
            val key = letter.single()
            if (key !in out) out[key] = (current.toDoubleOrNull() ?: continue) to (target.toDoubleOrNull() ?: 0.0)
        }
        return out
    }
}

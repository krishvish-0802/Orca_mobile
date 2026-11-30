package com.orcamobile.core.printer.bambu

import com.orcamobile.core.model.PrinterFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * The printer's storage over implicit FTPS (port 990), signed in as "bblp" with
 * the access code, as Bambu Studio's LAN mode reaches it: PBSZ 0 and PROT P, then
 * passive transfers over TLS.
 */
internal class BambuFtps(private val sockets: BambuSockets, private val accessCode: String) {

    suspend fun upload(file: File, remoteName: String, onProgress: (Long, Long) -> Unit) = session { control ->
        transfer(control, "STOR $remoteName") { data ->
            val total = file.length()
            var sent = 0L
            file.inputStream().use { input ->
                val buffer = ByteArray(CHUNK)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    data.write(buffer, 0, read)
                    sent += read
                    onProgress(sent, total)
                }
            }
        }
    }

    /** The files in the storage's root and its cache folder (where the X1 keeps sent jobs). */
    suspend fun list(): List<PrinterFile> = session { control ->
        FOLDERS.flatMap { folder ->
            runCatching { listing(control, folder) }.getOrDefault(emptyList()).mapNotNull { parseListLine(folder, it) }
        }
    }

    suspend fun delete(path: String) = session { control -> control.expect("DELE $path", 250) }

    /** Signs in, runs [block], and says goodbye. */
    private suspend fun <T> session(block: (Control) -> T): T = withContext(Dispatchers.IO) {
        sockets.open(PORT).use { socket ->
            val control = Control(socket.getInputStream().bufferedReader(), socket.getOutputStream())
            control.reply(220)
            control.expect("USER $USER", 331)
            control.expect("PASS $accessCode", 230)
            control.expect("PBSZ 0", 200)
            control.expect("PROT P", 200)
            control.expect("TYPE I", 200)
            val result = block(control)
            runCatching { control.send("QUIT") }
            result
        }
    }

    private fun listing(control: Control, folder: String): List<String> {
        val out = java.io.ByteArrayOutputStream()
        transfer(control, "LIST $folder", reading = { input -> input.copyTo(out) })
        return out.toString(Charsets.UTF_8.name()).lines().filter { it.isNotBlank() }
    }

    /** A passive transfer: the data connection (over TLS) is written to by [write] or read by [reading]. */
    private fun transfer(control: Control, command: String, reading: ((java.io.InputStream) -> Unit)? = null, write: ((OutputStream) -> Unit)? = null) {
        val port = parsePassivePort(control.expect("PASV", 227))
        val plain = sockets.connectPlain(port)
        control.send(command)
        val start = control.reply()
        if (start.first != 150 && start.first != 125) {
            plain.close()
            throw IOException("The printer refused \"${command.substringBefore(' ')}\": ${start.second}")
        }
        sockets.secure(plain, PORT).use { data ->
            write?.invoke(data.getOutputStream())
            reading?.invoke(data.getInputStream())
        }
        control.reply(226)
    }

    private class Control(private val input: BufferedReader, private val output: OutputStream) {
        fun send(line: String) {
            output.write("$line\r\n".toByteArray(Charsets.UTF_8))
            output.flush()
        }

        /** The next reply (multi-line ones read to their end): its code and text. */
        fun reply(): Pair<Int, String> {
            var line = input.readLine() ?: throw IOException("The printer closed the connection")
            val code = line.take(3).toIntOrNull() ?: throw IOException("Unexpected answer from the printer: $line")
            if (line.getOrNull(3) == '-') {
                while (true) {
                    line = input.readLine() ?: throw IOException("The printer closed the connection")
                    if (line.startsWith("$code ")) break
                }
            }
            return code to line.drop(4)
        }

        fun reply(expected: Int): String {
            val (code, text) = reply()
            if (code != expected) throw IOException(if (code == 530) "The printer refused the access code" else "The printer answered $code: $text")
            return text
        }

        fun expect(command: String, code: Int): String {
            send(command)
            return reply(code)
        }
    }

    internal companion object {
        const val PORT = 990
        private const val USER = "bblp"
        private const val CHUNK = 64 * 1024
        private val FOLDERS = listOf("/", "/cache")

        /** `Entering Passive Mode (192,168,1,40,195,80)` → 50000. */
        fun parsePassivePort(text: String): Int {
            val numbers = Regex("""\((\d+),(\d+),(\d+),(\d+),(\d+),(\d+)\)""").find(text)?.groupValues ?: throw IOException("Bad passive answer: $text")
            return numbers[5].toInt() * 256 + numbers[6].toInt()
        }

        /** A Unix `ls -l` line → a print file (G-code or a project), or null. */
        fun parseListLine(folder: String, line: String): PrinterFile? {
            val parts = line.trim().split(Regex("\\s+"), limit = 9)
            if (parts.size < 9 || parts[0].startsWith('d')) return null
            val name = parts[8]
            if (!(name.endsWith(".3mf", ignoreCase = true) || name.endsWith(".gcode", ignoreCase = true))) return null
            val path = if (folder == "/") "/$name" else "$folder/$name"
            return PrinterFile(path, name, parts[4].toLongOrNull())
        }
    }
}

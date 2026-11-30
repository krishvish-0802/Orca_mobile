package com.orcamobile.core.printer.bambu

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A sliced plate as Bambu printers take it from a LAN send: a .gcode.3mf whose
 * Metadata/plate_1.gcode holds the G-code (with its MD5 beside it), in the
 * smallest 3MF package that opens.
 */
internal object GcodeProject {

    /** Writes [gcode] into a new .gcode.3mf at [out]; returns the G-code's MD5 (hex, upper case). */
    fun write(gcode: File, out: File): String {
        val md5 = md5(gcode)
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun text(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            text("[Content_Types].xml", CONTENT_TYPES)
            text("_rels/.rels", RELS)
            text("3D/3dmodel.model", MODEL)
            zip.putNextEntry(ZipEntry("Metadata/plate_1.gcode"))
            gcode.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            text("Metadata/plate_1.gcode.md5", md5)
        }
        return md5
    }

    fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02X".format(it) }
    }

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
 <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
 <Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>
 <Default Extension="gcode" ContentType="text/x.gcode"/>
</Types>"""

    private const val RELS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
 <Relationship Target="/3D/3dmodel.model" Id="rel-1" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>
</Relationships>"""

    private const val MODEL = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
 <resources/>
 <build/>
</model>"""
}

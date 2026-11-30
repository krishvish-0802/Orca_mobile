package com.orcamobile.core.printer

import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.printer.astrobox.AstroBoxClient
import com.orcamobile.core.printer.creality.CrealityPrintClient
import com.orcamobile.core.printer.duet.DuetClient
import com.orcamobile.core.printer.esp3d.Esp3dClient
import com.orcamobile.core.printer.flashair.FlashAirClient
import com.orcamobile.core.printer.flashforge.FlashforgeClient
import com.orcamobile.core.printer.mks.MksClient
import com.orcamobile.core.printer.prusalink.PrusaLinkClient
import com.orcamobile.core.printer.repetier.RepetierClient
import com.orcamobile.core.printer.ultimaker.UltiMakerClient
import javax.inject.Inject
import okhttp3.OkHttpClient

/*
 * The LAN print hosts desktop OrcaSlicer sends to, each a port of its class in
 * src/slic3r/Utils: they test the connection and upload (and start) prints.
 */

class PrusaLinkAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.PRUSA_LINK

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = PrusaLinkClient(config, http)
}

class DuetAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.DUET

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = DuetClient(config, http)
}

class UltiMakerAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.ULTIMAKER

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = UltiMakerClient(config, http)
}

class FlashAirAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.FLASH_AIR

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = FlashAirClient(config, http)
}

class AstroBoxAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.ASTROBOX

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = AstroBoxClient(config, http)
}

class RepetierAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.REPETIER

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = RepetierClient(config, http)
}

class MksAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.MKS

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = MksClient(config, http)
}

class Esp3dAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.ESP3D

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = Esp3dClient(config, http)
}

class CrealityPrintAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.CREALITY_PRINT

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = CrealityPrintClient(config, http)
}

class FlashforgeAdapter @Inject constructor() : PrintHostAdapter {
    override val type = PrintHostType.FLASHFORGE

    override fun create(config: PrintHostConfig, http: OkHttpClient): PrintHostClient = FlashforgeClient(config, http)
}

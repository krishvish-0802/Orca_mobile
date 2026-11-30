package com.orcamobile.core.model

/** What a print host asks for besides its address. */
enum class HostField {
    /** An API key or access code ([PrintHostConfig.apiKey]). */
    API_KEY,
    USER,
    PASSWORD,
    /** Which printer behind the host ([PrintHostConfig.device]): Repetier's printer, Flashforge's serial number. */
    DEVICE,
    /** The serial line's speed, over USB (kept in [PrintHostConfig.device]). */
    BAUD_RATE,
}

/**
 * Printer host protocols the app can send G-code to, as desktop OrcaSlicer's
 * print host types (src/slic3r/Utils/PrintHost.cpp), less its online services.
 *
 * @property supportsStartOptions whether the host takes [PrintStartOptions] when it starts a print.
 * @property fields what it asks for besides the address; any may be left empty where the host allows.
 * @property printsWhatItIsSent whether every upload starts printing (the host keeps no files to start later).
 * @property needsAddress whether it is reached at a network address (not over USB).
 */
enum class PrintHostType(
    val displayName: String,
    val supportsStartOptions: Boolean = false,
    val fields: Set<HostField> = setOf(HostField.API_KEY),
    val printsWhatItIsSent: Boolean = false,
    val needsAddress: Boolean = true,
) {
    MOONRAKER("Klipper (Moonraker)"),
    OCTOPRINT("OctoPrint"),
    /** Elegoo Centauri Carbon: HTTP upload on port 80, SDCP over WebSocket on 3030 to start. */
    ELEGOO_LINK("Elegoo (ElegooLink)", supportsStartOptions = true, fields = emptySet()),
    /** Prusa printers' local API: an API key, or the user and password (HTTP Digest) of newer firmware. */
    PRUSA_LINK("PrusaLink", fields = setOf(HostField.API_KEY, HostField.USER, HostField.PASSWORD)),
    /** Duet boards (RepRapFirmware, standalone or with a single-board computer); the board's password if it has one. */
    DUET("Duet (RepRapFirmware)", fields = setOf(HostField.PASSWORD)),
    /** UltiMaker S-series and later: an id and key the printer grants when asked. */
    ULTIMAKER("UltiMaker", fields = setOf(HostField.USER, HostField.PASSWORD), printsWhatItIsSent = true),
    /** Toshiba FlashAir Wi-Fi SD cards with uploads enabled. */
    FLASH_AIR("FlashAir", fields = emptySet()),
    ASTROBOX("AstroBox"),
    /** Repetier-Server: its API key, and which of its printers ([HostField.DEVICE]: the printer's slug; the first when empty). */
    REPETIER("Repetier-Server", fields = setOf(HostField.API_KEY, HostField.DEVICE)),
    /** Makerbase MKS Wi-Fi modules: HTTP upload, G-code over TCP port 8080. */
    MKS("MKS Wi-Fi", fields = emptySet()),
    /** ESP3D Wi-Fi boards (8.3 file names on the printer's SD card). */
    ESP3D("ESP3D", fields = emptySet()),
    /** Creality K1 and K2 series' own upload and start (port 80, WebSocket on 9999). */
    CREALITY_PRINT("Creality (CrealityPrint)"),
    /** Flashforge Adventurer 5M/5X and others: the local API with serial number and check code, else the TCP protocol on 8899. */
    FLASHFORGE("Flashforge", fields = setOf(HostField.API_KEY, HostField.DEVICE)),
    /**
     * Bambu Lab printers in LAN-only Developer Mode: MQTT over TLS (8883) and FTPS (990),
     * signed in as "bblp" with the access code ([HostField.API_KEY]); topics are named by
     * the printer's serial number ([HostField.DEVICE]).
     */
    BAMBU_LAN("Bambu Lab (Developer Mode)", supportsStartOptions = true, fields = setOf(HostField.API_KEY, HostField.DEVICE)),
    /**
     * A printer plugged into the phone (USB OTG), printed to as OctoPrint does over serial:
     * the phone sends the G-code line by line while it prints.
     */
    USB_SERIAL("USB cable (OTG)", fields = setOf(HostField.BAUD_RATE), printsWhatItIsSent = true, needsAddress = false),
}

/** What [PrintHostConfig.baseUrl] holds for hosts that aren't reached at an address. */
const val USB_ADDRESS = "usb"

/** Which side of a two-sided build plate is up, as the Elegoo Centauri Carbon asks. */
enum class BuildPlateSide {
    /** Textured Build Plate (Side A). */
    TEXTURED,
    /** Smooth Build Plate (Side B). */
    SMOOTH,
}

/**
 * How the printer should start a print, for hosts that ask
 * ([PrintHostType.supportsStartOptions]); others ignore it. Defaults as desktop OrcaSlicer's.
 */
data class PrintStartOptions(
    val timeLapse: Boolean = false,
    val heatedBedLeveling: Boolean = false,
    val plate: BuildPlateSide = BuildPlateSide.TEXTURED,
    /**
     * Which of the printer's filament slots ([FilamentSlotState.index]) each filament
     * prints from, by filament (0-based, as sliced); empty to leave it to the printer
     * (its spool holder, or its own choice). Chosen per print, not remembered.
     */
    val filamentSlots: Map<Int, Int> = emptyMap(),
)

/**
 * Where and how to reach a printer host.
 *
 * @property baseUrl e.g. `http://192.168.1.50:7125`; a bare host gets `http://`.
 * @property apiKey sent as `X-Api-Key` when set (or as the host's own key or code: see [PrintHostType]).
 * @property user and [password] for hosts that sign in ([HostField]).
 * @property device which printer behind the host ([HostField.DEVICE]), or the baud rate over USB ([HostField.BAUD_RATE]).
 */
data class PrintHostConfig(
    val type: PrintHostType,
    val baseUrl: String,
    val apiKey: String? = null,
    val user: String? = null,
    val password: String? = null,
    val device: String? = null,
)

/** What a successful connection test reports, e.g. "Klipper ready". */
data class PrintHostInfo(val description: String)

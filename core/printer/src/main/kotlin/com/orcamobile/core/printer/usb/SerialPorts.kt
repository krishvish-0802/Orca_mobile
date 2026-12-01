package com.orcamobile.core.printer.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.IOException

/** A USB serial line, open at a baud rate. Blocking. */
internal interface SerialPort : AutoCloseable {
    fun write(bytes: ByteArray, timeoutMillis: Int = WRITE_MILLIS)

    /** Reads into [buffer]; 0 when nothing came within [timeoutMillis]. */
    fun read(buffer: ByteArray, timeoutMillis: Int): Int

    companion object {
        const val WRITE_MILLIS = 2_000
    }
}

/**
 * The USB-serial chips 3D printer boards use: CDC-ACM (most 32-bit boards,
 * Prusa), WCH CH340/CH341 (many Creality boards) and Silicon Labs CP210x, set
 * up as the usb-serial-for-android project documents them. FTDI isn't covered.
 */
internal object SerialPorts {
    private const val VENDOR_WCH = 0x1A86
    private const val VENDOR_SILABS = 0x10C4

    /** Whether [device] looks like a serial line this app can drive. */
    fun supports(device: UsbDevice): Boolean = kindOf(device) != null

    /** Opens [device] at [baudRate] over [connection]. */
    fun open(device: UsbDevice, connection: UsbDeviceConnection, baudRate: Int): SerialPort = when (kindOf(device)) {
        Kind.CH34X -> Ch34xPort(device, connection, baudRate)
        Kind.CP21XX -> Cp21xxPort(device, connection, baudRate)
        Kind.CDC_ACM -> CdcAcmPort(device, connection, baudRate)
        null -> throw IOException("This USB device isn't a serial line the app knows (vendor ${"%04X".format(device.vendorId)})")
    }

    private enum class Kind { CDC_ACM, CH34X, CP21XX }

    private fun kindOf(device: UsbDevice): Kind? = when {
        device.vendorId == VENDOR_WCH -> Kind.CH34X
        device.vendorId == VENDOR_SILABS -> Kind.CP21XX
        (0 until device.interfaceCount).any { device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_CDC_DATA } -> Kind.CDC_ACM
        else -> null
    }
}

/** Bulk endpoints of an interface, and the plumbing shared by the drivers. */
internal abstract class BulkPort(protected val connection: UsbDeviceConnection) : SerialPort {
    protected lateinit var input: UsbEndpoint
    protected lateinit var output: UsbEndpoint
    private val claimed = mutableListOf<UsbInterface>()

    protected fun claim(face: UsbInterface) {
        if (!connection.claimInterface(face, true)) throw IOException("Couldn't take the USB interface ${face.id}")
        claimed += face
    }

    protected fun useBulkEndpoints(face: UsbInterface) {
        for (i in 0 until face.endpointCount) {
            val endpoint = face.getEndpoint(i)
            if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (endpoint.direction == UsbConstants.USB_DIR_IN) input = endpoint else output = endpoint
        }
        if (!this::input.isInitialized || !this::output.isInitialized) throw IOException("The USB device has no serial endpoints")
    }

    protected fun control(requestType: Int, request: Int, value: Int, index: Int, data: ByteArray? = null) {
        val result = connection.controlTransfer(requestType, request, value, index, data, data?.size ?: 0, CONTROL_MILLIS)
        if (result < 0) throw IOException("The USB serial chip refused setup request ${"%02X".format(request)}")
    }

    override fun write(bytes: ByteArray, timeoutMillis: Int) {
        var offset = 0
        while (offset < bytes.size) {
            val chunk = minOf(bytes.size - offset, output.maxPacketSize.coerceAtLeast(64) * 4)
            val sent = connection.bulkTransfer(output, bytes, offset, chunk, timeoutMillis)
            if (sent <= 0) throw IOException("The printer stopped taking data over USB")
            offset += sent
        }
    }

    override fun read(buffer: ByteArray, timeoutMillis: Int): Int = connection.bulkTransfer(input, buffer, buffer.size, timeoutMillis).coerceAtLeast(0)

    override fun close() {
        claimed.forEach { runCatching { connection.releaseInterface(it) } }
        connection.close()
    }

    protected companion object {
        const val CONTROL_MILLIS = 5_000
    }
}

/** USB CDC-ACM: line coding (baud, 8N1) and DTR/RTS on the control interface, data over bulk. */
internal class CdcAcmPort(device: UsbDevice, connection: UsbDeviceConnection, baudRate: Int) : BulkPort(connection) {
    init {
        val faces = (0 until device.interfaceCount).map(device::getInterface)
        val data = faces.first { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
        val control = faces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM } ?: data
        if (control !== data) claim(control)
        claim(data)
        useBulkEndpoints(data)
        val coding = byteArrayOf(
            (baudRate and 0xFF).toByte(), (baudRate shr 8 and 0xFF).toByte(), (baudRate shr 16 and 0xFF).toByte(), (baudRate shr 24 and 0xFF).toByte(),
            0, 0, 8,
        )
        control(REQUEST_TYPE, SET_LINE_CODING, 0, control.id, coding)
        control(REQUEST_TYPE, SET_CONTROL_LINE_STATE, DTR or RTS, control.id)
    }

    private companion object {
        const val REQUEST_TYPE = 0x21
        const val SET_LINE_CODING = 0x20
        const val SET_CONTROL_LINE_STATE = 0x22
        const val DTR = 0x01
        const val RTS = 0x02
    }
}

/** WCH CH340/CH341: the vendor requests usb-serial-for-android's Ch34xSerialDriver sends. */
internal class Ch34xPort(device: UsbDevice, connection: UsbDeviceConnection, baudRate: Int) : BulkPort(connection) {
    init {
        val face = device.getInterface(0)
        claim(face)
        useBulkEndpoints(face)
        vendorIn(0x5F, 0, 0)
        control(OUT, 0xA1, 0, 0)
        setBaudRate(baudRate)
        vendorIn(0x95, 0x2518, 0)
        control(OUT, 0x9A, 0x2518, LCR_ENABLE_RX or LCR_ENABLE_TX or LCR_CS8)
        vendorIn(0x95, 0x0706, 0)
        control(OUT, 0xA1, 0x501F, 0xD90A)
        setBaudRate(baudRate)
        // DTR and RTS on (the chip takes them inverted).
        control(OUT, 0xA4, (SCL_DTR or SCL_RTS).inv() and 0xFFFF, 0)
    }

    private fun vendorIn(request: Int, value: Int, index: Int) {
        val buffer = ByteArray(2)
        if (connection.controlTransfer(IN, request, value, index, buffer, buffer.size, CONTROL_MILLIS) < 0) {
            throw IOException("The CH340 didn't answer setup request ${"%02X".format(request)}")
        }
    }

    private fun setBaudRate(baudRate: Int) {
        val (factor, divisor) = ch34xDivisor(baudRate)
        control(OUT, 0x9A, 0x1312, (factor and 0xFF00) or divisor)
        control(OUT, 0x9A, 0x0F2C, factor and 0xFF)
    }

    internal companion object {
        private const val OUT = 0x40
        private const val IN = 0xC0
        private const val LCR_ENABLE_RX = 0x80
        private const val LCR_ENABLE_TX = 0x40
        private const val LCR_CS8 = 0x03
        private const val SCL_DTR = 0x20
        private const val SCL_RTS = 0x40

        /** The chip's clock factor and divisor for [baudRate] (the divisor with its 0x80 "send now" flag). */
        fun ch34xDivisor(baudRate: Int): Pair<Int, Int> {
            if (baudRate == 921_600) return 0xF300 to (7 or 0x80)
            var factor = 1_532_620_800L / baudRate
            var divisor = 3
            while (factor > 0xFFF0 && divisor > 0) {
                factor = factor shr 3
                divisor--
            }
            if (factor > 0xFFF0) throw IOException("The CH340 can't run at $baudRate baud")
            return (0x10000 - factor).toInt() to (divisor or 0x80)
        }
    }
}

/** Silicon Labs CP210x: enable the interface, then baud rate, 8N1 and DTR/RTS. */
internal class Cp21xxPort(device: UsbDevice, connection: UsbDeviceConnection, baudRate: Int) : BulkPort(connection) {
    init {
        val face = device.getInterface(0)
        claim(face)
        useBulkEndpoints(face)
        control(REQUEST_TYPE, IFC_ENABLE, 1, face.id)
        control(REQUEST_TYPE, SET_BAUDRATE, 0, face.id, byteArrayOf((baudRate and 0xFF).toByte(), (baudRate shr 8 and 0xFF).toByte(), (baudRate shr 16 and 0xFF).toByte(), (baudRate shr 24 and 0xFF).toByte()))
        control(REQUEST_TYPE, SET_LINE_CTL, 0x0800, face.id)
        control(REQUEST_TYPE, SET_MHS, 0x0303, face.id)
    }

    private companion object {
        const val REQUEST_TYPE = 0x41
        const val IFC_ENABLE = 0x00
        const val SET_LINE_CTL = 0x03
        const val SET_MHS = 0x07
        const val SET_BAUDRATE = 0x1E
    }
}

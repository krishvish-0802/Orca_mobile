package com.orcamobile.core.background

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterConnectionFactory
import com.orcamobile.core.domain.printer.PrinterSessions
import com.orcamobile.core.model.MachineState
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrintJob
import com.orcamobile.core.model.PrinterLink
import com.orcamobile.core.model.PrinterState
import com.orcamobile.core.model.SavedPrinter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import org.junit.Test

class PrintWatcherTest {
    private val printer = SavedPrinter("p", "Centauri", PrintHostConfig(PrintHostType.ELEGOO_LINK, "192.168.1.40"))
    private val live = MutableStateFlow(PrinterState(link = PrinterLink.Online, machine = MachineState.PREPARING))

    private val factory = object : PrinterConnectionFactory {
        override fun connect(host: PrintHostConfig) = object : PrinterConnection {
            override val state = live
            override val jobs = null
            override val temperatures = null
            override val fans = null
            override val motion = null
            override val light = null
            override val camera = null
            override val files = null
            override val history = null
            override val console = null
            override fun close() = Unit
        }
    }

    private val heard = CopyOnWriteArrayList<String>()
    private val alerts = object : PrintAlerts {
        override fun paused(printer: SavedPrinter) {
            heard += "paused"
        }
        override fun ended(printer: SavedPrinter, machine: MachineState, fileName: String?) {
            heard += "$machine $fileName"
        }
        override fun sendFailed(printer: SavedPrinter, fileName: String, message: String) = Unit
    }

    private val work = object : WorkKeeper {
        override fun changed() = Unit
    }

    @Test
    fun `a watched print says when it pauses and when it ends, then stops watching`() = runBlocking {
        val dispatchers = CoroutineDispatchers(Dispatchers.Default, Dispatchers.Default, Dispatchers.Default)
        val watcher = DefaultPrintWatcher(PrinterSessions(factory), alerts, work, dispatchers)
        watcher.watch(printer)
        assertEquals(listOf("p"), watcher.watched.value.map { it.printer.id })

        suspend fun step(machine: MachineState) {
            live.value = live.value.copy(machine = machine, job = PrintJob("cube.gcode", 0.5))
            withTimeout(5_000) { watcher.watched.first { list -> list.isEmpty() || list.single().machine == machine } }
        }
        step(MachineState.PRINTING)
        step(MachineState.PAUSED)
        step(MachineState.PRINTING)
        live.value = live.value.copy(machine = MachineState.FINISHED)
        withTimeout(5_000) { watcher.watched.first { it.isEmpty() } }
        assertEquals(listOf("paused", "FINISHED cube.gcode"), heard)
    }
}

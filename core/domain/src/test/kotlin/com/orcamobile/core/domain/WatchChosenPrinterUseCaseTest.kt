package com.orcamobile.core.domain

import com.orcamobile.core.domain.printer.NetworkReach
import com.orcamobile.core.domain.printer.PrinterConnection
import com.orcamobile.core.domain.printer.PrinterConnectionFactory
import com.orcamobile.core.domain.printer.PrinterRepository
import com.orcamobile.core.domain.printer.PrinterSessions
import com.orcamobile.core.domain.printer.WatchChosenPrinterUseCase
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrinterReach
import com.orcamobile.core.model.SavedPrinter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class WatchChosenPrinterUseCaseTest {

    private val first = SavedPrinter("a", "First", PrintHostConfig(PrintHostType.entries.first(), "http://10.0.0.1"))
    private val second = SavedPrinter("b", "Second", PrintHostConfig(PrintHostType.entries.first(), "http://10.0.0.2"))

    private class Repository(list: List<SavedPrinter>, chosen: String?) : PrinterRepository {
        override val printers = MutableStateFlow(list)
        override val selected = MutableStateFlow(chosen)
        override suspend fun save(printer: SavedPrinter) = Unit
        override suspend fun remove(id: String) = Unit
        override suspend fun select(id: String) = Unit
    }

    /** Printers that report nothing: upload only. */
    private val sessions = PrinterSessions(
        object : PrinterConnectionFactory {
            override fun connect(host: PrintHostConfig): PrinterConnection? = null
        },
    )

    @Test
    fun theChosenPrinterIsFollowed() = runBlocking<Unit> {
        val chosen = WatchChosenPrinterUseCase(Repository(listOf(first, second), "b"), sessions)().first()
        assertEquals(second, chosen?.printer)
        assertEquals(2, chosen?.count)
        assertNull(chosen?.state)
    }

    @Test
    fun withoutAChoiceTheFirstPrinterIsFollowed() = runBlocking<Unit> {
        val chosen = WatchChosenPrinterUseCase(Repository(listOf(first, second), "gone"), sessions)().first()
        assertEquals(first, chosen?.printer)
    }

    @Test
    fun theChosenPrinterSaysHowItIsReached() = runBlocking<Unit> {
        val remote = object : NetworkReach {
            override fun reach(host: String): Flow<PrinterReach> = flowOf(PrinterReach.REMOTE)
            override val localNetwork: Flow<String?> = flowOf(null)
            override val vpnOn: Flow<Boolean> = flowOf(true)
        }
        val chosen = WatchChosenPrinterUseCase(Repository(listOf(first, second), "b"), sessions, remote)().first()
        assertEquals(PrinterReach.REMOTE, chosen?.reach)
        // Without a way to tell, unknown.
        assertEquals(PrinterReach.UNKNOWN, WatchChosenPrinterUseCase(Repository(listOf(first), "a"), sessions)().first()?.reach)
    }

    @Test
    fun noPrintersNoPrinter() = runBlocking<Unit> {
        assertNull(WatchChosenPrinterUseCase(Repository(emptyList(), null), sessions)().first())
    }
}

package com.orcamobile.core.background

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.printer.PrintHostClient
import com.orcamobile.core.domain.printer.PrintHostClientFactory
import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.WatchedPrint
import com.orcamobile.core.model.PrintHostConfig
import com.orcamobile.core.model.PrintHostInfo
import com.orcamobile.core.model.PrintHostType
import com.orcamobile.core.model.PrintStartOptions
import com.orcamobile.core.model.SavedPrinter
import com.orcamobile.core.model.SendRequest
import com.orcamobile.core.model.SendStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

class SendQueueTest {
    private val printer = SavedPrinter("p", "Voron", PrintHostConfig(PrintHostType.MOONRAKER, "voron.local"))
    private val order = CopyOnWriteArrayList<String>()
    private val release = CompletableDeferred<Unit>()

    /** Uploads "slow.gcode" only once released; fails "bad.gcode". */
    private val hosts = object : PrintHostClientFactory {
        override fun create(config: PrintHostConfig) = object : PrintHostClient {
            override suspend fun testConnection() = Result.success(PrintHostInfo("ok"))
            override suspend fun upload(
                localPath: String,
                remoteName: String,
                startPrint: Boolean,
                options: PrintStartOptions,
                onProgress: (sent: Long, total: Long) -> Unit,
            ): Result<Unit> {
                order += remoteName
                if (remoteName == "slow.gcode") release.await()
                onProgress(10, 10)
                return if (remoteName == "bad.gcode") Result.failure(IOException("Disk full")) else Result.success(Unit)
            }
        }
    }

    private val watched = CopyOnWriteArrayList<String>()
    private val watcher = object : PrintWatcher {
        override val watched = MutableStateFlow(emptyList<WatchedPrint>())
        override fun watch(printer: SavedPrinter) {
            this@SendQueueTest.watched += printer.id
        }
        override fun stop(printerId: String) = Unit
    }

    private fun request(name: String, print: Boolean = false) = SendRequest(printer, "/tmp/$name", name, print)

    @Test
    fun `sends go one at a time in order, and a cancelled one is skipped`() = runBlocking {
        val dispatchers = CoroutineDispatchers(Dispatchers.Default, Dispatchers.Default, Dispatchers.Default)
        val queue = DefaultSendQueue(hosts, watcher, NoWork, Notifications, dispatchers)
        val slow = queue.enqueue(request("slow.gcode"))
        val skipped = queue.enqueue(request("skipped.gcode"))
        val bad = queue.enqueue(request("bad.gcode"))
        val printed = queue.enqueue(request("cube.gcode", print = true))
        queue.cancel(skipped)
        release.complete(Unit)

        val done = withTimeout(5_000) { queue.sends.first { list -> list.all { it.status.finished } } }
        assertEquals(listOf("slow.gcode", "bad.gcode", "cube.gcode"), order)
        assertEquals(SendStatus.Sent(false), done.first { it.id == slow }.status)
        assertEquals(SendStatus.Cancelled, done.first { it.id == skipped }.status)
        assertEquals(SendStatus.Failed("Disk full"), done.first { it.id == bad }.status)
        assertIs<SendStatus.Sent>(done.first { it.id == printed }.status)
        // The printer is watched just after its send is marked sent.
        withTimeout(5_000) { while (watched.isEmpty()) delay(10) }
        assertEquals(listOf("p"), watched)

        queue.clearFinished()
        assertEquals(emptyList(), queue.sends.value)
    }

    private object NoWork : WorkKeeper {
        override fun changed() = Unit
    }

    private object Notifications : PrintAlerts {
        override fun paused(printer: SavedPrinter) = Unit
        override fun ended(printer: SavedPrinter, machine: com.orcamobile.core.model.MachineState, fileName: String?) = Unit
        override fun sendFailed(printer: SavedPrinter, fileName: String, message: String) = Unit
    }
}

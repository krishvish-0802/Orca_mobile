package com.orcamobile.feature.discover

import com.orcamobile.core.domain.discover.DownloadBlocked
import com.orcamobile.core.domain.discover.DownloadedModels
import com.orcamobile.core.domain.discover.ModelDownload
import com.orcamobile.core.domain.discover.ModelDownloader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {

    private class FakeDownloader : ModelDownloader {
        val requests = mutableListOf<ModelDownload>()
        val stored = mutableListOf<Pair<String, Int>>()
        var result: Result<DownloadedModels> = Result.success(DownloadedModels("vase.stl", listOf("/m/vase.stl")))
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun download(request: ModelDownload, onProgress: (Long, Long) -> Unit): Result<DownloadedModels> {
            requests += request
            onProgress(50, 200)
            gate?.await()
            return result
        }

        override suspend fun store(name: String, bytes: ByteArray): Result<DownloadedModels> {
            stored += name to bytes.size
            return Result.success(DownloadedModels(name, listOf("/m/$name")))
        }
    }

    private val downloader = FakeDownloader()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a model the page downloads opens on the plate`() = runTest {
        val vm = DiscoverViewModel(downloader)
        val request = ModelDownload("https://files.printables.com/x/vase.stl", cookies = "a=1")
        vm.onIntent(DiscoverIntent.Download(request))

        assertEquals(request, downloader.requests.single())
        assertEquals(DiscoverEvent.OpenModel("/m/vase.stl"), vm.events.first())
        assertNull(vm.state.value.download)
    }

    @Test
    fun `progress shows while downloading, and a second download waits its turn`() = runTest {
        downloader.gate = CompletableDeferred()
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/a/Cube%20v2.3mf")))
        assertEquals(DownloadProgress("Cube v2.3mf", 0.25f), vm.state.value.download)

        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/b.stl")))
        assertEquals(1, downloader.requests.size)

        vm.onIntent(DiscoverIntent.Cancel)
        assertNull(vm.state.value.download)
    }

    @Test
    fun `several models in a download are offered to choose from`() = runTest {
        downloader.result = Result.success(DownloadedModels("set.zip", listOf("/m/a.stl", "/m/b.stl")))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/set.zip")))
        assertEquals(listOf("/m/a.stl", "/m/b.stl"), vm.state.value.choice?.files)

        vm.onIntent(DiscoverIntent.Choose("/m/b.stl"))
        assertEquals(DiscoverEvent.OpenModel("/m/b.stl"), vm.events.first())
        assertNull(vm.state.value.choice)
    }

    @Test
    fun `a bot check hands the download to the page, whose bytes are stored`() = runTest {
        downloader.result = Result.failure(DownloadBlocked("check"))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://makerworld.com/api/v1/design-service/instance/9/f3mf?type=download")))

        assertEquals(DiscoverEvent.FetchInPage("https://makerworld.com/api/v1/design-service/instance/9/f3mf?type=download", "f3mf"), vm.events.first())
        vm.onIntent(DiscoverIntent.PageFetched("Benchy.3mf", ByteArray(3)))

        assertEquals(listOf("Benchy.3mf" to 3), downloader.stored)
        assertEquals(DiscoverEvent.OpenModel("/m/Benchy.3mf"), vm.events.first())
    }

    @Test
    fun `failures say why`() = runTest {
        downloader.result = Result.failure(java.io.IOException("The site sent a web page instead of the file. Sign in"))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/a.3mf")))
        assertEquals("The site sent a web page instead of the file. Sign in", vm.state.value.error)
        assertNull(vm.state.value.download)

        vm.onIntent(DiscoverIntent.UnreadableLink)
        assertEquals("This link doesn't name a model file to open.", vm.state.value.error)
        vm.onIntent(DiscoverIntent.PageFetchFailed("The site answered 403"))
        assertEquals("The site answered 403", vm.state.value.error)
    }

    @Test
    fun `the site shown switches`() {
        val vm = DiscoverViewModel(downloader)
        assertIs<ModelSite>(vm.state.value.site)
        vm.onIntent(DiscoverIntent.SelectSite(ModelSite.PRINTABLES))
        assertEquals(ModelSite.PRINTABLES, vm.state.value.site)
    }
}

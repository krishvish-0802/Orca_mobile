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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {

    private class FakeDownloader : ModelDownloader {
        val requests = mutableListOf<ModelDownload>()
        val stored = mutableListOf<Pair<String, Int>>()
        val results = ArrayDeque<Result<DownloadedModels>>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun download(request: ModelDownload, onProgress: (Long, Long) -> Unit): Result<DownloadedModels> {
            requests += request
            onProgress(50, 200)
            gate?.await()
            return results.removeFirstOrNull() ?: Result.success(DownloadedModels("vase.stl", listOf("/m/1733390000123_vase.stl")))
        }

        override suspend fun store(name: String, bytes: ByteArray): Result<DownloadedModels> {
            stored += name to bytes.size
            return Result.success(DownloadedModels(name, listOf("/m/1733390000456_$name")))
        }
    }

    private val downloader = FakeDownloader()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `downloads collect in the tray, and the ticked ones open together on one plate`() = runTest {
        downloader.results += Result.success(DownloadedModels("lid.stl", listOf("/m/1733390000999_lid.stl")))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://files.example.com/lid.stl")))
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://files.example.com/vase.stl")))

        assertEquals(listOf("lid.stl", "vase.stl"), vm.state.value.tray.map { it.name })
        assertFalse(vm.state.value.trayShown)

        vm.onIntent(DiscoverIntent.ToggleModel("/m/1733390000999_lid.stl"))
        vm.onIntent(DiscoverIntent.ToggleModel("/m/1733390000999_lid.stl"))
        vm.onIntent(DiscoverIntent.OpenOnPlate)

        assertEquals(DiscoverEvent.OpenModels(listOf("/m/1733390000999_lid.stl", "/m/1733390000123_vase.stl")), vm.events.first())
        assertTrue(vm.state.value.tray.isEmpty())
    }

    @Test
    fun `an archive's models all go in the tray, shown, and unticked or removed ones stay off the plate`() = runTest {
        downloader.results += Result.success(DownloadedModels("set.zip", listOf("/m/1733_set/a.stl", "/m/1733_set/b_part.stl", "/m/1733_set/c.stl")))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/set.zip")))

        // Names inside an archive's folder are the archive's own.
        assertEquals(listOf("a.stl", "b_part.stl", "c.stl"), vm.state.value.tray.map { it.name })
        assertTrue(vm.state.value.trayShown)

        vm.onIntent(DiscoverIntent.ToggleModel("/m/1733_set/a.stl"))
        vm.onIntent(DiscoverIntent.RemoveModel("/m/1733_set/c.stl"))
        vm.onIntent(DiscoverIntent.OpenOnPlate)
        assertEquals(DiscoverEvent.OpenModels(listOf("/m/1733_set/b_part.stl")), vm.events.first())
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
    fun `a bot check hands the download to the page, whose bytes are stored`() = runTest {
        downloader.results += Result.failure(DownloadBlocked("check"))
        val vm = DiscoverViewModel(downloader)
        val url = "https://makerworld.com/api/v1/design-service/instance/9/f3mf?type=download"
        vm.onIntent(DiscoverIntent.Download(ModelDownload(url)))

        assertEquals(DiscoverEvent.FetchInPage(url, "f3mf"), vm.events.first())
        vm.onIntent(DiscoverIntent.PageFetched("Benchy.3mf", ByteArray(3)))

        assertEquals(listOf("Benchy.3mf" to 3), downloader.stored)
        assertEquals(listOf("Benchy.3mf"), vm.state.value.tray.map { it.name })
    }

    @Test
    fun `a MakerWorld model's print profiles are asked of the page, and the one chosen fetched`() = runTest {
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.FindProfiles("https://makerworld.com", 1234))
        assertEquals(DiscoverEvent.AskPage("https://makerworld.com", "https://makerworld.com/api/v1/design-service/design/1234"), vm.events.first())
        assertTrue(vm.state.value.loadingProfiles)

        vm.onIntent(
            DiscoverIntent.ProfilesAnswered(
                "https://makerworld.com",
                Result.success("""{"id":1234,"instances":[{"id":55,"title":"0.2mm PLA"},{"id":56,"title":""}]}"""),
            ),
        )
        val choice = vm.state.value.profiles
        assertEquals(listOf(PrintProfile(55, "0.2mm PLA"), PrintProfile(56, "Print profile 56")), choice?.profiles)
        assertFalse(vm.state.value.loadingProfiles)

        vm.onIntent(DiscoverIntent.ChooseProfile(PrintProfile(55, "0.2mm PLA")))
        assertEquals(
            DiscoverEvent.FetchProfileFile("https://makerworld.com/api/v1/design-service/instance/55/f3mf?type=download", "0.2mm PLA"),
            vm.events.first(),
        )
        assertNull(vm.state.value.profiles)
    }

    @Test
    fun `a cookie question the site can't show is asked here, and the answer goes to that site's page`() = runTest {
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.ConsentStuck(ModelSite.PRINTABLES))
        assertEquals(ModelSite.PRINTABLES, vm.state.value.consent)

        vm.onIntent(DiscoverIntent.SelectSite(ModelSite.MAKERWORLD))
        vm.onIntent(DiscoverIntent.AnswerConsent(accept = false))
        assertEquals(DiscoverEvent.AnswerConsent(ModelSite.PRINTABLES, accept = false), vm.events.first())
        assertNull(vm.state.value.consent)
    }

    @Test
    fun `failures say why`() = runTest {
        downloader.results += Result.failure(java.io.IOException("The site sent a web page instead of the file. Sign in"))
        val vm = DiscoverViewModel(downloader)
        vm.onIntent(DiscoverIntent.Download(ModelDownload("https://x/a.3mf")))
        assertEquals("The site sent a web page instead of the file. Sign in", vm.state.value.error)
        assertNull(vm.state.value.download)

        vm.onIntent(DiscoverIntent.ProfilesAnswered("https://makerworld.com", Result.success("""{"code":1,"error":"Please log in"}""")))
        assertEquals("MakerWorld: Please log in", vm.state.value.error)
        vm.onIntent(DiscoverIntent.ProfilesAnswered("https://makerworld.com", Result.failure(Exception("The site answered 403"))))
        assertTrue(vm.state.value.error.orEmpty().contains("Are you signed in?"))
        vm.onIntent(DiscoverIntent.UnreadableLink)
        assertEquals("This link doesn't name a model file to open.", vm.state.value.error)
    }
}

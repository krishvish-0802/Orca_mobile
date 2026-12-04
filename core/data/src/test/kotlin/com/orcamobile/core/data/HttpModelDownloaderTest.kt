package com.orcamobile.core.data

import com.orcamobile.core.common.CoroutineDispatchers
import com.orcamobile.core.domain.discover.DownloadBlocked
import com.orcamobile.core.domain.discover.ModelDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpModelDownloaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer().apply { start() }
    private val dispatchers = CoroutineDispatchers(Dispatchers.Default, Dispatchers.Default, Dispatchers.Default)
    private val downloader by lazy { HttpModelDownloader(folder.root, OkHttpClient(), dispatchers) }

    @After
    fun tearDown() = server.shutdown()

    private fun url(path: String) = server.url(path).toString()

    private fun zip(vararg entries: Pair<String, String>): Buffer {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return Buffer().write(bytes.toByteArray())
    }

    @Test
    fun `a model comes with the browser's session and keeps the name the site gives`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("solid cube").setHeader("Content-Disposition", "attachment; filename=\"Cube v2.stl\""))
        val progress = mutableListOf<Long>()

        val result = downloader.download(
            ModelDownload(url("/files/123?sig=x"), cookies = "session=abc", userAgent = "Orca WebView", referer = "https://www.printables.com/model/1"),
        ) { done, _ -> progress += done }.getOrThrow()

        val request = server.takeRequest()
        assertEquals("session=abc", request.getHeader("Cookie"))
        assertEquals("Orca WebView", request.getHeader("User-Agent"))
        assertEquals("https://www.printables.com/model/1", request.getHeader("Referer"))
        assertEquals("Cube v2.stl", result.name)
        val file = File(result.files.single())
        assertTrue(file.name.endsWith("_Cube v2.stl"))
        assertEquals("solid cube", file.readText())
        assertEquals(10L, progress.last())
    }

    @Test
    fun `an archive is unpacked to its models, flattened inside its own folder`() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setBody(zip("vase.stl" to "a", "parts/vase.stl" to "b", "../../escape.3mf" to "c", "notes.txt" to "d", "__MACOSX/._vase.stl" to "e"))
                .setHeader("Content-Disposition", "attachment; filename=vase_files.zip"),
        )

        val result = downloader.download(ModelDownload(url("/all"))).getOrThrow()

        val files = result.files.map(::File)
        assertEquals(listOf("vase.stl", "vase (1).stl", "escape.3mf"), files.map { it.name })
        assertTrue(files.all { it.parentFile?.parentFile == folder.root && it.parentFile.name.endsWith("_vase_files") })
        assertEquals(listOf("a", "b", "c"), files.map { it.readText() })
    }

    @Test
    fun `a 3MF sent without its extension is opened as one`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody(zip("3D/3dmodel.model" to "<model/>", "[Content_Types].xml" to "x")))
        val result = downloader.download(ModelDownload(url("/api/v1/design-service/instance/9/f3mf"))).getOrThrow()
        assertEquals("f3mf.3mf", result.name)
        assertTrue(result.files.single().endsWith("_f3mf.3mf"))
    }

    @Test
    fun `a bot check is told apart, so the page can fetch the file itself`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(403).setHeader("cf-mitigated", "challenge").setHeader("Content-Type", "text/html").setBody("<html/>"))
        assertIs<DownloadBlocked>(downloader.download(ModelDownload(url("/x.3mf"))).exceptionOrNull())
    }

    @Test
    fun `a web page instead of the file says to sign in`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html>Sign in</html>"))
        val error = downloader.download(ModelDownload(url("/x.3mf"))).exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("Sign in"), error?.message)
        assertTrue(folder.root.listFiles().orEmpty().none { it.isFile })
    }

    @Test
    fun `what isn't a model is refused, naming the formats`() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("PNG").setHeader("Content-Disposition", "attachment; filename=photo.png"))
        val error = downloader.download(ModelDownload(url("/photo"))).exceptionOrNull()
        assertTrue(error?.message.orEmpty().startsWith("photo.png isn't a model"), error?.message)
    }

    @Test
    fun `a file the page fetched itself is stored the same way`() = runBlocking<Unit> {
        val result = downloader.store("../Benchy.3mf", "data".toByteArray()).getOrThrow()
        assertEquals("Benchy.3mf", result.name)
        assertEquals("data", File(result.files.single()).readText())
    }
}

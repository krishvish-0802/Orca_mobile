package com.orcamobile.core.update

import java.io.IOException
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NewestUpdateTest {
    private val branch = "https://example.com/remote-access-build/"
    private val main = "https://example.com/latest-build/"
    private val abis = listOf("arm64-v8a")

    private fun manifest(versionCode: Int) = """{"versionCode": $versionCode, "commit": "c$versionCode", "apks": {"arm64-v8a": "orca-mobile-arm64-v8a.apk"}}"""

    @Test
    fun `a branch build moves on to main's once main is newer`() {
        // The branch was merged: its release stays at 200, main's builds carry on.
        val update = GitHubAppUpdates.newestUpdate(listOf(branch, main), installed = 200, abis) { url ->
            if (url == branch) manifest(200) else manifest(214)
        }
        assertEquals(214, update?.versionCode)
        assertEquals(main + "orca-mobile-arm64-v8a.apk", update?.apkUrl)
    }

    @Test
    fun `the branch's own newer build comes first while it is ahead`() {
        val update = GitHubAppUpdates.newestUpdate(listOf(branch, main), installed = 200, abis) { url ->
            if (url == branch) manifest(210) else manifest(205)
        }
        assertEquals(branch + "orca-mobile-arm64-v8a.apk", update?.apkUrl)
    }

    @Test
    fun `a missing or unreachable channel doesn't stop the other`() {
        assertEquals(214, GitHubAppUpdates.newestUpdate(listOf(branch, main), 200, abis) { url -> if (url == branch) null else manifest(214) }?.versionCode)
        assertEquals(214, GitHubAppUpdates.newestUpdate(listOf(branch, main), 200, abis) { url ->
            if (url == branch) throw IOException("HTTP 500") else manifest(214)
        }?.versionCode)
        assertNull(GitHubAppUpdates.newestUpdate(listOf(branch, main), 214, abis) { manifest(214) })
        // Nothing could be asked: that's a failure to show.
        assertFailsWith<IOException> { GitHubAppUpdates.newestUpdate(listOf(branch, main), 200, abis) { throw IOException("offline") } }
    }
}

package com.orcamobile.app

import android.os.Build
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.orcamobile.app.navigation.OrcaNavHost
import com.orcamobile.core.designsystem.theme.OrcaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** An "Open in OrcaSlicer" link (orcaslicer://open?file=…) the app was opened with. */
    private val link = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        preferFastestRefresh()
        if (savedInstanceState == null) link.value = intent.openLink()
        setContent {
            val pending by link.collectAsState()
            OrcaTheme {
                OrcaNavHost(link = pending, onLinkHandled = { link.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.openLink()?.let { link.value = it }
    }

    /**
     * Asks for the display's fastest refresh rate (120 Hz on most flagships) at
     * its current resolution while the app shows: left to itself the system may
     * hold an app at 60, and every animation and plate turn then moves in steps
     * half as fine.
     */
    private fun preferFastestRefresh() {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
        val current = display?.mode ?: return
        val fastest = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        if (fastest.modeId != window.attributes.preferredDisplayModeId) {
            window.attributes = window.attributes.apply { preferredDisplayModeId = fastest.modeId }
        }
    }

    private fun Intent.openLink(): String? = data?.takeIf { action == Intent.ACTION_VIEW && it.scheme.equals("orcaslicer", ignoreCase = true) }?.toString()
}

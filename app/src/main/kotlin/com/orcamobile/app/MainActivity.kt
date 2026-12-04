package com.orcamobile.app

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

    private fun Intent.openLink(): String? = data?.takeIf { action == Intent.ACTION_VIEW && it.scheme.equals("orcaslicer", ignoreCase = true) }?.toString()
}

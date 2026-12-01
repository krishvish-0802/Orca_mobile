package com.orcamobile.core.background

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Told when sends or watches come and go, to keep the app running while there are any. */
internal interface WorkKeeper {
    fun changed()
}

/** Makes sure [PrinterService] runs while there are sends or watches; it stops itself when there are none. */
@Singleton
internal class BackgroundWork @Inject constructor(@ApplicationContext private val context: Context) : WorkKeeper {
    override fun changed() {
        // Android refuses to start it from the background (Android 12 and later): the work still
        // goes on while the app's process lives, just without the notification keeping it.
        runCatching { ContextCompat.startForegroundService(context, Intent(context, PrinterService::class.java)) }
    }
}

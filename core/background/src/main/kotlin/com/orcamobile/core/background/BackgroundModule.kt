package com.orcamobile.core.background

import com.orcamobile.core.domain.printer.PrintWatcher
import com.orcamobile.core.domain.printer.SendQueue
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal interface BackgroundModule {
    @Binds
    fun sendQueue(impl: DefaultSendQueue): SendQueue

    @Binds
    fun printWatcher(impl: DefaultPrintWatcher): PrintWatcher

    @Binds
    fun workKeeper(impl: BackgroundWork): WorkKeeper

    @Binds
    fun printAlerts(impl: PrintNotifier): PrintAlerts
}

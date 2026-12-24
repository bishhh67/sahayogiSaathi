package com.sahayogisathi.app.di

import com.sahayogisathi.app.engine.AccessibilityNodeActionPerformer
import com.sahayogisathi.app.engine.NodeActionPerformer
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.ScreenUnderstandingManager
import com.sahayogisathi.app.ui.overlay.OverlayController
import com.sahayogisathi.app.ui.overlay.OverlayPort
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ScreenModule {

    @Binds
    @Singleton
    abstract fun bindScreenProvider(impl: ScreenUnderstandingManager): ScreenProvider

    @Binds
    @Singleton
    abstract fun bindOverlayPort(impl: OverlayController): OverlayPort

    @Binds
    @Singleton
    abstract fun bindNodeActionPerformer(impl: AccessibilityNodeActionPerformer): NodeActionPerformer
}

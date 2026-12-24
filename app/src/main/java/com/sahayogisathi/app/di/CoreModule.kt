package com.sahayogisathi.app.di

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.DefaultDispatcherProvider
import com.sahayogisathi.app.core.DispatcherProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object CoreModule {

    @Provides
    @Singleton
    fun provideDispatchers(): DispatcherProvider = DefaultDispatcherProvider()

    /**
     * Process-wide scope for work that must outlive a single screen (teaching sessions that
     * continue while the user is inside WhatsApp, for example). Failures are logged and never
     * crash the process.
     */
    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(dispatchers: DispatcherProvider): CoroutineScope =
        CoroutineScope(
            SupervisorJob() + dispatchers.main + CoroutineExceptionHandler { _, t ->
                AppLog.e("AppScope", "Uncaught coroutine failure", t)
            }
        )
}

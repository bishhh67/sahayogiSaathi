package com.sahayogisathi.app

import android.app.Application
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.engine.SahayogiCommandPipeline
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class SahayogiApp : Application() {

    @Inject
    lateinit var commandPipeline: SahayogiCommandPipeline

    override fun onCreate() {
        super.onCreate()
        AppLog.init(debuggable = BuildConfig.DEBUG)
        commandPipeline.start()
        AppLog.i("SahayogiApp", "Application started (version ${BuildConfig.VERSION_NAME})")
    }
}

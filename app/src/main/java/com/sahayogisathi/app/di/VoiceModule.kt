package com.sahayogisathi.app.di

import com.sahayogisathi.app.engine.AndroidSystemActionLauncher
import com.sahayogisathi.app.engine.SystemActionLauncher
import com.sahayogisathi.app.voice.NepaliSpeechRecognizer
import com.sahayogisathi.app.voice.NepaliTextToSpeech
import com.sahayogisathi.app.voice.SpeechInput
import com.sahayogisathi.app.voice.SpeechOutput
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceModule {

    @Binds
    @Singleton
    abstract fun bindSpeechInput(impl: NepaliSpeechRecognizer): SpeechInput

    @Binds
    @Singleton
    abstract fun bindSpeechOutput(impl: NepaliTextToSpeech): SpeechOutput

    @Binds
    @Singleton
    abstract fun bindSystemActionLauncher(impl: AndroidSystemActionLauncher): SystemActionLauncher
}

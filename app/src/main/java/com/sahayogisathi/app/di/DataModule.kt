package com.sahayogisathi.app.di

import android.content.Context
import androidx.room.Room
import com.sahayogisathi.app.data.AndroidPhoneBookProvider
import com.sahayogisathi.app.data.AppDatabase
import com.sahayogisathi.app.data.CommandHistoryDao
import com.sahayogisathi.app.data.ContactAliasDao
import com.sahayogisathi.app.data.PhoneBookProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "sahayogi_sathi.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideContactAliasDao(db: AppDatabase): ContactAliasDao = db.contactAliasDao()

    @Provides
    fun provideCommandHistoryDao(db: AppDatabase): CommandHistoryDao = db.commandHistoryDao()

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindingsModule {
    @Binds
    @Singleton
    abstract fun bindPhoneBookProvider(impl: AndroidPhoneBookProvider): PhoneBookProvider
}

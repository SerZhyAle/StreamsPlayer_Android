package com.sza.streamsplayer.core.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.sza.streamsplayer.data.repository.SettingsRepositoryImpl
import com.sza.streamsplayer.data.repository.StreamResumeStateRepositoryImpl
import com.sza.streamsplayer.domain.repository.SettingsRepository
import com.sza.streamsplayer.domain.repository.StreamResumeStateRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "streamsplayer_settings")

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsModule {

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(
        impl: SettingsRepositoryImpl
    ): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindStreamResumeStateRepository(
        impl: StreamResumeStateRepositoryImpl
    ): StreamResumeStateRepository

    companion object {
        @Provides
        @Singleton
        fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            context.dataStore
    }
}

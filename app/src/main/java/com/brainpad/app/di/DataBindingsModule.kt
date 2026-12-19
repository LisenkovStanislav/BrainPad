package com.brainpad.app.di

import com.brainpad.app.data.NetworkNoteRepository
import com.brainpad.app.data.NoteRepository
import com.brainpad.app.data.local.NoteLocalDataSource
import com.brainpad.app.data.local.PreferencesSettingsStorage
import com.brainpad.app.data.local.RoomNoteLocalDataSource
import com.brainpad.app.data.network.MemoryTokenProvider
import com.brainpad.app.data.network.TokenProvider
import com.brainpad.feature.settings.data.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindingsModule {

    @Binds
    @Singleton
    abstract fun bindNoteLocalDataSource(
        impl: RoomNoteLocalDataSource
    ): NoteLocalDataSource

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(
        impl: PreferencesSettingsStorage
    ): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindNoteRepository(
        impl: NetworkNoteRepository
    ): NoteRepository

    @Binds
    @Singleton
    abstract fun bindTokenProvider(
        impl: MemoryTokenProvider
    ): TokenProvider
}
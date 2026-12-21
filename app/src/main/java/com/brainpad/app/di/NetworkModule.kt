package com.brainpad.app.di

import com.brainpad.app.data.network.LocalMockServer
import com.brainpad.app.data.network.MemoryTokenProvider
import com.brainpad.app.data.network.NoteApiService
import com.brainpad.app.data.network.createHttpClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.time.Clock
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultDispatcher

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideLocalMockServer(): LocalMockServer {
        return LocalMockServer()
    }

    @Provides
    @Singleton
    fun provideTokenProvider(): MemoryTokenProvider {
        return MemoryTokenProvider("brainpad-secret-token")
    }

    @Provides
    @Singleton
    fun provideHttpClient(
        localMockServer: LocalMockServer,
        tokenProvider: MemoryTokenProvider
    ): HttpClient {
        return createHttpClient(
            baseUrl = Url(localMockServer.baseUrl),
            tokens = tokenProvider,
            enableLogging = true
        )
    }

    @Provides
    @Singleton
    fun provideNoteApiService(client: HttpClient): NoteApiService {
        return NoteApiService(client)
    }

    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemUTC()

    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default
}
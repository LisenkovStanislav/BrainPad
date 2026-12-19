package com.brainpad.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import com.brainpad.app.data.local.BrainPadDatabase
import com.brainpad.app.data.local.MIGRATION_1_2
import com.brainpad.app.data.local.MIGRATION_2_3
import com.brainpad.app.data.local.NoteDao
import com.brainpad.app.data.local.brainPadDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): BrainPadDatabase {
        return Room.databaseBuilder(
            context,
            BrainPadDatabase::class.java,
            "brainpad_room.db"
        )
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }

    @Provides
    fun provideNoteDao(db: BrainPadDatabase): NoteDao {
        return db.noteDao()
    }

    @Provides
    @Singleton
    fun provideSettingsDataStore(@ApplicationContext context: Context): DataStore<Preferences> {
        return context.brainPadDataStore
    }
}
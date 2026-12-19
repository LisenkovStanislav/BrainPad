package com.brainpad.app

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.brainpad.app.data.local.BrainPadDatabase
import com.brainpad.app.data.local.MIGRATION_1_2
import com.brainpad.app.data.local.NoteEntity
import com.brainpad.app.data.local.SharedNoteMetaEntity
import com.brainpad.core.model.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrainPadRoomMigrationTest {

    private lateinit var context: Context
    private val dbName = "brainpad_migration_test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun migration1To2PreservesExistingNotesAndSharedMeta() = runBlocking {
        val v1Callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notes` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `is_favorite` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `shared_note_meta` (
                        `note_owner_id` TEXT NOT NULL,
                        `deep_link_url` TEXT NOT NULL,
                        `expires_at` INTEGER NOT NULL,
                        `last_synced_at` INTEGER NOT NULL,
                        `sync_status` TEXT NOT NULL,
                        PRIMARY KEY(`note_owner_id`),
                        FOREIGN KEY(`note_owner_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_shared_note_meta_note_owner_id` ON `shared_note_meta` (`note_owner_id`)"
                )
                db.execSQL(
                    "INSERT INTO `notes` (`id`, `title`, `content`, `timestamp`, `is_favorite`) VALUES ('n-1', 'Version 1 Note', 'Saved before migration', 1710000000000, 1)"
                )
            }

            override fun onUpgrade(
                db: SupportSQLiteDatabase,
                oldVersion: Int,
                newVersion: Int
            ) = Unit
        }

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(v1Callback)
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            helper.writableDatabase.close()
        }

        val migratedDb = Room.databaseBuilder(
            context,
            BrainPadDatabase::class.java,
            dbName
        )
            .addMigrations(MIGRATION_1_2)
            .build()

        val loaded = migratedDb.noteDao().getNoteWithShareMetaById("n-1")
        assertNotNull(loaded)
        assertEquals("Version 1 Note", loaded?.note?.title)
        assertTrue(loaded?.note?.isFavorite == true)
        assertNull(loaded?.note?.aiSummary)
        migratedDb.close()
    }

    @Test
    fun atomicTransactionUpdatesNoteAndRelatedShareMeta() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            context,
            BrainPadDatabase::class.java
        ).build()

        val dao = db.noteDao()
        val noteEntity = NoteEntity(
            id = "n-100",
            title = "Local Room Note",
            content = "Stored in SQLite",
            timestamp = 1710500000000L,
            isFavorite = false,
            aiSummary = "Structured summary"
        )
        val metaEntity = SharedNoteMetaEntity(
            noteOwnerId = "n-100",
            deepLinkUrl = "brainpad://note/n-100",
            expiresAt = 1711100000000L,
            lastSyncedAt = 1710500000000L,
            syncStatus = SyncStatus.PENDING
        )

        dao.saveNoteWithShareMetaTransaction(noteEntity, metaEntity)

        val observed = dao.observeNotesWithShareMeta(query = "Room", isAscending = false).first()
        assertEquals(1, observed.size)
        assertEquals("brainpad://note/n-100", observed.single().shareMeta?.deepLinkUrl)
        assertEquals(SyncStatus.PENDING, observed.single().shareMeta?.syncStatus)
        db.close()
    }
}
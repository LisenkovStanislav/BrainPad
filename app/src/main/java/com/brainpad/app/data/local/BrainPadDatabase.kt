package com.brainpad.app.data.local

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.brainpad.app.data.network.NoteDto
import com.brainpad.app.model.Note
import com.brainpad.app.model.ReminderStatus
import com.brainpad.app.model.SharedNoteMeta
import com.brainpad.app.model.SyncStatus
import kotlinx.coroutines.flow.Flow

class SyncStatusConverter {
    @TypeConverter
    fun fromSyncStatus(status: SyncStatus): String = status.name

    @TypeConverter
    fun toSyncStatus(value: String): SyncStatus =
        runCatching { SyncStatus.valueOf(value) }.getOrDefault(SyncStatus.SYNCED)

    @TypeConverter
    fun fromReminderStatus(status: ReminderStatus): String = status.name

    @TypeConverter
    fun toReminderStatus(value: String): ReminderStatus =
        runCatching { ReminderStatus.valueOf(value) }.getOrDefault(ReminderStatus.NONE)
}

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val timestamp: Long,
    @ColumnInfo(name = "is_favorite") val isFavorite: Boolean,
    @ColumnInfo(name = "ai_summary") val aiSummary: String? = null,
    @ColumnInfo(name = "reminder_at") val reminderAt: Long? = null,
    @ColumnInfo(name = "reminder_status", defaultValue = "NONE")
    val reminderStatus: ReminderStatus = ReminderStatus.NONE
)

@Entity(
    tableName = "shared_note_meta",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_owner_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["note_owner_id"], unique = true)]
)
data class SharedNoteMetaEntity(
    @PrimaryKey
    @ColumnInfo(name = "note_owner_id") val noteOwnerId: String,
    @ColumnInfo(name = "deep_link_url") val deepLinkUrl: String,
    @ColumnInfo(name = "expires_at") val expiresAt: Long,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: SyncStatus = SyncStatus.SYNCED
)

data class NoteWithShareMeta(
    @Embedded val note: NoteEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "note_owner_id"
    )
    val shareMeta: SharedNoteMetaEntity?
)

fun SharedNoteMetaEntity.toDomain(): SharedNoteMeta = SharedNoteMeta(
    noteOwnerId = noteOwnerId,
    deepLinkUrl = deepLinkUrl,
    expiresAt = expiresAt,
    lastSyncedAt = lastSyncedAt,
    syncStatus = syncStatus
)

fun SharedNoteMeta.toEntity(): SharedNoteMetaEntity = SharedNoteMetaEntity(
    noteOwnerId = noteOwnerId,
    deepLinkUrl = deepLinkUrl,
    expiresAt = expiresAt,
    lastSyncedAt = lastSyncedAt,
    syncStatus = syncStatus
)

fun NoteWithShareMeta.toDomain(): Note = Note(
    id = note.id,
    title = note.title,
    content = note.content,
    timestamp = note.timestamp,
    isFavorite = note.isFavorite,
    aiSummary = note.aiSummary,
    reminderAt = note.reminderAt,
    reminderStatus = note.reminderStatus,
    shareMeta = shareMeta?.toDomain()
)

fun Note.toEntity(): NoteEntity = NoteEntity(
    id = id,
    title = title,
    content = content,
    timestamp = timestamp,
    isFavorite = isFavorite,
    aiSummary = aiSummary,
    reminderAt = reminderAt,
    reminderStatus = reminderStatus
)

fun NoteDto.toEntity(
    preserveFavorite: Boolean? = null,
    aiSummary: String? = null
): NoteEntity = NoteEntity(
    id = id,
    title = title,
    content = content,
    timestamp = if (timestamp > 0L) timestamp else System.currentTimeMillis(),
    isFavorite = preserveFavorite ?: isFavorite,
    aiSummary = aiSummary
)

@Dao
interface NoteDao {

    @Transaction
    @Query(
        """
        SELECT * FROM notes
        WHERE (:query = '' OR title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%')
        ORDER BY
            CASE WHEN :isAscending = 1 THEN timestamp END ASC,
            CASE WHEN :isAscending = 0 THEN timestamp END DESC
        """
    )
    fun observeNotesWithShareMeta(
        query: String,
        isAscending: Boolean
    ): Flow<List<NoteWithShareMeta>>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    fun observeNoteById(id: String): Flow<NoteWithShareMeta?>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteWithShareMetaById(id: String): NoteWithShareMeta?

    @Transaction
    @Query("SELECT * FROM notes WHERE id IN (SELECT note_owner_id FROM shared_note_meta)")
    suspend fun getAllSharedNotes(): List<NoteWithShareMeta>

    @Transaction
    @Query("SELECT * FROM notes WHERE id IN (SELECT note_owner_id FROM shared_note_meta WHERE sync_status != 'SYNCED')")
    suspend fun getPendingSharedNotes(): List<NoteWithShareMeta>

    @Query("SELECT * FROM notes WHERE reminder_status = 'SCHEDULED' AND reminder_at IS NOT NULL")
    suspend fun getScheduledReminderNotes(): List<NoteEntity>

    @Query("UPDATE notes SET reminder_at = :reminderAt, reminder_status = :status WHERE id = :noteId")
    suspend fun updateReminderState(noteId: String, reminderAt: Long?, status: ReminderStatus)

    @Query("SELECT COUNT(*) FROM notes")
    suspend fun countNotes(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotes(notes: List<NoteEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShareMeta(meta: SharedNoteMetaEntity)

    @Query("DELETE FROM shared_note_meta WHERE note_owner_id = :noteId")
    suspend fun deleteShareMeta(noteId: String)

    @Query("UPDATE shared_note_meta SET sync_status = :status, last_synced_at = :syncedAt WHERE note_owner_id = :noteId")
    suspend fun updateShareSyncStatus(noteId: String, status: SyncStatus, syncedAt: Long)

    @Transaction
    suspend fun saveNoteWithShareMetaTransaction(
        note: NoteEntity,
        shareMeta: SharedNoteMetaEntity?
    ) {
        upsertNote(note)
        if (shareMeta != null) {
            upsertShareMeta(shareMeta)
        }
    }

    @Transaction
    suspend fun seedInitialNotesTransaction(
        notes: List<NoteEntity>,
        shareMetas: List<SharedNoteMetaEntity>
    ) {
        if (countNotes() == 0) {
            upsertNotes(notes)
            shareMetas.forEach { upsertShareMeta(it) }
        }
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN ai_summary TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN reminder_at INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN reminder_status TEXT NOT NULL DEFAULT 'NONE'")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN reminder_at INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN reminder_status TEXT NOT NULL DEFAULT 'NONE'")
    }
}

@Database(
    entities = [NoteEntity::class, SharedNoteMetaEntity::class],
    version = 3,
    exportSchema = true
)
@TypeConverters(SyncStatusConverter::class)
abstract class BrainPadDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao

    companion object {
        @Volatile
        private var instance: BrainPadDatabase? = null

        fun getInstance(context: Context): BrainPadDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    BrainPadDatabase::class.java,
                    "brainpad_room.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
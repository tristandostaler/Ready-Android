package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.RecordHistoryEntity
import com.example.data.model.SurvivalGuideEntity
import com.example.data.model.SyncConflictEntity

@Database(
    entities = [
        SurvivalGuideEntity::class,
        ReadyRecordEntity::class,
        PendingMutationEntity::class,
        SyncConflictEntity::class,
        CachedSnapshotEntity::class,
        AiChatEntity::class,
        AiMessageEntity::class,
        RecordHistoryEntity::class,
        DocumentAttachmentEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class FieldsteadDatabase : RoomDatabase() {
    abstract fun survivalGuideDao(): SurvivalGuideDao
    abstract fun readyRecordDao(): ReadyRecordDao
    abstract fun pendingMutationDao(): PendingMutationDao
    abstract fun syncConflictDao(): SyncConflictDao
    abstract fun cachedSnapshotDao(): CachedSnapshotDao
    abstract fun readyAiDao(): ReadyAiDao
    abstract fun recordHistoryDao(): RecordHistoryDao
    abstract fun documentAttachmentDao(): DocumentAttachmentDao

    companion object {
        @Volatile
        private var INSTANCE: FieldsteadDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ready_records ADD COLUMN basePayloadJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE ai_messages ADD COLUMN attachmentsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_conflicts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        collection TEXT NOT NULL,
                        recordId INTEGER NOT NULL,
                        recordTitle TEXT NOT NULL,
                        mutationId INTEGER NOT NULL,
                        localOp TEXT NOT NULL,
                        baseJson TEXT NOT NULL,
                        localJson TEXT NOT NULL,
                        hubJson TEXT NOT NULL,
                        diffFieldsJson TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_sync_conflicts_collection_recordId ON sync_conflicts (collection, recordId)"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS record_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        collection TEXT NOT NULL,
                        recordId INTEGER NOT NULL,
                        recordTitle TEXT NOT NULL,
                        op TEXT NOT NULL,
                        source TEXT NOT NULL DEFAULT 'manual',
                        previousJson TEXT NOT NULL DEFAULT '',
                        afterJson TEXT NOT NULL DEFAULT '',
                        createdAtMillis INTEGER NOT NULL,
                        reverted INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_record_history_createdAtMillis ON record_history (createdAtMillis)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS document_attachments (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        documentId INTEGER NOT NULL,
                        displayName TEXT NOT NULL,
                        mimeType TEXT NOT NULL,
                        localFileName TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL DEFAULT 0,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_document_attachments_documentId ON document_attachments (documentId)"
                )
            }
        }

        fun getInstance(context: Context): FieldsteadDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FieldsteadDatabase::class.java,
                    "fieldstead_offline.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

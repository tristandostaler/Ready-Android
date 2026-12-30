package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.RecordHistoryEntity
import com.example.data.model.SyncConflictEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadyRecordDao {
    @Query("SELECT * FROM ready_records WHERE collection = :collection AND isDeleted = 0 ORDER BY recordId ASC")
    fun observeCollection(collection: String): Flow<List<ReadyRecordEntity>>

    @Query("SELECT * FROM ready_records WHERE isDeleted = 0")
    fun observeAllActive(): Flow<List<ReadyRecordEntity>>

    @Query("SELECT * FROM ready_records WHERE collection = :collection AND recordId = :recordId LIMIT 1")
    suspend fun getByKey(collection: String, recordId: Long): ReadyRecordEntity?

    @Query("SELECT * FROM ready_records WHERE collection = :collection")
    suspend fun getAllForCollection(collection: String): List<ReadyRecordEntity>

    @Query("SELECT MIN(recordId) FROM ready_records")
    suspend fun minRecordId(): Long?

    @Query("SELECT COUNT(*) FROM ready_records")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: ReadyRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<ReadyRecordEntity>)

    @Query("DELETE FROM ready_records WHERE collection = :collection AND recordId = :recordId")
    suspend fun deleteByKey(collection: String, recordId: Long)

    @Query("DELETE FROM ready_records WHERE collection = :collection AND isDirty = 0 AND isDeleted = 0")
    suspend fun deleteCleanForCollection(collection: String)

    @Query("DELETE FROM ready_records WHERE isDirty = 0 AND isDeleted = 0")
    suspend fun deleteAllClean()

    @Query("DELETE FROM ready_records")
    suspend fun deleteAll()

    @Query("UPDATE ready_records SET payloadJson = REPLACE(payloadJson, :old, :new), basePayloadJson = REPLACE(basePayloadJson, :old, :new) WHERE instr(payloadJson || basePayloadJson, :old) > 0")
    suspend fun replaceText(old: String, new: String)
}

@Dao
interface PendingMutationDao {
    @Query("SELECT * FROM pending_mutations ORDER BY id ASC")
    fun observeAll(): Flow<List<PendingMutationEntity>>

    @Query("SELECT COUNT(*) FROM pending_mutations")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM pending_mutations ORDER BY id ASC")
    suspend fun getAllOrdered(): List<PendingMutationEntity>

    @Query("SELECT * FROM pending_mutations WHERE id = :id")
    suspend fun getById(id: Long): PendingMutationEntity?

    /** Not by writing the row back: it may have been changed since it was read. */
    @Query("UPDATE pending_mutations SET retryCount = retryCount + 1, lastError = :error WHERE id = :id")
    suspend fun failed(id: Long, error: String)

    @Query("SELECT * FROM pending_mutations WHERE collection = :collection AND recordId = :recordId ORDER BY id ASC")
    suspend fun getForRecord(collection: String, recordId: Long): List<PendingMutationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(mutation: PendingMutationEntity): Long

    @Update
    suspend fun update(mutation: PendingMutationEntity)

    @Query("DELETE FROM pending_mutations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_mutations WHERE collection = :collection AND recordId = :recordId")
    suspend fun deleteForRecord(collection: String, recordId: Long)

    @Query("DELETE FROM pending_mutations")
    suspend fun clearAll()

    @Query("UPDATE pending_mutations SET payloadJson = REPLACE(payloadJson, :old, :new) WHERE instr(payloadJson, :old) > 0")
    suspend fun replaceText(old: String, new: String)
}

@Dao
interface SyncConflictDao {
    @Query("SELECT * FROM sync_conflicts ORDER BY createdAtMillis DESC, id DESC")
    fun observeAll(): Flow<List<SyncConflictEntity>>

    @Query("SELECT COUNT(*) FROM sync_conflicts")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM sync_conflicts ORDER BY createdAtMillis DESC, id DESC")
    suspend fun getAll(): List<SyncConflictEntity>

    @Query("SELECT * FROM sync_conflicts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SyncConflictEntity?

    @Query("SELECT * FROM sync_conflicts WHERE collection = :collection AND recordId = :recordId LIMIT 1")
    suspend fun getByRecord(collection: String, recordId: Long): SyncConflictEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conflict: SyncConflictEntity): Long

    @Query("DELETE FROM sync_conflicts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sync_conflicts WHERE collection = :collection AND recordId = :recordId")
    suspend fun deleteByRecord(collection: String, recordId: Long)

    @Query("DELETE FROM sync_conflicts")
    suspend fun clearAll()

    @Query("UPDATE sync_conflicts SET baseJson = REPLACE(baseJson, :old, :new), localJson = REPLACE(localJson, :old, :new), hubJson = REPLACE(hubJson, :old, :new) WHERE instr(baseJson || localJson || hubJson, :old) > 0")
    suspend fun replaceText(old: String, new: String)
}

@Dao
interface CachedSnapshotDao {
    @Query("SELECT * FROM cached_snapshots WHERE `key` = :key LIMIT 1")
    fun observeSnapshot(key: String): Flow<CachedSnapshotEntity?>

    @Query("SELECT * FROM cached_snapshots WHERE `key` = :key LIMIT 1")
    suspend fun getSnapshot(key: String): CachedSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: CachedSnapshotEntity)

    @Query("DELETE FROM cached_snapshots")
    suspend fun clearAll()
}

@Dao
interface RecordHistoryDao {
    @Query("SELECT * FROM record_history ORDER BY createdAtMillis DESC, id DESC LIMIT 200")
    fun observeRecent(): Flow<List<RecordHistoryEntity>>

    @Query("SELECT * FROM record_history ORDER BY createdAtMillis DESC, id DESC LIMIT 200")
    suspend fun getRecent(): List<RecordHistoryEntity>

    /** Deletions of [collection] that were not undone. */
    @Query("SELECT * FROM record_history WHERE collection = :collection AND op = 'DELETE' AND reverted = 0")
    suspend fun deleted(collection: String): List<RecordHistoryEntity>

    @Query("SELECT * FROM record_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: RecordHistoryEntity): Long

    @Query("SELECT MIN(recordId) FROM record_history")
    suspend fun minRecordId(): Long?

    @Query("UPDATE record_history SET recordId = :new WHERE collection = :collection AND recordId = :old")
    suspend fun renumber(collection: String, old: Long, new: Long)

    @Query("UPDATE record_history SET reverted = 1 WHERE id = :id")
    suspend fun markReverted(id: Long)

    @Query("DELETE FROM record_history")
    suspend fun clearAll()

    @Query("UPDATE record_history SET previousJson = REPLACE(previousJson, :old, :new), afterJson = REPLACE(afterJson, :old, :new) WHERE instr(previousJson || afterJson, :old) > 0")
    suspend fun replaceText(old: String, new: String)
}

@Dao
interface DocumentAttachmentDao {
    @Query("SELECT * FROM document_attachments ORDER BY createdAtMillis DESC, id DESC")
    fun observeAll(): Flow<List<DocumentAttachmentEntity>>

    @Query("SELECT * FROM document_attachments ORDER BY id ASC")
    suspend fun getAll(): List<DocumentAttachmentEntity>

    @Query("UPDATE document_attachments SET documentId = :newId WHERE documentId = :oldId")
    suspend fun moveToDocument(oldId: Long, newId: Long)

    @Query("SELECT * FROM document_attachments WHERE documentId = :documentId ORDER BY createdAtMillis DESC")
    suspend fun getForDocument(documentId: Long): List<DocumentAttachmentEntity>

    @Query("SELECT * FROM document_attachments WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DocumentAttachmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(attachment: DocumentAttachmentEntity): Long

    @Query("DELETE FROM document_attachments WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM document_attachments WHERE documentId = :documentId")
    suspend fun deleteForDocument(documentId: Long)
}

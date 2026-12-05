package com.offlineconnect.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.offlineconnect.data.local.entity.EncryptionKeyMetadataEntity
import com.offlineconnect.data.local.entity.EncryptionKeyType
import com.offlineconnect.data.local.entity.NearbyPeerEntity
import com.offlineconnect.data.local.entity.PeerConnectionState
import com.offlineconnect.data.local.entity.RelayQueueEntity
import com.offlineconnect.data.local.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MeshAndSyncDao {
    @Query("SELECT * FROM relay_queue ORDER BY priority DESC, createdAt ASC")
    fun observeRelayQueue(): Flow<List<RelayQueueEntity>>

    @Query("SELECT * FROM relay_queue WHERE expiresAt > :now ORDER BY priority DESC, createdAt ASC")
    suspend fun getActiveRelayEnvelopes(now: Long): List<RelayQueueEntity>

    @Query("SELECT * FROM relay_queue WHERE envelopeId = :envelopeId LIMIT 1")
    suspend fun getRelayEnvelope(envelopeId: String): RelayQueueEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM relay_queue WHERE envelopeId = :envelopeId)")
    suspend fun hasRelayEnvelope(envelopeId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRelayEnvelope(item: RelayQueueEntity): Long

    @Query(
        "UPDATE relay_queue SET remainingSprayCopies = :copies, forwardedToPeerIdsJson = :forwardedJson WHERE envelopeId = :envelopeId",
    )
    suspend fun updateRelayProgress(envelopeId: String, copies: Int, forwardedJson: String)

    @Query("DELETE FROM relay_queue WHERE messageId = :messageId")
    suspend fun deleteRelayByMessageId(messageId: String)

    @Query("DELETE FROM relay_queue WHERE expiresAt <= :now")
    suspend fun pruneExpiredEnvelopes(now: Long): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM relay_queue")
    suspend fun getRelayStorageBytes(): Long

    @Query("DELETE FROM relay_queue WHERE envelopeId IN (SELECT envelopeId FROM relay_queue ORDER BY priority ASC, createdAt ASC LIMIT :count)")
    suspend fun evictOldestRelayEnvelopes(count: Int)

    @Query("SELECT * FROM nearby_peers ORDER BY connectionState DESC, lastSeenAt DESC")
    fun observeNearbyPeers(): Flow<List<NearbyPeerEntity>>

    @Query("SELECT * FROM nearby_peers WHERE connectionState = :state")
    suspend fun getPeersByState(state: PeerConnectionState): List<NearbyPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNearbyPeer(peer: NearbyPeerEntity)

    @Query("UPDATE nearby_peers SET connectionState = :state, lastSeenAt = :timestamp WHERE peerId = :peerId")
    suspend fun updatePeerState(peerId: String, state: PeerConnectionState, timestamp: Long)

    @Query("DELETE FROM nearby_peers WHERE lastSeenAt < :staleBefore AND connectionState != 'CONNECTED'")
    suspend fun pruneStalePeers(staleBefore: Long)

    @Query("SELECT * FROM sync_state WHERE syncKey = :syncKey LIMIT 1")
    suspend fun getSyncState(syncKey: String): SyncStateEntity?

    @Query("SELECT * FROM sync_state")
    fun observeAllSyncStates(): Flow<List<SyncStateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: SyncStateEntity)

    @Query("SELECT * FROM encryption_key_metadata WHERE userId = :userId AND isActive = 1")
    fun observeActiveKeys(userId: String): Flow<List<EncryptionKeyMetadataEntity>>

    @Query("SELECT * FROM encryption_key_metadata WHERE userId = :userId AND keyType = :keyType AND isActive = 1 LIMIT 1")
    suspend fun getActiveKey(userId: String, keyType: EncryptionKeyType): EncryptionKeyMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertKeyMetadata(metadata: EncryptionKeyMetadataEntity)
}

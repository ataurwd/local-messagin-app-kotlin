package com.offlineconnect.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.offlineconnect.data.local.entity.ConversationEntity
import com.offlineconnect.data.local.entity.ConversationMemberEntity
import com.offlineconnect.data.local.entity.DeliveryStatus
import com.offlineconnect.data.local.entity.MessageEntity
import com.offlineconnect.data.local.entity.MessageReceiptEntity
import com.offlineconnect.data.local.entity.PendingMessageEntity
import com.offlineconnect.data.local.entity.TransportChannel
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE isArchived = 0 ORDER BY lastMessageAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query(
        "SELECT * FROM conversations WHERE isArchived = 0 AND (title LIKE '%' || :query || '%' OR lastMessagePreview LIKE '%' || :query || '%') ORDER BY lastMessageAt DESC",
    )
    fun searchConversations(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE conversationId = :conversationId LIMIT 1")
    suspend fun getById(conversationId: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE peerUserId = :peerUserId LIMIT 1")
    suspend fun getDirectByPeer(peerUserId: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversation(conversation: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMember(member: ConversationMemberEntity)

    @Query("UPDATE conversations SET unreadCount = 0 WHERE conversationId = :conversationId")
    suspend fun clearUnreadCount(conversationId: String)

    @Query(
        "UPDATE conversations SET lastMessageId = :messageId, lastMessagePreview = :preview, lastMessageAt = :timestamp, unreadCount = unreadCount + :unreadDelta WHERE conversationId = :conversationId",
    )
    suspend fun updateLastMessage(
        conversationId: String,
        messageId: String,
        preview: String?,
        timestamp: Long,
        unreadDelta: Int,
    )
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE messageId = :messageId LIMIT 1")
    suspend fun getById(messageId: String): MessageEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE messageId = :messageId)")
    suspend fun exists(messageId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query(
        "UPDATE messages SET deliveryStatus = :status, transportChannel = :channel, sentAt = COALESCE(sentAt, :timestamp) WHERE messageId = :messageId",
    )
    suspend fun updateStatus(
        messageId: String,
        status: DeliveryStatus,
        channel: TransportChannel,
        timestamp: Long,
    )

    @Query("UPDATE messages SET deliveryStatus = :status, deliveredAt = COALESCE(deliveredAt, :timestamp) WHERE messageId = :messageId")
    suspend fun markDelivered(messageId: String, status: DeliveryStatus = DeliveryStatus.DELIVERED, timestamp: Long)

    @Query("UPDATE messages SET deliveryStatus = :status, readAt = COALESCE(readAt, :timestamp) WHERE messageId = :messageId")
    suspend fun markRead(messageId: String, status: DeliveryStatus = DeliveryStatus.READ, timestamp: Long)

    @Query("SELECT COUNT(*) FROM messages WHERE deliveryStatus IN ('QUEUED_LOCAL', 'PENDING_RELAY', 'FAILED') AND isIncoming = 0")
    fun observePendingOutboundCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReceipt(receipt: MessageReceiptEntity)

    @Query("SELECT * FROM message_receipts WHERE syncedToServer = 0")
    suspend fun getUnsyncedReceipts(): List<MessageReceiptEntity>

    @Query("UPDATE message_receipts SET syncedToServer = 1 WHERE receiptId = :receiptId")
    suspend fun markReceiptSynced(receiptId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueuePending(pending: PendingMessageEntity)

    @Query("SELECT * FROM pending_messages WHERE nextAttemptAt <= :now AND retryCount < maxRetries ORDER BY createdAt ASC")
    suspend fun getDuePendingMessages(now: Long): List<PendingMessageEntity>

    @Query("DELETE FROM pending_messages WHERE messageId = :messageId")
    suspend fun removePending(messageId: String)

    @Query("UPDATE pending_messages SET retryCount = retryCount + 1, nextAttemptAt = :nextAttemptAt, lastError = :error WHERE messageId = :messageId")
    suspend fun recordPendingFailure(messageId: String, nextAttemptAt: Long, error: String?)
}

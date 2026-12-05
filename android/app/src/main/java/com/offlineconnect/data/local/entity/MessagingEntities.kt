package com.offlineconnect.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["conversationId"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("conversationId"),
        Index("senderId"),
        Index("recipientId"),
        Index("createdAt"),
        Index("deliveryStatus"),
    ],
)
data class MessageEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val senderId: String,
    val recipientId: String,
    val senderDeviceId: String,
    val plaintextContent: String? = null,
    val encryptedPayload: String,
    val nonce: String,
    val ratchetHeader: String,
    val signature: String,
    val transportChannel: TransportChannel = TransportChannel.ONLINE,
    val deliveryStatus: DeliveryStatus = DeliveryStatus.QUEUED_LOCAL,
    val hopCount: Int = 0,
    val isIncoming: Boolean = false,
    val createdAt: Long,
    val sentAt: Long? = null,
    val deliveredAt: Long? = null,
    val readAt: Long? = null,
    val expiresAt: Long? = null,
)

@Entity(
    tableName = "message_receipts",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["messageId"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("messageId")],
)
data class MessageReceiptEntity(
    @PrimaryKey val receiptId: String,
    val messageId: String,
    val recipientUserId: String,
    val recipientDeviceId: String,
    val status: ReceiptStatus,
    val viaChannel: TransportChannel,
    val timestamp: Long,
    val syncedToServer: Boolean = false,
)

@Entity(
    tableName = "pending_messages",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["messageId"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("nextAttemptAt")],
)
data class PendingMessageEntity(
    @PrimaryKey val messageId: String,
    val retryCount: Int = 0,
    val maxRetries: Int = 10,
    val nextAttemptAt: Long,
    val preferredChannel: PreferredChannel = PreferredChannel.AUTO,
    val lastError: String? = null,
    val createdAt: Long,
)

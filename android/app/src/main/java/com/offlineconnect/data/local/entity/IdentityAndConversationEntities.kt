package com.offlineconnect.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "local_users")
data class LocalUserEntity(
    @PrimaryKey val userId: String,
    val displayName: String,
    val username: String? = null,
    val email: String? = null,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val keyFingerprint: String,
    val registrationStatus: RegistrationStatus = RegistrationStatus.LOCAL_ONLY,
    val relayModeEnabled: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "local_devices",
    foreignKeys = [
        ForeignKey(
            entity = LocalUserEntity::class,
            parentColumns = ["userId"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class LocalDeviceEntity(
    @PrimaryKey val deviceId: String,
    val userId: String,
    val deviceName: String,
    val platform: String = "ANDROID",
    val fcmToken: String? = null,
    val isCurrentDevice: Boolean = true,
    val lastSeenAt: Long,
    val createdAt: Long,
)

@Entity(
    tableName = "contacts",
    indices = [Index("username"), Index("keyFingerprint")],
)
data class ContactEntity(
    @PrimaryKey val contactUserId: String,
    val displayName: String,
    val username: String? = null,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val keyFingerprint: String,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val isBlocked: Boolean = false,
    val lastSeenOnlineAt: Long? = null,
    val lastSeenNearbyAt: Long? = null,
    val createdAt: Long,
)

@Entity(
    tableName = "conversations",
    indices = [Index("lastMessageAt"), Index("peerUserId")],
)
data class ConversationEntity(
    @PrimaryKey val conversationId: String,
    val type: ConversationType = ConversationType.DIRECT,
    val title: String? = null,
    val peerUserId: String? = null,
    val lastMessageId: String? = null,
    val lastMessagePreview: String? = null,
    val lastMessageAt: Long = 0L,
    val unreadCount: Int = 0,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "conversation_members",
    primaryKeys = ["conversationId", "userId"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["conversationId"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class ConversationMemberEntity(
    val conversationId: String,
    val userId: String,
    val role: String = "MEMBER",
    val joinedAt: Long,
)

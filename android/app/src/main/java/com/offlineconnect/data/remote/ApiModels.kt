package com.offlineconnect.data.remote

import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequestDto(
    val userId: String,
    val deviceId: String,
    val deviceName: String,
    val displayName: String,
    val username: String? = null,
    val email: String? = null,
    val password: String,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val keyFingerprint: String,
    val fcmToken: String? = null,
)

@Serializable
data class LoginRequestDto(
    val identifier: String,
    val password: String,
    val deviceId: String,
    val deviceName: String,
    val fcmToken: String? = null,
)

@Serializable
data class RefreshRequestDto(
    val refreshToken: String,
    val deviceId: String,
)

@Serializable
data class RemoteUserDto(
    val id: String,
    val username: String? = null,
    val email: String? = null,
    val displayName: String,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val keyFingerprint: String,
)

@Serializable
data class RemoteDeviceDto(
    val id: String,
    val deviceName: String,
)

@Serializable
data class AuthResponseDto(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: String,
    val user: RemoteUserDto,
    val device: RemoteDeviceDto,
)

@Serializable
data class SendMessageRequestDto(
    val messageId: String,
    val conversationId: String,
    val recipientId: String,
    val encryptedPayload: String,
    val nonce: String,
    val ratchetHeader: String,
    val signature: String,
    val clientCreatedAt: String? = null,
)

@Serializable
data class RemoteEncryptedMessageDto(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val recipientId: String,
    val senderDeviceId: String,
    val encryptedPayload: String,
    val nonce: String,
    val ratchetHeader: String,
    val signature: String,
    val clientCreatedAt: String,
    val serverReceivedAt: String,
)

@Serializable
data class SendMessageResponseDto(
    val message: RemoteEncryptedMessageDto,
    val duplicate: Boolean,
)

@Serializable
data class UpdateReceiptRequestDto(
    val messageId: String,
    val status: String,
)

@Serializable
data class SyncDeltaResponseDto(
    val messages: List<RemoteEncryptedMessageDto> = emptyList(),
    val pendingQueueCount: Int = 0,
    val nextCursor: String,
    val hasMore: Boolean = false,
)

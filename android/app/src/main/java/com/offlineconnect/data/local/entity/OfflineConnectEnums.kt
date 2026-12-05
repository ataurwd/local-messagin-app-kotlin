package com.offlineconnect.data.local.entity

import androidx.room.TypeConverter

enum class RegistrationStatus {
    LOCAL_ONLY,
    REGISTERED,
}

enum class VerificationStatus {
    UNVERIFIED,
    QR_VERIFIED,
    KEY_CHANGED,
}

enum class ConversationType {
    DIRECT,
    GROUP,
}

enum class TransportChannel {
    ONLINE,
    NEARBY_DIRECT,
    WIFI_DIRECT,
    BLE,
    MESH_RELAY,
}

enum class DeliveryStatus {
    COMPOSING,
    QUEUED_LOCAL,
    SENDING,
    SENT_ONLINE,
    PENDING_RELAY,
    RELAYED,
    DELIVERED,
    READ,
    FAILED,
}

enum class ReceiptStatus {
    DELIVERED,
    READ,
}

enum class PreferredChannel {
    AUTO,
    ONLINE,
    OFFLINE,
}

enum class EnvelopeType {
    MESSAGE,
    DELIVERY_ACK,
}

enum class OfflineTransportType {
    NEARBY_CONNECTIONS,
    WIFI_DIRECT,
    BLE,
}

enum class PeerConnectionState {
    DISCOVERED,
    PAIRING,
    CONNECTED,
    DISCONNECTED,
}

enum class EncryptionKeyType {
    IDENTITY_ED25519,
    IDENTITY_X25519,
    SIGNED_PREKEY,
    ONE_TIME_PREKEY,
    SESSION_ROOT,
}

class OfflineConnectConverters {
    @TypeConverter fun fromRegistrationStatus(v: RegistrationStatus): String = v.name
    @TypeConverter fun toRegistrationStatus(v: String): RegistrationStatus = RegistrationStatus.valueOf(v)

    @TypeConverter fun fromVerificationStatus(v: VerificationStatus): String = v.name
    @TypeConverter fun toVerificationStatus(v: String): VerificationStatus = VerificationStatus.valueOf(v)

    @TypeConverter fun fromConversationType(v: ConversationType): String = v.name
    @TypeConverter fun toConversationType(v: String): ConversationType = ConversationType.valueOf(v)

    @TypeConverter fun fromTransportChannel(v: TransportChannel): String = v.name
    @TypeConverter fun toTransportChannel(v: String): TransportChannel = TransportChannel.valueOf(v)

    @TypeConverter fun fromDeliveryStatus(v: DeliveryStatus): String = v.name
    @TypeConverter fun toDeliveryStatus(v: String): DeliveryStatus = DeliveryStatus.valueOf(v)

    @TypeConverter fun fromReceiptStatus(v: ReceiptStatus): String = v.name
    @TypeConverter fun toReceiptStatus(v: String): ReceiptStatus = ReceiptStatus.valueOf(v)

    @TypeConverter fun fromPreferredChannel(v: PreferredChannel): String = v.name
    @TypeConverter fun toPreferredChannel(v: String): PreferredChannel = PreferredChannel.valueOf(v)

    @TypeConverter fun fromEnvelopeType(v: EnvelopeType): String = v.name
    @TypeConverter fun toEnvelopeType(v: String): EnvelopeType = EnvelopeType.valueOf(v)

    @TypeConverter fun fromOfflineTransportType(v: OfflineTransportType): String = v.name
    @TypeConverter fun toOfflineTransportType(v: String): OfflineTransportType = OfflineTransportType.valueOf(v)

    @TypeConverter fun fromPeerConnectionState(v: PeerConnectionState): String = v.name
    @TypeConverter fun toPeerConnectionState(v: String): PeerConnectionState = PeerConnectionState.valueOf(v)

    @TypeConverter fun fromEncryptionKeyType(v: EncryptionKeyType): String = v.name
    @TypeConverter fun toEncryptionKeyType(v: String): EncryptionKeyType = EncryptionKeyType.valueOf(v)
}

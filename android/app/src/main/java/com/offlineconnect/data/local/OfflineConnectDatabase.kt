package com.offlineconnect.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.offlineconnect.data.local.dao.ContactDao
import com.offlineconnect.data.local.dao.ConversationDao
import com.offlineconnect.data.local.dao.IdentityDao
import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.dao.MessageDao
import com.offlineconnect.data.local.entity.ContactEntity
import com.offlineconnect.data.local.entity.ConversationEntity
import com.offlineconnect.data.local.entity.ConversationMemberEntity
import com.offlineconnect.data.local.entity.EncryptionKeyMetadataEntity
import com.offlineconnect.data.local.entity.LocalDeviceEntity
import com.offlineconnect.data.local.entity.LocalUserEntity
import com.offlineconnect.data.local.entity.MessageEntity
import com.offlineconnect.data.local.entity.MessageReceiptEntity
import com.offlineconnect.data.local.entity.NearbyPeerEntity
import com.offlineconnect.data.local.entity.OfflineConnectConverters
import com.offlineconnect.data.local.entity.PendingMessageEntity
import com.offlineconnect.data.local.entity.RelayQueueEntity
import com.offlineconnect.data.local.entity.SyncStateEntity

@Database(
    entities = [
        LocalUserEntity::class,
        LocalDeviceEntity::class,
        ContactEntity::class,
        ConversationEntity::class,
        ConversationMemberEntity::class,
        MessageEntity::class,
        MessageReceiptEntity::class,
        PendingMessageEntity::class,
        RelayQueueEntity::class,
        NearbyPeerEntity::class,
        SyncStateEntity::class,
        EncryptionKeyMetadataEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(OfflineConnectConverters::class)
abstract class OfflineConnectDatabase : RoomDatabase() {
    abstract fun identityDao(): IdentityDao
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun meshAndSyncDao(): MeshAndSyncDao
}

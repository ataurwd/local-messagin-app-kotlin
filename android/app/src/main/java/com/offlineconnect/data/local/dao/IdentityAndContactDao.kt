package com.offlineconnect.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.offlineconnect.data.local.entity.ContactEntity
import com.offlineconnect.data.local.entity.LocalDeviceEntity
import com.offlineconnect.data.local.entity.LocalUserEntity
import com.offlineconnect.data.local.entity.RegistrationStatus
import com.offlineconnect.data.local.entity.VerificationStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface IdentityDao {
    @Query("SELECT * FROM local_users LIMIT 1")
    fun observeLocalUser(): Flow<LocalUserEntity?>

    @Query("SELECT * FROM local_users LIMIT 1")
    suspend fun getLocalUser(): LocalUserEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocalUser(user: LocalUserEntity)

    @Query("UPDATE local_users SET relayModeEnabled = :enabled, updatedAt = :updatedAt WHERE userId = :userId")
    suspend fun setRelayMode(userId: String, enabled: Boolean, updatedAt: Long)

    @Query(
        "UPDATE local_users SET username = :username, email = :email, registrationStatus = :status, updatedAt = :updatedAt WHERE userId = :userId",
    )
    suspend fun markRegistered(
        userId: String,
        username: String?,
        email: String?,
        status: RegistrationStatus = RegistrationStatus.REGISTERED,
        updatedAt: Long,
    )

    @Query("SELECT * FROM local_devices WHERE isCurrentDevice = 1 LIMIT 1")
    suspend fun getCurrentDevice(): LocalDeviceEntity?

    @Query("SELECT * FROM local_devices ORDER BY lastSeenAt DESC")
    fun observeDevices(): Flow<List<LocalDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(device: LocalDeviceEntity)

    @Query("DELETE FROM local_users")
    suspend fun clearLocalUsers()
}

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts WHERE isBlocked = 0 ORDER BY displayName ASC")
    fun observeContacts(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE contactUserId = :userId LIMIT 1")
    suspend fun getById(userId: String): ContactEntity?

    @Query("SELECT * FROM contacts WHERE contactUserId = :userId LIMIT 1")
    fun observeById(userId: String): Flow<ContactEntity?>

    @Query(
        "SELECT * FROM contacts WHERE isBlocked = 0 AND (displayName LIKE '%' || :query || '%' OR username LIKE '%' || :query || '%' OR contactUserId LIKE '%' || :query || '%') ORDER BY displayName ASC",
    )
    fun searchLocalContacts(query: String): Flow<List<ContactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactEntity)

    @Query("UPDATE contacts SET verificationStatus = :status WHERE contactUserId = :userId")
    suspend fun updateVerificationStatus(userId: String, status: VerificationStatus)

    @Query("UPDATE contacts SET lastSeenNearbyAt = :timestamp WHERE contactUserId = :userId")
    suspend fun updateLastSeenNearby(userId: String, timestamp: Long)
}

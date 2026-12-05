package com.offlineconnect.domain.identity

import android.os.Build
import com.offlineconnect.core.crypto.AndroidKeystoreManager
import com.offlineconnect.core.crypto.CryptoEngine
import com.offlineconnect.core.crypto.SecretStorageCipher
import com.offlineconnect.data.local.dao.ContactDao
import com.offlineconnect.data.local.dao.IdentityDao
import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.entity.ContactEntity
import com.offlineconnect.data.local.entity.EncryptionKeyMetadataEntity
import com.offlineconnect.data.local.entity.EncryptionKeyType
import com.offlineconnect.data.local.entity.LocalDeviceEntity
import com.offlineconnect.data.local.entity.LocalUserEntity
import com.offlineconnect.data.local.entity.RegistrationStatus
import com.offlineconnect.data.local.entity.VerificationStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class QrIdentityPayload(
    val v: Int = 1,
    val userId: String,
    val displayName: String,
    val username: String? = null,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val keyFingerprint: String,
)

/**
 * Manages the Hybrid Identity lifecycle:
 * - Offline-first generation of permanent User ID (usr_...) & Device ID (dev_...)
 * - Hardware-backed Keystore wrapping of Ed25519 + X25519 private keys
 * - QR identity payload generation & cryptographic fingerprint verification
 * - Seamless online account linking without ever changing userId
 */
@Singleton
class IdentityManager @Inject constructor(
    private val identityDao: IdentityDao,
    private val contactDao: ContactDao,
    private val meshAndSyncDao: MeshAndSyncDao,
    private val cryptoEngine: CryptoEngine,
    private val secretStorage: SecretStorageCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun observeLocalUser(): Flow<LocalUserEntity?> = identityDao.observeLocalUser()

    suspend fun getLocalUser(): LocalUserEntity? = identityDao.getLocalUser()

    suspend fun getCurrentDevice(): LocalDeviceEntity? = identityDao.getCurrentDevice()

    suspend fun createOfflineIdentity(displayName: String): LocalUserEntity {
        val existing = identityDao.getLocalUser()
        if (existing != null) return existing

        val now = System.currentTimeMillis()
        val userId = "usr_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val deviceId = "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}"

        val signingKeys = cryptoEngine.generateEd25519KeyPair()
        val identityKeys = cryptoEngine.generateX25519KeyPair()
        val fingerprint = cryptoEngine.computeKeyFingerprint(
            signingPublicKey = signingKeys.publicKey,
            identityPublicKey = identityKeys.publicKey,
        )

        val wrappedSigningPriv = secretStorage.encryptSecret(
            AndroidKeystoreManager.MASTER_KEY_ALIAS,
            signingKeys.privateKey,
        )
        val wrappedIdentityPriv = secretStorage.encryptSecret(
            AndroidKeystoreManager.MASTER_KEY_ALIAS,
            identityKeys.privateKey,
        )

        secretStorage.saveWrappedKey(KEY_SIGNING_PRIVATE, wrappedSigningPriv)
        secretStorage.saveWrappedKey(KEY_IDENTITY_PRIVATE, wrappedIdentityPriv)

        val localUser = LocalUserEntity(
            userId = userId,
            displayName = displayName.trim().ifBlank { "Offline User" },
            identityPublicKey = identityKeys.publicKeyBase64,
            signingPublicKey = signingKeys.publicKeyBase64,
            keyFingerprint = fingerprint,
            registrationStatus = RegistrationStatus.LOCAL_ONLY,
            relayModeEnabled = false,
            createdAt = now,
            updatedAt = now,
        )

        val deviceName = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }
            .getOrDefault("Android Device")
            .ifBlank { "Android Device" }

        val localDevice = LocalDeviceEntity(
            deviceId = deviceId,
            userId = userId,
            deviceName = deviceName,
            platform = "ANDROID",
            isCurrentDevice = true,
            lastSeenAt = now,
            createdAt = now,
        )

        identityDao.upsertLocalUser(localUser)
        identityDao.upsertDevice(localDevice)

        meshAndSyncDao.upsertKeyMetadata(
            EncryptionKeyMetadataEntity(
                keyId = "ed25519_$userId",
                userId = userId,
                keyType = EncryptionKeyType.IDENTITY_ED25519,
                keystoreAlias = AndroidKeystoreManager.MASTER_KEY_ALIAS,
                publicKeyBase64 = signingKeys.publicKeyBase64,
                createdAt = now,
            ),
        )
        meshAndSyncDao.upsertKeyMetadata(
            EncryptionKeyMetadataEntity(
                keyId = "x25519_$userId",
                userId = userId,
                keyType = EncryptionKeyType.IDENTITY_X25519,
                keystoreAlias = AndroidKeystoreManager.MASTER_KEY_ALIAS,
                publicKeyBase64 = identityKeys.publicKeyBase64,
                createdAt = now,
            ),
        )

        return localUser
    }

    fun getLocalSigningPrivateKey(): ByteArray {
        val wrapped = secretStorage.loadWrappedKey(KEY_SIGNING_PRIVATE)
            ?: throw IllegalStateException("Local Ed25519 private key not initialized")
        return secretStorage.decryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, wrapped)
    }

    fun getLocalIdentityPrivateKey(): ByteArray {
        val wrapped = secretStorage.loadWrappedKey(KEY_IDENTITY_PRIVATE)
            ?: throw IllegalStateException("Local X25519 private key not initialized")
        return secretStorage.decryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, wrapped)
    }

    suspend fun buildMyQrPayloadJson(): String {
        val user = identityDao.getLocalUser()
            ?: throw IllegalStateException("Identity not initialized")
        val payload = QrIdentityPayload(
            userId = user.userId,
            displayName = user.displayName,
            username = user.username,
            identityPublicKey = user.identityPublicKey,
            signingPublicKey = user.signingPublicKey,
            keyFingerprint = user.keyFingerprint,
        )
        return json.encodeToString(payload)
    }

    /**
     * Parses and cryptographically verifies a scanned contact QR payload.
     * Recomputes the SHA-256 fingerprint from the raw public keys to prevent spoofing.
     */
    suspend fun verifyAndSaveContactFromQr(qrJson: String): ContactEntity {
        val payload = json.decodeFromString<QrIdentityPayload>(qrJson)
        val expectedFingerprint = cryptoEngine.computeKeyFingerprint(
            signingPublicKey = cryptoEngine.decodeBase64(payload.signingPublicKey),
            identityPublicKey = cryptoEngine.decodeBase64(payload.identityPublicKey),
        )
        if (expectedFingerprint != payload.keyFingerprint) {
            throw SecurityException("QR key fingerprint mismatch — possible tampering")
        }

        val now = System.currentTimeMillis()
        val contact = ContactEntity(
            contactUserId = payload.userId,
            displayName = payload.displayName,
            username = payload.username,
            identityPublicKey = payload.identityPublicKey,
            signingPublicKey = payload.signingPublicKey,
            keyFingerprint = expectedFingerprint,
            verificationStatus = VerificationStatus.QR_VERIFIED,
            createdAt = now,
        )
        contactDao.upsert(contact)
        return contact
    }

    suspend fun setRelayMode(enabled: Boolean) {
        val user = identityDao.getLocalUser() ?: return
        identityDao.setRelayMode(user.userId, enabled, System.currentTimeMillis())
    }

    suspend fun markAccountLinked(username: String?, email: String?) {
        val user = identityDao.getLocalUser() ?: return
        identityDao.markRegistered(
            userId = user.userId,
            username = username,
            email = email,
            status = RegistrationStatus.REGISTERED,
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun saveLoggedInRemoteIdentity(
        userId: String,
        deviceId: String,
        displayName: String,
        username: String?,
        email: String?,
        identityPublicKey: String,
        signingPublicKey: String,
        keyFingerprint: String,
    ): LocalUserEntity {
        val now = System.currentTimeMillis()
        // Ensure local keystore private keys exist for this device session
        if (secretStorage.loadWrappedKey(KEY_SIGNING_PRIVATE) == null) {
            val signingKeys = cryptoEngine.generateEd25519KeyPair()
            secretStorage.saveWrappedKey(
                KEY_SIGNING_PRIVATE,
                secretStorage.encryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, signingKeys.privateKey),
            )
        }
        if (secretStorage.loadWrappedKey(KEY_IDENTITY_PRIVATE) == null) {
            val idKeys = cryptoEngine.generateX25519KeyPair()
            secretStorage.saveWrappedKey(
                KEY_IDENTITY_PRIVATE,
                secretStorage.encryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, idKeys.privateKey),
            )
        }

        identityDao.clearLocalUsers()
        val user = LocalUserEntity(
            userId = userId,
            displayName = displayName,
            username = username,
            email = email,
            identityPublicKey = identityPublicKey,
            signingPublicKey = signingPublicKey,
            keyFingerprint = keyFingerprint,
            registrationStatus = RegistrationStatus.REGISTERED,
            relayModeEnabled = false,
            createdAt = now,
            updatedAt = now,
        )
        val deviceName = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }
            .getOrDefault("Android Device")
            .ifBlank { "Android Device" }
        val device = LocalDeviceEntity(
            deviceId = deviceId,
            userId = userId,
            deviceName = deviceName,
            platform = "ANDROID",
            isCurrentDevice = true,
            lastSeenAt = now,
            createdAt = now,
        )
        identityDao.upsertLocalUser(user)
        identityDao.upsertDevice(device)
        return user
    }

    suspend fun clearLocalIdentity() {
        identityDao.clearLocalUsers()
    }

    companion object {
        private const val KEY_SIGNING_PRIVATE = "wrapped_ed25519_private_v1"
        private const val KEY_IDENTITY_PRIVATE = "wrapped_x25519_private_v1"
    }
}

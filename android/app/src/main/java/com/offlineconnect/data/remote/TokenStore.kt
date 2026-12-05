package com.offlineconnect.data.remote

import com.offlineconnect.core.crypto.AndroidKeystoreManager
import com.offlineconnect.core.crypto.SecretStorageCipher
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenStore @Inject constructor(
    private val secretStorage: SecretStorageCipher,
) {
    fun saveTokens(accessToken: String, refreshToken: String) {
        secretStorage.saveWrappedKey(
            KEY_ACCESS_TOKEN,
            secretStorage.encryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, accessToken.toByteArray()),
        )
        secretStorage.saveWrappedKey(
            KEY_REFRESH_TOKEN,
            secretStorage.encryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, refreshToken.toByteArray()),
        )
    }

    fun getAccessToken(): String? {
        val wrapped = secretStorage.loadWrappedKey(KEY_ACCESS_TOKEN) ?: return null
        return runCatching {
            secretStorage.decryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, wrapped).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    fun getRefreshToken(): String? {
        val wrapped = secretStorage.loadWrappedKey(KEY_REFRESH_TOKEN) ?: return null
        return runCatching {
            secretStorage.decryptSecret(AndroidKeystoreManager.MASTER_KEY_ALIAS, wrapped).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    fun clear() {
        secretStorage.deleteWrappedKey(KEY_ACCESS_TOKEN)
        secretStorage.deleteWrappedKey(KEY_REFRESH_TOKEN)
    }

    companion object {
        private const val KEY_ACCESS_TOKEN = "wrapped_jwt_access_v1"
        private const val KEY_REFRESH_TOKEN = "wrapped_jwt_refresh_v1"
    }
}

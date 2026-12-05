package com.offlineconnect.di

import com.offlineconnect.core.crypto.AndroidKeystoreManager
import com.offlineconnect.core.crypto.SecretStorageCipher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CryptoModule {
    @Binds
    @Singleton
    abstract fun bindSecretStorageCipher(impl: AndroidKeystoreManager): SecretStorageCipher
}

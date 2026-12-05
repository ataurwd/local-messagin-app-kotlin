package com.offlineconnect.di

import android.content.Context
import androidx.room.Room
import com.offlineconnect.data.local.OfflineConnectDatabase
import com.offlineconnect.data.local.dao.ContactDao
import com.offlineconnect.data.local.dao.ConversationDao
import com.offlineconnect.data.local.dao.IdentityDao
import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.dao.MessageDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): OfflineConnectDatabase =
        Room.databaseBuilder(
            context,
            OfflineConnectDatabase::class.java,
            "offline_connect.db",
        )
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideIdentityDao(db: OfflineConnectDatabase): IdentityDao = db.identityDao()

    @Provides
    fun provideContactDao(db: OfflineConnectDatabase): ContactDao = db.contactDao()

    @Provides
    fun provideConversationDao(db: OfflineConnectDatabase): ConversationDao = db.conversationDao()

    @Provides
    fun provideMessageDao(db: OfflineConnectDatabase): MessageDao = db.messageDao()

    @Provides
    fun provideMeshAndSyncDao(db: OfflineConnectDatabase): MeshAndSyncDao = db.meshAndSyncDao()
}

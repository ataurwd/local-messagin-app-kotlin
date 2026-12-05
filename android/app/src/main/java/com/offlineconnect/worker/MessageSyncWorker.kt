package com.offlineconnect.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.dao.MessageDao
import com.offlineconnect.data.local.entity.DeliveryStatus
import com.offlineconnect.data.local.entity.SyncStateEntity
import com.offlineconnect.data.local.entity.TransportChannel
import com.offlineconnect.data.remote.OfflineConnectApi
import com.offlineconnect.data.remote.SendMessageRequestDto
import com.offlineconnect.data.remote.TokenStore
import com.offlineconnect.data.remote.UpdateReceiptRequestDto
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

@HiltWorker
class MessageSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val api: OfflineConnectApi,
    private val tokenStore: TokenStore,
    private val messageDao: MessageDao,
    private val meshAndSyncDao: MeshAndSyncDao,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (tokenStore.getAccessToken().isNullOrBlank()) {
            return Result.success()
        }

        val now = System.currentTimeMillis()
        // 1. Flush due pending outbound messages
        val duePending = messageDao.getDuePendingMessages(now)
        for (pending in duePending) {
            val msg = messageDao.getById(pending.messageId)
            if (msg == null) {
                messageDao.removePending(pending.messageId)
                continue
            }
            runCatching {
                api.sendMessage(
                    SendMessageRequestDto(
                        messageId = msg.messageId,
                        conversationId = msg.conversationId,
                        recipientId = msg.recipientId,
                        encryptedPayload = msg.encryptedPayload,
                        nonce = msg.nonce,
                        ratchetHeader = msg.ratchetHeader,
                        signature = msg.signature,
                        clientCreatedAt = formatIsoUtc(msg.createdAt),
                    ),
                )
            }.onSuccess {
                messageDao.updateStatus(
                    messageId = msg.messageId,
                    status = DeliveryStatus.SENT_ONLINE,
                    channel = TransportChannel.ONLINE,
                    timestamp = System.currentTimeMillis(),
                )
                messageDao.removePending(msg.messageId)
                meshAndSyncDao.deleteRelayByMessageId(msg.messageId)
            }.onFailure { err ->
                val backoffMs = (1L shl minOf(pending.retryCount, 5)) * 15_000L
                messageDao.recordPendingFailure(
                    messageId = msg.messageId,
                    nextAttemptAt = System.currentTimeMillis() + backoffMs,
                    error = err.message,
                )
            }
        }

        // 2. Sync unsent delivery/read receipts
        val unsyncedReceipts = messageDao.getUnsyncedReceipts()
        for (receipt in unsyncedReceipts) {
            runCatching {
                api.updateReceipt(
                    UpdateReceiptRequestDto(
                        messageId = receipt.messageId,
                        status = receipt.status.name,
                    ),
                )
            }.onSuccess {
                messageDao.markReceiptSynced(receipt.receiptId)
            }
        }

        // 3. Pull delta sync cursor
        val syncState = meshAndSyncDao.getSyncState(SYNC_KEY_MESSAGES)
        runCatching {
            val delta = api.syncDelta(since = syncState?.cursorToken, limit = 100)
            meshAndSyncDao.upsertSyncState(
                SyncStateEntity(
                    syncKey = SYNC_KEY_MESSAGES,
                    lastSyncedTimestamp = System.currentTimeMillis(),
                    cursorToken = delta.nextCursor,
                    status = "SYNCED",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }

        return Result.success()
    }

    companion object {
        const val WORK_NAME = "offline_connect_message_sync"
        private const val SYNC_KEY_MESSAGES = "messages_delta_cursor"

        private fun formatIsoUtc(epochMs: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date(epochMs))
        }

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<MessageSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

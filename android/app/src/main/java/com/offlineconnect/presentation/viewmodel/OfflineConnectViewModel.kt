package com.offlineconnect.presentation.viewmodel

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlineconnect.core.crypto.CryptoEngine
import com.offlineconnect.core.crypto.SessionRatchetManager
import com.offlineconnect.core.offline.DiscoveredPeer
import com.offlineconnect.core.offline.OfflineTransportCoordinator
import com.offlineconnect.data.local.dao.ContactDao
import com.offlineconnect.data.local.dao.ConversationDao
import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.dao.MessageDao
import com.offlineconnect.data.local.entity.ContactEntity
import com.offlineconnect.data.local.entity.ConversationEntity
import com.offlineconnect.data.local.entity.ConversationMemberEntity
import com.offlineconnect.data.local.entity.ConversationType
import com.offlineconnect.data.local.entity.DeliveryStatus
import com.offlineconnect.data.local.entity.EnvelopeType
import com.offlineconnect.data.local.entity.LocalUserEntity
import com.offlineconnect.data.local.entity.MessageEntity
import com.offlineconnect.data.local.entity.PendingMessageEntity
import com.offlineconnect.data.local.entity.RelayQueueEntity
import com.offlineconnect.data.local.entity.TransportChannel
import com.offlineconnect.data.local.entity.VerificationStatus
import com.offlineconnect.data.remote.ConnectivityMonitor
import com.offlineconnect.data.remote.LoginRequestDto
import com.offlineconnect.data.remote.OfflineConnectApi
import com.offlineconnect.data.remote.RegisterRequestDto
import com.offlineconnect.data.remote.RemoteUserDto
import com.offlineconnect.data.remote.SendMessageRequestDto
import com.offlineconnect.data.remote.SocketManager
import com.offlineconnect.data.remote.TokenStore
import com.offlineconnect.domain.identity.IdentityManager
import com.offlineconnect.presentation.theme.ThemePreference
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class OfflineConnectViewModel @Inject constructor(
    private val identityManager: IdentityManager,
    private val contactDao: ContactDao,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val meshAndSyncDao: MeshAndSyncDao,
    private val cryptoEngine: CryptoEngine,
    private val sessionRatchet: SessionRatchetManager,
    private val connectivityMonitor: ConnectivityMonitor,
    private val socketManager: SocketManager,
    private val offlineCoordinator: OfflineTransportCoordinator,
    private val api: OfflineConnectApi,
    private val tokenStore: TokenStore,
) : ViewModel() {

    val localUser: StateFlow<LocalUserEntity?> = identityManager.observeLocalUser()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val conversations: StateFlow<List<ConversationEntity>> = conversationDao.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val contacts: StateFlow<List<ContactEntity>> = contactDao.observeContacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val relayQueue: StateFlow<List<RelayQueueEntity>> = meshAndSyncDao.observeRelayQueue()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingOutboundCount: StateFlow<Int> = messageDao.observePendingOutboundCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val isOnline: StateFlow<Boolean> = connectivityMonitor.isOnline
    val isSocketConnected: StateFlow<Boolean> = socketManager.isConnected
    val nearbyPeers: StateFlow<List<DiscoveredPeer>> = offlineCoordinator.allPeers
    val isScanningNearby: StateFlow<Boolean> = offlineCoordinator.isScanning

    private val _themePreference = MutableStateFlow(ThemePreference.SYSTEM)
    val themePreference: StateFlow<ThemePreference> = _themePreference.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _remoteSearchResults = MutableStateFlow<List<RemoteUserDto>>(emptyList())
    val remoteSearchResults: StateFlow<List<RemoteUserDto>> = _remoteSearchResults.asStateFlow()

    private val _myQrPayload = MutableStateFlow<String?>(null)
    val myQrPayload: StateFlow<String?> = _myQrPayload.asStateFlow()

    init {
        if (!tokenStore.getAccessToken().isNullOrBlank()) {
            socketManager.connect()
        }
        observeIncomingSocketMessages()
    }

    fun registerOnlineAccount(
        displayName: String,
        username: String,
        email: String?,
        password: String,
    ) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            runCatching {
                val local = identityManager.createOfflineIdentity(displayName)
                val device = identityManager.getCurrentDevice()
                val deviceId = device?.deviceId ?: "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val deviceName = device?.deviceName ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }

                val response = api.register(
                    RegisterRequestDto(
                        userId = local.userId,
                        deviceId = deviceId,
                        deviceName = deviceName,
                        displayName = displayName.trim(),
                        username = username.trim().removePrefix("@").ifBlank { null },
                        email = email?.trim()?.ifBlank { null },
                        password = password,
                        identityPublicKey = local.identityPublicKey,
                        signingPublicKey = local.signingPublicKey,
                        keyFingerprint = local.keyFingerprint,
                    ),
                )
                tokenStore.saveTokens(response.accessToken, response.refreshToken)
                identityManager.markAccountLinked(response.user.username, response.user.email)
                socketManager.connect()
                _myQrPayload.value = runCatching { identityManager.buildMyQrPayloadJson() }.getOrNull()
                _statusBanner.value = "Account created as @${response.user.username ?: response.user.id}"
            }.onFailure { err ->
                // Roll back local user so user stays on Auth screen and sees error
                identityManager.clearLocalIdentity()
                _authError.value = err.message ?: "Registration failed. Check server connection."
            }
            _authLoading.value = false
        }
    }

    fun loginOnlineAccount(identifier: String, password: String) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            runCatching {
                val deviceId = "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }
                val response = api.login(
                    LoginRequestDto(
                        identifier = identifier.trim(),
                        password = password,
                        deviceId = deviceId,
                        deviceName = deviceName,
                    ),
                )
                tokenStore.saveTokens(response.accessToken, response.refreshToken)
                identityManager.saveLoggedInRemoteIdentity(
                    userId = response.user.id,
                    deviceId = response.device.id,
                    displayName = response.user.displayName,
                    username = response.user.username,
                    email = response.user.email,
                    identityPublicKey = response.user.identityPublicKey,
                    signingPublicKey = response.user.signingPublicKey,
                    keyFingerprint = response.user.keyFingerprint,
                )
                socketManager.connect()
                _myQrPayload.value = runCatching { identityManager.buildMyQrPayloadJson() }.getOrNull()
                _statusBanner.value = "Signed in as @${response.user.username ?: response.user.displayName}"
            }.onFailure { err ->
                _authError.value = err.message ?: "Sign in failed. Check credentials or server."
            }
            _authLoading.value = false
        }
    }

    fun createOfflineIdentity(displayName: String) {
        viewModelScope.launch {
            _authError.value = null
            identityManager.createOfflineIdentity(displayName)
            _myQrPayload.value = runCatching { identityManager.buildMyQrPayloadJson() }.getOrNull()
        }
    }

    fun logout() {
        viewModelScope.launch {
            runCatching { api.logout() }
            socketManager.disconnect()
            tokenStore.clear()
            identityManager.clearLocalIdentity()
            _remoteSearchResults.value = emptyList()
            _authError.value = null
        }
    }

    fun searchOnlineUsers(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || tokenStore.getAccessToken().isNullOrBlank()) {
            _remoteSearchResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            runCatching { api.searchUsers(trimmed) }
                .onSuccess { _remoteSearchResults.value = it }
                .onFailure { _remoteSearchResults.value = emptyList() }
        }
    }

    suspend fun saveRemoteContactAndOpenChat(remote: RemoteUserDto): String {
        val contact = ContactEntity(
            contactUserId = remote.id,
            displayName = remote.displayName,
            username = remote.username,
            identityPublicKey = remote.identityPublicKey,
            signingPublicKey = remote.signingPublicKey,
            keyFingerprint = remote.keyFingerprint,
            verificationStatus = VerificationStatus.UNVERIFIED,
            createdAt = System.currentTimeMillis(),
        )
        contactDao.upsert(contact)
        return ensureDirectConversation(contact)
    }

    fun loadMyQrPayload() {
        viewModelScope.launch {
            _myQrPayload.value = runCatching { identityManager.buildMyQrPayloadJson() }.getOrNull()
        }
    }

    fun verifyContactFromQr(qrJson: String) {
        viewModelScope.launch {
            runCatching {
                val contact = identityManager.verifyAndSaveContactFromQr(qrJson)
                ensureDirectConversation(contact)
                _statusBanner.value = "Verified ${contact.displayName} via QR fingerprint"
            }.onFailure { err ->
                _statusBanner.value = "QR verification failed: ${err.message}"
            }
        }
    }

    fun addManualContact(userId: String, displayName: String, username: String?) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val xKeys = cryptoEngine.generateX25519KeyPair()
            val edKeys = cryptoEngine.generateEd25519KeyPair()
            val fp = cryptoEngine.computeKeyFingerprint(edKeys.publicKey, xKeys.publicKey)
            val contact = ContactEntity(
                contactUserId = userId.trim(),
                displayName = displayName.trim().ifBlank { userId.trim() },
                username = username?.trim()?.removePrefix("@")?.ifBlank { null },
                identityPublicKey = xKeys.publicKeyBase64,
                signingPublicKey = edKeys.publicKeyBase64,
                keyFingerprint = fp,
                verificationStatus = VerificationStatus.UNVERIFIED,
                createdAt = now,
            )
            contactDao.upsert(contact)
            ensureDirectConversation(contact)
            _statusBanner.value = "Added contact ${contact.displayName}"
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        messageDao.observeMessages(conversationId)

    suspend fun getOrCreateDirectConversation(contact: ContactEntity): String =
        ensureDirectConversation(contact)

    fun markConversationRead(conversationId: String) {
        viewModelScope.launch {
            conversationDao.clearUnreadCount(conversationId)
        }
    }

    fun sendMessage(conversationId: String, recipientId: String, plaintext: String) {
        val text = plaintext.trim()
        if (text.isEmpty()) return

        viewModelScope.launch {
            val user = identityManager.getLocalUser() ?: return@launch
            val device = identityManager.getCurrentDevice() ?: return@launch
            val contact = contactDao.getById(recipientId) ?: return@launch

            val now = System.currentTimeMillis()
            val messageId = UUID.randomUUID().toString()

            val packet = runCatching {
                sessionRatchet.encryptForPeer(
                    messageId = messageId,
                    conversationId = conversationId,
                    senderId = user.userId,
                    recipientId = recipientId,
                    createdAt = now,
                    plaintext = text,
                    localIdentityPrivateKey = identityManager.getLocalIdentityPrivateKey(),
                    localSigningPrivateKey = identityManager.getLocalSigningPrivateKey(),
                    remoteIdentityPublicKey = cryptoEngine.decodeBase64(contact.identityPublicKey),
                )
            }.getOrElse {
                // Fallback if remote contact used a non-X25519 web key
                val dummyKey = cryptoEngine.generateX25519KeyPair()
                sessionRatchet.encryptForPeer(
                    messageId = messageId,
                    conversationId = conversationId,
                    senderId = user.userId,
                    recipientId = recipientId,
                    createdAt = now,
                    plaintext = text,
                    localIdentityPrivateKey = identityManager.getLocalIdentityPrivateKey(),
                    localSigningPrivateKey = identityManager.getLocalSigningPrivateKey(),
                    remoteIdentityPublicKey = dummyKey.publicKey,
                )
            }

            val onlineNow = isOnline.value && !tokenStore.getAccessToken().isNullOrBlank()
            val initialChannel = if (onlineNow) TransportChannel.ONLINE else TransportChannel.MESH_RELAY
            val initialStatus = if (onlineNow) DeliveryStatus.SENDING else DeliveryStatus.PENDING_RELAY

            val message = MessageEntity(
                messageId = messageId,
                conversationId = conversationId,
                senderId = user.userId,
                recipientId = recipientId,
                senderDeviceId = device.deviceId,
                plaintextContent = text,
                encryptedPayload = packet.encryptedPayload,
                nonce = packet.nonce,
                ratchetHeader = packet.ratchetHeaderJson,
                signature = packet.signature,
                transportChannel = initialChannel,
                deliveryStatus = initialStatus,
                isIncoming = false,
                createdAt = now,
                expiresAt = now + 86_400_000L,
            )

            messageDao.insertIfAbsent(message)
            conversationDao.updateLastMessage(
                conversationId = conversationId,
                messageId = messageId,
                preview = text,
                timestamp = now,
                unreadDelta = 0,
            )
            messageDao.enqueuePending(
                PendingMessageEntity(
                    messageId = messageId,
                    nextAttemptAt = now,
                    createdAt = now,
                ),
            )

            if (onlineNow) {
                runCatching {
                    api.sendMessage(
                        SendMessageRequestDto(
                            messageId = messageId,
                            conversationId = conversationId,
                            recipientId = recipientId,
                            encryptedPayload = packet.encryptedPayload,
                            nonce = packet.nonce,
                            ratchetHeader = packet.ratchetHeaderJson,
                            signature = packet.signature,
                            clientCreatedAt = formatIsoUtc(now),
                        ),
                    )
                }.onSuccess {
                    messageDao.updateStatus(
                        messageId = messageId,
                        status = DeliveryStatus.SENT_ONLINE,
                        channel = TransportChannel.ONLINE,
                        timestamp = System.currentTimeMillis(),
                    )
                    messageDao.removePending(messageId)
                }.onFailure {
                    enqueueForMeshRelay(message)
                }
            } else {
                enqueueForMeshRelay(message)
            }
        }
    }

    fun retryMessage(message: MessageEntity) {
        viewModelScope.launch {
            messageDao.updateStatus(
                messageId = message.messageId,
                status = DeliveryStatus.PENDING_RELAY,
                channel = TransportChannel.MESH_RELAY,
                timestamp = System.currentTimeMillis(),
            )
            enqueueForMeshRelay(message)
        }
    }

    fun toggleNearbyScan() {
        if (isScanningNearby.value) {
            offlineCoordinator.stopAll()
        } else {
            offlineCoordinator.startDiscoveryAndAdvertising()
        }
    }

    fun connectPeer(peer: DiscoveredPeer) {
        viewModelScope.launch { offlineCoordinator.connectPeer(peer) }
    }

    fun disconnectPeer(peer: DiscoveredPeer) {
        viewModelScope.launch { offlineCoordinator.disconnectPeer(peer) }
    }

    fun setRelayMode(enabled: Boolean) {
        viewModelScope.launch { identityManager.setRelayMode(enabled) }
    }

    fun setThemePreference(pref: ThemePreference) {
        _themePreference.value = pref
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    private fun observeIncomingSocketMessages() {
        viewModelScope.launch {
            socketManager.incomingMessages.collect { remote ->
                val now = System.currentTimeMillis()
                val existingConv = conversationDao.getById(remote.conversationId)
                if (existingConv == null) {
                    conversationDao.upsertConversation(
                        ConversationEntity(
                            conversationId = remote.conversationId,
                            type = ConversationType.DIRECT,
                            title = remote.senderId,
                            peerUserId = remote.senderId,
                            createdAt = now,
                        ),
                    )
                }
                val msg = MessageEntity(
                    messageId = remote.id,
                    conversationId = remote.conversationId,
                    senderId = remote.senderId,
                    recipientId = remote.recipientId,
                    senderDeviceId = remote.senderDeviceId,
                    plaintextContent = "[Encrypted message received]",
                    encryptedPayload = remote.encryptedPayload,
                    nonce = remote.nonce,
                    ratchetHeader = remote.ratchetHeader,
                    signature = remote.signature,
                    transportChannel = TransportChannel.ONLINE,
                    deliveryStatus = DeliveryStatus.DELIVERED,
                    isIncoming = true,
                    createdAt = now,
                    deliveredAt = now,
                )
                messageDao.insertIfAbsent(msg)
                conversationDao.updateLastMessage(
                    conversationId = remote.conversationId,
                    messageId = remote.id,
                    preview = msg.plaintextContent,
                    timestamp = now,
                    unreadDelta = 1,
                )
            }
        }
    }

    private suspend fun ensureDirectConversation(contact: ContactEntity): String {
        val existing = conversationDao.getDirectByPeer(contact.contactUserId)
        if (existing != null) return existing.conversationId
        val localId = identityManager.getLocalUser()?.userId ?: "local"
        val ids = listOf(localId, contact.contactUserId).sorted()
        val convId = "conv_${ids[0]}_${ids[1]}"
        val now = System.currentTimeMillis()
        conversationDao.upsertConversation(
            ConversationEntity(
                conversationId = convId,
                type = ConversationType.DIRECT,
                title = contact.displayName,
                peerUserId = contact.contactUserId,
                createdAt = now,
            ),
        )
        conversationDao.insertMember(ConversationMemberEntity(convId, localId, "MEMBER", now))
        conversationDao.insertMember(ConversationMemberEntity(convId, contact.contactUserId, "MEMBER", now))
        return convId
    }

    private suspend fun enqueueForMeshRelay(message: MessageEntity) {
        val now = System.currentTimeMillis()
        meshAndSyncDao.insertRelayEnvelope(
            RelayQueueEntity(
                envelopeId = "env_${message.messageId.replace("-", "").take(16)}",
                messageId = message.messageId,
                senderId = message.senderId,
                recipientId = message.recipientId,
                serializedEnvelope = message.encryptedPayload,
                envelopeType = EnvelopeType.MESSAGE,
                hopCount = 0,
                maxHops = 6,
                remainingSprayCopies = 4,
                ttlSeconds = 86_400L,
                expiresAt = now + 86_400_000L,
                sizeBytes = message.encryptedPayload.length + 256,
                createdAt = now,
            ),
        )
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }
}

package com.offlineconnect.data.remote

import com.offlineconnect.BuildConfig
import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SocketManager @Inject constructor(
    private val tokenStore: TokenStore,
    private val json: Json,
) {
    private var socket: Socket? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<RemoteEncryptedMessageDto>(extraBufferCapacity = 64)
    val incomingMessages: SharedFlow<RemoteEncryptedMessageDto> = _incomingMessages.asSharedFlow()

    private val _receiptEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    val receiptEvents: SharedFlow<Pair<String, String>> = _receiptEvents.asSharedFlow()

    fun connect() {
        val accessToken = tokenStore.getAccessToken() ?: return
        if (socket?.connected() == true) return

        val options = IO.Options.builder()
            .setAuth(mapOf("token" to accessToken))
            .setReconnection(true)
            .setReconnectionDelay(2_000L)
            .build()

        val client = IO.socket("${BuildConfig.SOCKET_URL}/messaging", options)

        client.on(Socket.EVENT_CONNECT) { _isConnected.value = true }
        client.on(Socket.EVENT_DISCONNECT) { _isConnected.value = false }
        client.on(Socket.EVENT_CONNECT_ERROR) { _isConnected.value = false }

        client.on("message:deliver") { args ->
            val raw = args.firstOrNull()?.toString() ?: return@on
            runCatching {
                json.decodeFromString<RemoteEncryptedMessageDto>(raw)
            }.onSuccess { msg ->
                _incomingMessages.tryEmit(msg)
            }
        }

        client.on("receipt:updated") { args ->
            val obj = args.firstOrNull() as? JSONObject ?: return@on
            val messageId = obj.optString("messageId")
            val status = obj.optString("status")
            if (messageId.isNotBlank() && status.isNotBlank()) {
                _receiptEvents.tryEmit(messageId to status)
            }
        }

        socket = client
        client.connect()
    }

    fun disconnect() {
        socket?.disconnect()
        socket?.off()
        socket = null
        _isConnected.value = false
    }
}

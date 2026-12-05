package com.offlineconnect.data.remote

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface OfflineConnectApi {

    @POST("auth/register")
    suspend fun register(@Body request: RegisterRequestDto): AuthResponseDto

    @POST("auth/login")
    suspend fun login(@Body request: LoginRequestDto): AuthResponseDto

    @POST("auth/refresh")
    suspend fun refresh(@Body request: RefreshRequestDto): AuthResponseDto

    @POST("auth/logout")
    suspend fun logout()

    @GET("users/search")
    suspend fun searchUsers(@Query("q") query: String): List<RemoteUserDto>

    @GET("users/{userId}")
    suspend fun getPublicProfile(@Path("userId") userId: String): RemoteUserDto

    @POST("messages")
    suspend fun sendMessage(@Body request: SendMessageRequestDto): SendMessageResponseDto

    @POST("messages/receipts")
    suspend fun updateReceipt(@Body request: UpdateReceiptRequestDto)

    @GET("messages/sync")
    suspend fun syncDelta(
        @Query("since") since: String? = null,
        @Query("limit") limit: Int = 100,
    ): SyncDeltaResponseDto
}

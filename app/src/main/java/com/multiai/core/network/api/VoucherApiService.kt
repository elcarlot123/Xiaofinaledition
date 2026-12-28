package com.multiai.core.network.api

import com.multiai.core.network.model.ActivateVoucherRequest
import com.multiai.core.network.model.CreateAdminVoucherRequest
import com.multiai.core.network.model.CreateAdminVoucherResponse
import com.multiai.core.network.model.ActivateVoucherResponse
import com.multiai.core.network.model.AdminChallengeResponse
import com.multiai.core.network.model.AdminVerifyRequest
import com.multiai.core.network.model.AdminVerifyResponse
import com.multiai.core.network.model.AdminSessionResponse
import com.multiai.core.network.model.AdminLogoutResponse
import com.multiai.core.network.model.MigrateDeviceRequest
import com.multiai.core.network.model.RefreshUtcRequest
import com.multiai.core.network.model.RefreshUtcResponse
import com.multiai.core.network.model.SaveVoucherPackagesRequest
import com.multiai.core.network.model.SaveVoucherPackagesResponse
import com.multiai.core.network.model.VoucherPackageCatalogResponse
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Url

/**
 * Control plane contract targeting Cloudflare Workers + D1 SQL.
 *
 * Security notes:
 * - Enforces 1:1 device binding via X-Device-ID header (SHA-256 of ANDROID_ID).
 * - Nonce + timestamp guard against replay attacks.
 * - Server holds VOUCHER_PEPPER and ADMIN_HMAC_SECRET; admin sessions are revocable and expire server-side.
 */
interface VoucherApiService {

    @POST
    suspend fun activateVoucher(
        @Url endpointUrl: String,
        @Body request: ActivateVoucherRequest,
    ): ActivateVoucherResponse

    @POST
    suspend fun refreshUtcAndStatus(
        @Url endpointUrl: String,
        @Body request: RefreshUtcRequest,
    ): RefreshUtcResponse

    @POST
    suspend fun migrateDevice(
        @Url endpointUrl: String,
        @Body request: MigrateDeviceRequest,
    ): ActivateVoucherResponse

    @GET
    suspend fun getVoucherPackages(
        @Url endpointUrl: String,
    ): VoucherPackageCatalogResponse

    @PUT
    suspend fun saveAdminVoucherPackages(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Body request: SaveVoucherPackagesRequest,
    ): SaveVoucherPackagesResponse


    @Headers("Content-Type: application/json")
    @POST
    suspend fun createAdminVoucher(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: CreateAdminVoucherRequest,
    ): CreateAdminVoucherResponse

    @POST
    suspend fun requestAdminChallenge(
        @Url endpointUrl: String,
    ): AdminChallengeResponse

    @POST
    suspend fun verifyAdminGate(
        @Url endpointUrl: String,
        @Body request: AdminVerifyRequest,
    ): AdminVerifyResponse

    @GET
    suspend fun validateAdminSession(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): AdminSessionResponse

    @POST
    suspend fun revokeAdminSession(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): AdminLogoutResponse
}

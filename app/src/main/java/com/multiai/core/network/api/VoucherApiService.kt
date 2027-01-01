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
import com.multiai.core.network.model.TenantAdminChallengeRequest
import com.multiai.core.network.model.TenantAdminChallengeResponse
import com.multiai.core.network.model.TenantAdminVerifyRequest
import com.multiai.core.network.model.TenantAdminVerifyResponse
import com.multiai.core.network.model.TenantProviderListResponse
import com.multiai.core.network.model.TenantProviderMutationRequest
import com.multiai.core.network.model.TenantProviderMutationResponse
import com.multiai.core.network.model.TenantProviderTestResponse
import com.multiai.core.network.model.TenantModelDiscoveryResponse
import com.multiai.core.network.model.TenantModelsResponse
import com.multiai.core.network.model.TenantModelsMutationRequest
import com.multiai.core.network.model.TenantModelsMutationResponse
import com.multiai.core.network.model.TenantBuyerConfigResponse
import com.multiai.core.network.model.TenantActivateVoucherRequest
import com.multiai.core.network.model.TenantVoucherSessionResponse
import com.multiai.core.network.model.TenantMigrateVoucherRequest
import com.multiai.core.network.model.TenantAdminSessionResponse
import com.multiai.core.network.model.TenantVoucherPackagesResponse
import com.multiai.core.network.model.TenantVoucherPackagesMutationRequest
import com.multiai.core.network.model.TenantVoucherPackagesMutationResponse
import com.multiai.core.network.model.TenantVouchersResponse
import com.multiai.core.network.model.TenantVoucherRefreshResponse
import com.multiai.core.network.model.TenantVoucherRenewRequest
import com.multiai.core.network.model.TenantVoucherRenewResponse
import com.multiai.core.network.model.TenantClientVoucherPackagesResponse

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
    suspend fun requestTenantAdminChallenge(
        @Url endpointUrl: String,
        @Body request: TenantAdminChallengeRequest,
    ): TenantAdminChallengeResponse

    @POST
    suspend fun verifyTenantAdmin(
        @Url endpointUrl: String,
        @Body request: TenantAdminVerifyRequest,
    ): TenantAdminVerifyResponse

    @GET
    suspend fun validateTenantAdminSession(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): AdminSessionResponse

    @POST
    suspend fun revokeTenantAdminSession(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): AdminLogoutResponse

    @GET
    suspend fun getTenantProviders(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantProviderListResponse

    @POST
    suspend fun createTenantProvider(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Body request: TenantProviderMutationRequest,
    ): TenantProviderMutationResponse

    @PUT
    suspend fun updateTenantProvider(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Body request: TenantProviderMutationRequest,
    ): TenantProviderMutationResponse

    @retrofit2.http.DELETE
    suspend fun deleteTenantProvider(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): retrofit2.Response<Unit>

    @retrofit2.http.DELETE
    suspend fun deleteTenantModel(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): retrofit2.Response<Unit>

    @POST
    suspend fun testTenantProvider(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantProviderTestResponse

    @POST
    suspend fun discoverTenantProviderModels(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantModelDiscoveryResponse

    @GET
    suspend fun getTenantModels(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantModelsResponse

    @PUT
    suspend fun saveTenantModels(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Body request: TenantModelsMutationRequest,
    ): TenantModelsMutationResponse

    @GET
    suspend fun getTenantBuyerConfig(
        @Url endpointUrl: String,
    ): TenantBuyerConfigResponse

    @GET
    suspend fun validateTenantAdminSessionV2(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantAdminSessionResponse

    @POST
    suspend fun activateVoucherV2(
        @Url endpointUrl: String,
        @Body request: TenantActivateVoucherRequest,
    ): TenantVoucherSessionResponse

    @POST
    suspend fun migrateDeviceV2(
        @Url endpointUrl: String,
        @Body request: TenantMigrateVoucherRequest,
    ): TenantVoucherSessionResponse

    @GET
    suspend fun getTenantVoucherPackages(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantVoucherPackagesResponse

    @PUT
    suspend fun saveTenantVoucherPackages(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Body request: TenantVoucherPackagesMutationRequest,
    ): TenantVoucherPackagesMutationResponse

    @GET
    suspend fun getTenantAdminVouchers(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
    ): TenantVouchersResponse

    @Headers("Content-Type: application/json")
    @POST
    suspend fun createTenantAdminVoucher(
        @Url endpointUrl: String,
        @Header("X-Admin-Proof") adminProofToken: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: CreateAdminVoucherRequest,
    ): CreateAdminVoucherResponse

    @POST
    suspend fun renewTenantVoucher(
        @Url endpointUrl: String,
        @Body request: TenantVoucherRenewRequest,
    ): TenantVoucherRenewResponse

    @POST
    suspend fun refreshTenantVoucherSession(
        @Url endpointUrl: String,
    ): TenantVoucherRefreshResponse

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
    suspend fun getTenantBuyerVoucherPackages(
        @Url endpointUrl: String,
    ): TenantClientVoucherPackagesResponse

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

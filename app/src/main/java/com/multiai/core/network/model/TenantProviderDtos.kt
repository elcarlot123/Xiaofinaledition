package com.multiai.core.network.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class TenantAdminChallengeRequest(
    @Json(name = "tenant_id") val tenantId: String,
    val username: String,
)

@JsonClass(generateAdapter = true)
data class TenantAdminChallengeResponse(
    @Json(name = "challenge_id") val challengeId: String,
    @Json(name = "challenge_hex") val challengeHex: String,
    val nonce: String,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
)

@JsonClass(generateAdapter = true)
data class TenantAdminVerifyRequest(
    @Json(name = "challenge_id") val challengeId: String,
    @Json(name = "challenge_hex") val challengeHex: String,
    val nonce: String,
    @Json(name = "hmac_tag_hex") val hmacTagHex: String,
)

@JsonClass(generateAdapter = true)
data class TenantAdminVerifyResponse(
    val verified: Boolean,
    @Json(name = "admin_proof_token") val adminProofToken: String?,
    @Json(name = "tenant_id") val tenantId: String,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
)

@JsonClass(generateAdapter = true)
data class TenantProviderDto(
    @Json(name = "provider_id") val providerId: String,
    @Json(name = "provider_name") val providerName: String,
    @Json(name = "base_url") val baseUrl: String,
    @Json(name = "adapter_type") val adapterType: String = "openai_compatible",
    val status: String,
)

@JsonClass(generateAdapter = true)
data class TenantProviderListResponse(
    val providers: List<TenantProviderDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TenantProviderMutationRequest(
    @Json(name = "provider_name") val providerName: String,
    @Json(name = "base_url") val baseUrl: String,
    @Json(name = "api_token") val apiToken: String? = null,
    // Null fields are omitted from the JSON, so the Worker keeps the stored value.
    @Json(name = "adapter_type") val adapterType: String? = null,
    val status: String? = null,
    val metadata: Map<String, String>? = null,
)

@JsonClass(generateAdapter = true)
data class TenantProviderMutationResponse(
    val provider: TenantProviderDto,
    @Json(name = "token_stored") val tokenStored: Boolean,
)

@JsonClass(generateAdapter = true)
data class TenantProviderTestResponse(
    val reachable: Boolean,
    val status: Int? = null,
    val error: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantDiscoveredModelDto(
    @Json(name = "upstream_model_id") val upstreamModelId: String,
    @Json(name = "display_name") val displayName: String,
)

@JsonClass(generateAdapter = true)
data class TenantModelDiscoveryResponse(
    @Json(name = "provider_id") val providerId: String,
    val models: List<TenantDiscoveredModelDto>,
    @Json(name = "total_available") val totalAvailable: Int,
    val truncated: Boolean,
)

@JsonClass(generateAdapter = true)
data class TenantModelMappingDto(
    @Json(name = "public_model_id") val publicModelId: String,
    @Json(name = "provider_id") val providerId: String,
    @Json(name = "upstream_model_id") val upstreamModelId: String,
    @Json(name = "display_name") val displayName: String,
    @Json(name = "is_default") val isDefault: Boolean = false,
    @Json(name = "is_fallback") val isFallback: Boolean = false,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "sort_order") val sortOrder: Int = 0,
)

@JsonClass(generateAdapter = true)
data class TenantModelsResponse(
    val models: List<TenantModelResponseDto> = emptyList(),
    @Json(name = "default_model") val defaultModel: String? = null,
    @Json(name = "fallback_model") val fallbackModel: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantModelsMutationRequest(
    val models: List<TenantModelMappingDto>,
)

@JsonClass(generateAdapter = true)
data class TenantModelsMutationResponse(
    val saved: Int,
    @Json(name = "default_model") val defaultModel: String? = null,
    @Json(name = "fallback_model") val fallbackModel: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantBuyerConfigResponse(
    val tenant: TenantPublicDto? = null,
    val models: List<TenantPublicModelDto> = emptyList(),
    @Json(name = "default_model") val defaultModel: String? = null,
    @Json(name = "fallback_model") val fallbackModel: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantPublicDto(
    val slug: String,
    @Json(name = "display_name") val displayName: String,
)

@JsonClass(generateAdapter = true)
data class TenantPublicModelDto(
    @Json(name = "public_model_id") val publicModelId: String,
    @Json(name = "display_name") val displayName: String,
    @Json(name = "is_default") val isDefault: Int,
    @Json(name = "is_fallback") val isFallback: Int,
    @Json(name = "sort_order") val sortOrder: Int,
)

@JsonClass(generateAdapter = true)
data class TenantModelResponseDto(
    @Json(name = "public_model_id") val publicModelId: String,
    @Json(name = "provider_id") val providerId: String,
    @Json(name = "upstream_model_id") val upstreamModelId: String,
    @Json(name = "display_name") val displayName: String,
    @Json(name = "is_default") val isDefault: Int,
    @Json(name = "is_fallback") val isFallback: Int,
    @Json(name = "is_active") val isActive: Int,
    @Json(name = "sort_order") val sortOrder: Int,
)

@JsonClass(generateAdapter = true)
data class TenantAdminSessionResponse(
    val valid: Boolean,
    @Json(name = "tenant_id") val tenantId: String? = null,
    @Json(name = "admin_id") val adminId: String? = null,
    val role: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantActivateVoucherRequest(
    val username: String,
    @Json(name = "voucher_code") val voucherCode: String,
    val nonce: String,
)

@JsonClass(generateAdapter = true)
data class TenantVoucherSessionResponse(
    @Json(name = "session_token") val sessionToken: String,
    @Json(name = "tenant_id") val tenantId: String,
    val username: String,
    @Json(name = "voucher_hint") val voucherHint: String? = null,
    @Json(name = "expires_at_utc_ms") val expiresAtUtcMs: Long,
    @Json(name = "server_utc_ms") val serverUtcMs: Long,
    @Json(name = "device_fingerprint_short") val deviceFingerprintShort: String? = null,
)

@JsonClass(generateAdapter = true)
data class TenantMigrateVoucherRequest(
    val username: String,
    @Json(name = "migration_code") val migrationCode: String,
    val nonce: String,
)

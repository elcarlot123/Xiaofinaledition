package com.multiai.feature.settings.domain

import com.multiai.core.network.model.TenantDiscoveredModelDto
import com.multiai.core.network.model.TenantModelMappingDto
import com.multiai.core.network.model.TenantModelResponseDto

/** Pure rules for building one model mapping without losing what is already saved. */
object TenantModelMappingRules {

    fun toMapping(model: TenantModelResponseDto): TenantModelMappingDto = TenantModelMappingDto(
        publicModelId = model.publicModelId,
        providerId = model.providerId,
        upstreamModelId = model.upstreamModelId,
        displayName = model.displayName,
        isDefault = model.isDefault == 1,
        isFallback = model.isFallback == 1,
        isActive = model.isActive == 1,
        sortOrder = model.sortOrder,
    )

    fun nextSortOrder(current: List<TenantModelResponseDto>): Int =
        (current.maxOfOrNull { it.sortOrder } ?: -1) + 1

    /**
     * Returns null when [publicModelId] already points at a different provider model,
     * because saving it would silently replace that mapping.
     */
    fun fromDiscovery(
        current: List<TenantModelResponseDto>,
        providerId: String,
        publicModelId: String,
        discovered: TenantDiscoveredModelDto,
        makeDefault: Boolean,
        makeFallback: Boolean,
    ): TenantModelMappingDto? {
        val publicId = publicModelId.trim()
        val existing = current.firstOrNull { it.publicModelId == publicId }
        if (existing != null &&
            (existing.providerId != providerId || existing.upstreamModelId != discovered.upstreamModelId)
        ) {
            return null
        }
        return TenantModelMappingDto(
            publicModelId = publicId,
            providerId = providerId,
            upstreamModelId = discovered.upstreamModelId,
            displayName = existing?.displayName ?: discovered.displayName,
            isDefault = makeDefault,
            isFallback = makeFallback,
            isActive = makeDefault || makeFallback || existing == null || existing.isActive == 1,
            sortOrder = existing?.sortOrder ?: nextSortOrder(current),
        )
    }
}

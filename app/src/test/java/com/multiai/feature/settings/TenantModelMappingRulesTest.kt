package com.multiai.feature.settings

import com.multiai.core.network.model.TenantDiscoveredModelDto
import com.multiai.core.network.model.TenantModelResponseDto
import com.multiai.feature.settings.domain.TenantModelMappingRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TenantModelMappingRulesTest {

    private val saved = TenantModelResponseDto(
        publicModelId = "fast",
        providerId = "p1",
        upstreamModelId = "up-1",
        displayName = "Cepat",
        isDefault = 0,
        isFallback = 0,
        isActive = 0,
        sortOrder = 4,
    )

    @Test
    fun rediscoveryKeepsNameOrderAndDisabledState() {
        val mapping = TenantModelMappingRules.fromDiscovery(
            listOf(saved), "p1", "fast", TenantDiscoveredModelDto("up-1", "Vendor Name"), false, false,
        )
        assertNotNull(mapping)
        assertEquals("Cepat", mapping!!.displayName)
        assertEquals(4, mapping.sortOrder)
        assertEquals(false, mapping.isActive)
    }

    @Test
    fun publicIdOfAnotherProviderIsNotOverwritten() {
        assertNull(
            TenantModelMappingRules.fromDiscovery(
                listOf(saved), "p2", "fast", TenantDiscoveredModelDto("up-1", "Other"), false, false,
            ),
        )
    }

    @Test
    fun newMappingIsActiveAndSortedLast() {
        val mapping = TenantModelMappingRules.fromDiscovery(
            listOf(saved), "p2", "smart", TenantDiscoveredModelDto("up-2", "Smart"), true, false,
        )
        assertEquals(true, mapping?.isActive)
        assertEquals(5, mapping?.sortOrder)
    }
}

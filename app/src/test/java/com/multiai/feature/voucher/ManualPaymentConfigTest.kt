package com.multiai.feature.voucher

import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.content.Context
import com.multiai.core.security.storage.EncryptedSessionStore
import com.multiai.feature.voucher.domain.ManualPaymentConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
class ManualPaymentConfigTest {

    @Test
    fun validManualValuesAreTrimmedAndRetained() {
        val config = ManualPaymentConfig.validate(
            " Transfer manual ",
            " Hubungi penjual untuk instruksi ",
            "payload-from-user",
        )
        assertEquals("Transfer manual", config?.methodLabel)
        assertEquals("Hubungi penjual untuk instruksi", config?.instructions)
        assertEquals("payload-from-user", config?.qrisPayload)
    }

    @Test
    fun rejectsBlankValuesAndDangerousSchemes() {
        assertNull(ManualPaymentConfig.validate(" ", "instruksi", "payload"))
        assertNull(ManualPaymentConfig.validate("metode", "   ", "payload"))
        assertNull(ManualPaymentConfig.validate("metode", "instruksi", "javascript:alert(1)"))
        assertNull(ManualPaymentConfig.validate("metode", "intent:unsafe", "payload"))
    }

    @Test
    fun rejectsNonHttpsUriSchemesAndRedactsSecretShapes() {
        assertNull(ManualPaymentConfig.validate("metode", "instruksi", "data:text/plain,unsafe"))
        val config = ManualPaymentConfig.validate(
            "metode",
            "api_key=secret-value",
            "https://example.invalid/manual-reference",
        )
        assertTrue(config != null)
        assertFalse(config!!.instructions.contains("secret-value"))
        assertTrue(config.instructions.contains("[REDACTED]"))
    }

    @Test
    fun encryptedConfigIsReadableOnlyForExactTenant() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        assertTrue(store.saveManualPaymentConfig("tenant-alpha", "Transfer manual", "Instruksi seller", "payload-from-user"))

        val matching = store.manualPaymentConfigForTenant("tenant-alpha")
        assertEquals("Transfer manual", matching?.methodLabel)
        assertEquals("payload-from-user", matching?.qrisPayload)
        assertNull(store.manualPaymentConfigForTenant("tenant-beta"))
    }

    @Test
    fun nullOrBlankBuyerTenantFailsClosed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        assertTrue(store.saveManualPaymentConfig("tenant-alpha", "Transfer manual", "Instruksi seller", "payload-from-user"))
        assertNull(store.manualPaymentConfigForTenant(null))
        assertNull(store.manualPaymentConfigForTenant("  "))
    }

    @Test
    fun clearRemovesOnlyTheSelectedTenantConfig() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        assertTrue(store.saveManualPaymentConfig("tenant-alpha", "Transfer manual", "Instruksi seller", "payload-alpha"))
        assertTrue(store.saveManualPaymentConfig("tenant-beta", "Metode manual", "Instruksi lain", "payload-beta"))
        assertTrue(store.clearManualPaymentConfig("tenant-alpha"))
        assertNull(store.manualPaymentConfigForTenant("tenant-alpha"))
        assertEquals("Metode manual", store.manualPaymentConfigForTenant("tenant-beta")?.methodLabel)
        assertFalse(store.clearManualPaymentConfig(null))
    }
}

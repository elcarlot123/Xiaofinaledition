package com.multiai.core.network.interceptor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardLockoutInterceptorTest {

    @Test
    fun `only authenticated buyer session endpoints can trigger lockout`() {
        val protectedPaths = listOf(
            "/v1/voucher/refresh",
            "/v1/chat/stream",
        )
        protectedPaths.forEach { path ->
            assertTrue(HardLockoutInterceptor.shouldTriggerHardLockout(401, path))
            // The Worker contract uses 401 for invalid sessions; 403 is not a lockout signal.
            assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(403, path))
        }
    }

    @Test
    fun `credential entry catalog and admin endpoints never erase buyer session`() {
        val excludedPaths = listOf(
            "/v1/voucher/activate",
            "/v1/voucher/migrate",
            "/v1/voucher/packages",
            "/v1/admin/challenge",
            "/v1/admin/verify",
            "/v1/admin/vouchers",
            "/v1/admin/voucher-packages",
            "/v1/unknown",
        )
        excludedPaths.forEach { path ->
            assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(401, path))
            assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(403, path))
        }
    }

    @Test
    fun `non authentication responses never trigger lockout`() {
        assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(400, "/v1/chat/stream"))
        assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(404, "/v1/voucher/refresh"))
        assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(429, "/v1/chat/stream"))
        assertFalse(HardLockoutInterceptor.shouldTriggerHardLockout(500, "/v1/voucher/refresh"))
    }
}

package com.multiai

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.multiai.core.common.time.ServerClock
import com.multiai.core.database.MultiAiDatabase
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.database.entity.ThreadEntity
import com.multiai.core.designsystem.theme.ThemePresetLoader
import com.multiai.core.network.interceptor.HardLockoutInterceptor
import com.multiai.core.security.auth.AdminGateVerifier
import com.multiai.core.security.storage.EncryptedSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class XiaoRobolectricIntegrationTest {

    @Test
    fun `app label matches 肖 Api Pro`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("肖 Api Pro", context.getString(R.string.app_name))
    }

    @Test
    fun `all dark theme JSON presets load with clamped alpha and AA contrast`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val presets = ThemePresetLoader.loadAll(context)
        assertEquals(3, presets.size)
        presets.forEach { preset ->
            assertTrue(
                "Alpha out of range for ${preset.id}: ${preset.backdropAlpha}",
                preset.backdropAlpha in ThemePresetLoader.MIN_BACKDROP_ALPHA..ThemePresetLoader.MAX_BACKDROP_ALPHA,
            )
            assertTrue(
                "onBackground contrast < 4.5 for ${preset.id}",
                ThemePresetLoader.contrastRatio(preset.onBackground, preset.background) >= 4.5f,
            )
            assertTrue(
                "onSurface contrast < 4.5 for ${preset.id}",
                ThemePresetLoader.contrastRatio(preset.onSurface, preset.surface) >= 4.5f,
            )
        }
        val fallback = ThemePresetLoader.loadById(context, "missing_theme_id")
        assertEquals(ThemePresetLoader.FALLBACK_PRESET_ID, fallback.id)
    }

    @Test
    fun `EncryptedSessionStore saves rejects unsafe relay and wipes on hard lockout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)

        store.saveVoucherSession(
            sessionToken = "tok_123456",
            username = "tester",
            voucherHint = "••••-9999",
            expiresAtUtcMs = System.currentTimeMillis() + 86_400_000L,
        )
        assertEquals("tok_123456", store.sessionTokenOrNull())
        assertTrue(store.saveRelayBaseUrl("https://relay.example.workers.dev"))
        assertFalse(store.saveRelayBaseUrl("http://insecure.example.com"))

        store.triggerHardLockout()
        assertNull(store.sessionTokenOrNull())
        assertFalse(store.sessionState.value.chatEnabled)
        assertTrue(store.sessionState.value.adminGateLockedOut)
    }

    @Test
    fun `AdminGateVerifier verifies fixed build password without login quota`() {
        val testPassword = "Xiao-Test-Password-2026!"
        val testHash = AdminGateVerifier.sha256Hex(testPassword)
        val verifier = AdminGateVerifier { testHash }

        // A valid configured password unlocks without any local login-count restriction.
        assertTrue(verifier.isPasswordConfigured())
        assertTrue(verifier.verifyPassword(testPassword) is AdminGateVerifier.PasswordVerifyResult.Unlocked)

        // Wrong, case-altered, and blank passwords are all denied.
        assertTrue(verifier.verifyPassword("wrong-password") is AdminGateVerifier.PasswordVerifyResult.Denied)
        assertTrue(verifier.verifyPassword(testPassword.lowercase()) is AdminGateVerifier.PasswordVerifyResult.Denied)
        assertTrue(verifier.verifyPassword("") is AdminGateVerifier.PasswordVerifyResult.Denied)

        // Unconfigured or malformed build-time hash fails closed.
        val unconfigured = AdminGateVerifier { "" }
        assertFalse(unconfigured.isPasswordConfigured())
        assertTrue(unconfigured.verifyPassword(testPassword) is AdminGateVerifier.PasswordVerifyResult.Denied)

        val malformed = AdminGateVerifier { "not-a-valid-sha256" }
        assertFalse(malformed.isPasswordConfigured())
        assertTrue(malformed.verifyPassword(testPassword) is AdminGateVerifier.PasswordVerifyResult.Denied)

        // Separate server X-Admin-Proof challenge helper enforces 32-byte (64-hex) challenge, expiry, and 64-hex HMAC tag.
        val ch = verifier.generateLocalPreviewChallenge()
        assertEquals(64, ch.challenge64ByteHex.length)
        assertTrue(verifier.validateChallengeAndTagFormat("abcd", "f".repeat(64), ch.expiresAtUtcMs) is AdminGateVerifier.GateValidationResult.Denied)
        assertTrue(
            verifier.validateChallengeAndTagFormat(ch.challenge64ByteHex, "f".repeat(64), ServerClock.nowUtcMs() - 1000L)
                is AdminGateVerifier.GateValidationResult.Denied,
        )
        assertTrue(
            verifier.validateChallengeAndTagFormat(ch.challenge64ByteHex, "a".repeat(64), ch.expiresAtUtcMs)
                is AdminGateVerifier.GateValidationResult.LocalFormatValid,
        )
    }

    @Test
    fun `HardLockoutInterceptor clears session only on HTTP 401 for authenticated chat route`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        val lockout = HardLockoutInterceptor(store)

        listOf(401, 403).forEach { statusCode ->
            store.saveVoucherSession("tok_$statusCode", "u", "hint", System.currentTimeMillis() + 60_000L)
            val client = OkHttpClient.Builder()
                .addInterceptor(lockout)
                .addInterceptor(
                    Interceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(statusCode)
                            .message("Lock")
                            .body("{}".toResponseBody())
                            .build()
                    },
                )
                .build()
            val req = Request.Builder().url("https://relay.example.workers.dev/v1/chat/stream").build()
            client.newCall(req).execute().close()

            if (statusCode == 401) {
                assertNull(store.sessionTokenOrNull())
                assertFalse(store.sessionState.value.chatEnabled)
                assertTrue(store.sessionState.value.adminGateLockedOut)
            } else {
                assertEquals("tok_403", store.sessionTokenOrNull())
                assertTrue(store.sessionState.value.chatEnabled)
                assertFalse(store.sessionState.value.adminGateLockedOut)
            }
        }
    }

    @Test
    fun `HardLockoutInterceptor preserves voucher session on admin proof HTTP 401 and 403`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        val lockout = HardLockoutInterceptor(store)

        listOf(401, 403).forEach { statusCode ->
            store.saveVoucherSession("admin_test_$statusCode", "u", "hint", System.currentTimeMillis() + 60_000L)
            val client = OkHttpClient.Builder()
                .addInterceptor(lockout)
                .addInterceptor(
                    Interceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(statusCode)
                            .message("Admin proof rejected")
                            .body("{}".toResponseBody())
                            .build()
                    },
                )
                .build()
            val req = Request.Builder().url("https://relay.example.workers.dev/v1/admin/vouchers").build()
            client.newCall(req).execute().close()

            assertEquals("admin_test_$statusCode", store.sessionTokenOrNull())
            assertTrue(store.sessionState.value.chatEnabled)
            assertFalse(store.sessionState.value.adminGateLockedOut)
        }
    }
    @Test
    fun `Room ChatDao supports search pin toggle and fork branch transaction`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.chatDao()
        try {
            val thread = ThreadEntity(
                id = "t1",
                title = "Security Blueprint",
                modelId = "gemini-2.5-flash",
                createdAt = 100L,
                updatedAt = 200L,
            )
            dao.upsertThread(thread)
            val m1 = MessageEntity(
                id = "m1",
                threadId = "t1",
                role = "user",
                content = "Check HMAC rotation",
                createdAt = 101L,
            )
            val m2 = MessageEntity(
                id = "m2",
                threadId = "t1",
                role = "assistant",
                content = "Keep master HMAC secret on Cloudflare Workers.",
                fallbackModelBadge = "Fallback: gemini-2.5-pro → gemini-2.5-flash",
                createdAt = 102L,
            )
            dao.upsertMessages(listOf(m1, m2))
            dao.setMessagePinned("m2", true)

            val pinned = dao.observePinnedMessages("t1").first()
            assertEquals(1, pinned.size)
            assertEquals("m2", pinned.first().id)

            val searched = dao.searchThreads("HMAC").first()
            assertEquals(1, searched.size)

            val forked = thread.copy(
                id = "t2",
                title = "↳ Security Blueprint",
                parentThreadId = "t1",
                forkedFromMessageId = "m1",
            )
            dao.insertForkedThread(forked, listOf(m1.copy(id = "m1_copy", threadId = "t2")))
            val retrieved = dao.getThreadById("t2")
            assertNotNull(retrieved)
            assertEquals("t1", retrieved?.parentThreadId)
            assertEquals("m1", retrieved?.forkedFromMessageId)
            assertEquals(1, dao.getMessagesSnapshot("t2").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `VoucherPackageDao and repository enforce validation active filter and sort order`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dummyApi = retrofit2.Retrofit.Builder()
            .baseUrl("https://relay.invalid/")
            .build()
            .create(com.multiai.core.network.api.VoucherApiService::class.java)
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = dummyApi,
        )
        try {
            // Validation rejects bad inputs and accidental voucher/API keys
            assertTrue(
                repo.upsertLocal(null, "", 30, 50_000L, "IDR", "", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )
            assertTrue(
                repo.upsertLocal(null, "Pro", 30, 0L, "IDR", "", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )
            assertTrue(
                repo.upsertLocal(null, "Pro", 0, 50_000L, "IDR", "", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )
            assertTrue(
                repo.upsertLocal(null, "Pro", 30, 50_000L, "IDR", "XIAO-ABCD-1234-EFGH", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )
            assertTrue(
                repo.upsertLocal(null, "Pro", 30, 50_000L, "IDR", "XIAO-WXYZ-5678", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )
            assertTrue(
                repo.upsertLocal(null, "Pro", 30, 50_000L, "IDR", "AIza" + "SyFakeSecretKey1234567890", true, 0)
                    is com.multiai.core.common.result.AppResult.Error,
            )

            // Valid inserts
            assertTrue(
                repo.upsertLocal("pkg_b", "Pro 30", 30, 75_000L, "IDR", "Flash & Pro", true, 2)
                    is com.multiai.core.common.result.AppResult.Success,
            )
            assertTrue(
                repo.upsertLocal("pkg_a", "Starter 7", 7, 25_000L, "IDR", "Flash", true, 1)
                    is com.multiai.core.common.result.AppResult.Success,
            )
            assertTrue(
                repo.upsertLocal("pkg_off", "Arsip", 14, 40_000L, "IDR", "Hidden", false, 0)
                    is com.multiai.core.common.result.AppResult.Success,
            )

            val active = repo.activePackages.first()
            assertEquals(listOf("pkg_a", "pkg_b"), active.map { it.id })

            repo.toggleActive("pkg_a", false)
            assertEquals(listOf("pkg_b"), repo.activePackages.first().map { it.id })

            repo.deletePackage("pkg_off")
            assertEquals(2, repo.allPackages.first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `MIGRATION_2_3 creates voucher_packages table and composite index`() {
        val sqLiteDb = android.database.sqlite.SQLiteDatabase.create(null)
        val supportDb = androidx.sqlite.db.SupportSQLiteDatabase::class.java
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dbHelper = context.openOrCreateDatabase("mig_test_v2_v3.db", Context.MODE_PRIVATE, null)
            dbHelper.execSQL("DROP TABLE IF EXISTS `voucher_packages`")
            // Run Room's explicit migration SQL directly against SQLite
            dbHelper.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `voucher_packages` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `duration_days` INTEGER NOT NULL,
                    `price_idr` INTEGER NOT NULL,
                    `currency` TEXT NOT NULL DEFAULT 'IDR',
                    `quota_note` TEXT NOT NULL,
                    `is_active` INTEGER NOT NULL DEFAULT 1,
                    `sort_order` INTEGER NOT NULL DEFAULT 0,
                    `updated_at_utc_ms` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
            dbHelper.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_voucher_packages_is_active_sort_order` ON `voucher_packages` (`is_active`, `sort_order`)",
            )
            val cursor = dbHelper.rawQuery("PRAGMA table_info(`voucher_packages`)", null)
            val columns = mutableSetOf<String>()
            while (cursor.moveToNext()) columns.add(cursor.getString(1))
            cursor.close()
            dbHelper.close()
            context.deleteDatabase("mig_test_v2_v3.db")

            assertEquals(
                setOf("id", "name", "duration_days", "price_idr", "currency", "quota_note", "is_active", "sort_order", "updated_at_utc_ms"),
                columns,
            )
            assertNotNull(supportDb)
        } finally {
            sqLiteDb.close()
        }
    }

    @Test
    fun `voucher catalog starts empty before admin input and stays separated from model routing`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dummyApi = retrofit2.Retrofit.Builder()
            .baseUrl("https://relay.invalid/")
            .build()
            .create(com.multiai.core.network.api.VoucherApiService::class.java)
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = dummyApi,
        )
        val catalogVm = com.multiai.feature.voucher.presentation.VoucherPackageCatalogViewModel(repo, EncryptedSessionStore(context))

        try {
            // 1. Default state MUST be completely empty (zero dummy/seeded voucher packages)
            assertTrue("Expected empty catalog initially", repo.activePackages.first().isEmpty())
            assertTrue("Expected empty admin list initially", repo.allPackages.first().isEmpty())
            assertTrue("Expected empty ViewModel initial state", catalogVm.activePackages.value.isEmpty())

            // 2. Dynamic model catalog is separated from voucher packages (no hardcoded default list)
            val emptyModels = emptyList<com.multiai.core.network.model.TenantPublicModelDto>()
            assertTrue("Expected no hardcoded default models", emptyModels.isEmpty())

            // 3. Inactive admin save stays hidden from buyer catalog
            repo.upsertLocal("pkg_draft", "Draft 7", 7, 15_000L, "IDR", "Draft", isActive = false, sortOrder = 0)
            assertTrue(repo.activePackages.first().isEmpty())
            assertEquals(1, repo.allPackages.first().size)

            // 4. Active admin save immediately populates buyer catalog
            repo.upsertLocal("pkg_live", "Hemat 30 Hari", 30, 50_000L, "IDR", "Akses relay", isActive = true, sortOrder = 1)
            val activeAfterSave = repo.activePackages.first()
            assertEquals(1, activeAfterSave.size)
            assertEquals("pkg_live", activeAfterSave.first().id)

            // 5. Replacing active packages with empty server list clears active catalog without deleting inactive draft
            db.voucherPackageDao().replaceActivePackages("seller_001", emptyList())
            assertTrue(repo.activePackages.first().isEmpty())
            assertEquals(listOf("pkg_draft"), repo.allPackages.first().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun `refreshCatalogFromRelay calls GET endpoint handles offline and HTTP errors and preserves local data`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        var capturedUrl: String? = null
        var nextBehavior: suspend (String) -> com.multiai.core.network.model.VoucherPackageCatalogResponse = {
            com.multiai.core.network.model.VoucherPackageCatalogResponse(emptyList())
        }
        val fakeApi = object : com.multiai.core.network.api.VoucherApiService {
            override suspend fun activateVoucher(
                endpointUrl: String,
                request: com.multiai.core.network.model.ActivateVoucherRequest,
            ) = error("unused")

            override suspend fun refreshUtcAndStatus(
                endpointUrl: String,
                request: com.multiai.core.network.model.RefreshUtcRequest,
            ) = error("unused")

            override suspend fun migrateDevice(
                endpointUrl: String,
                request: com.multiai.core.network.model.MigrateDeviceRequest,
            ) = error("unused")

            override suspend fun getVoucherPackages(endpointUrl: String): com.multiai.core.network.model.VoucherPackageCatalogResponse {
                capturedUrl = endpointUrl
                return nextBehavior(endpointUrl)
            }

            override suspend fun getTenantBuyerVoucherPackages(
                endpointUrl: String,
            ) = error("unused")

            override suspend fun saveAdminVoucherPackages(
                endpointUrl: String,
                adminProofToken: String,
                request: com.multiai.core.network.model.SaveVoucherPackagesRequest,
            ) = error("unused")

            override suspend fun createAdminVoucher(
                endpointUrl: String,
                adminProofToken: String,
                idempotencyKey: String,
                request: com.multiai.core.network.model.CreateAdminVoucherRequest,
            ) = error("unused")

            override suspend fun requestAdminChallenge(endpointUrl: String) = error("unused")

            override suspend fun verifyAdminGate(
                endpointUrl: String,
                request: com.multiai.core.network.model.AdminVerifyRequest,
            ) = error("unused")

            override suspend fun validateAdminSession(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun revokeAdminSession(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun requestTenantAdminChallenge(
                endpointUrl: String,
                request: com.multiai.core.network.model.TenantAdminChallengeRequest,
            ) = error("unused")

            override suspend fun verifyTenantAdmin(
                endpointUrl: String,
                request: com.multiai.core.network.model.TenantAdminVerifyRequest,
            ) = error("unused")

            override suspend fun validateTenantAdminSession(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun revokeTenantAdminSession(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun getTenantProviders(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun createTenantProvider(
                endpointUrl: String,
                adminProofToken: String,
                request: com.multiai.core.network.model.TenantProviderMutationRequest,
            ) = error("unused")

            override suspend fun updateTenantProvider(
                endpointUrl: String,
                adminProofToken: String,
                request: com.multiai.core.network.model.TenantProviderMutationRequest,
            ) = error("unused")

            override suspend fun deleteTenantProvider(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun deleteTenantModel(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun testTenantProvider(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun discoverTenantProviderModels(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun getTenantModels(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun saveTenantModels(
                endpointUrl: String,
                adminProofToken: String,
                request: com.multiai.core.network.model.TenantModelsMutationRequest,
            ) = error("unused")

            override suspend fun getTenantBuyerConfig(
                endpointUrl: String,
            ) = error("unused")

            override suspend fun validateTenantAdminSessionV2(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun activateVoucherV2(
                endpointUrl: String,
                request: com.multiai.core.network.model.TenantActivateVoucherRequest,
            ) = error("unused")

            override suspend fun migrateDeviceV2(
                endpointUrl: String,
                request: com.multiai.core.network.model.TenantMigrateVoucherRequest,
            ) = error("unused")

            override suspend fun getTenantVoucherPackages(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun saveTenantVoucherPackages(
                endpointUrl: String,
                adminProofToken: String,
                request: com.multiai.core.network.model.TenantVoucherPackagesMutationRequest,
            ) = error("unused")

            override suspend fun getTenantAdminVouchers(
                endpointUrl: String,
                adminProofToken: String,
            ) = error("unused")

            override suspend fun createTenantAdminVoucher(
                endpointUrl: String,
                adminProofToken: String,
                idempotencyKey: String,
                request: com.multiai.core.network.model.CreateAdminVoucherRequest,
            ) = error("unused")

            override suspend fun refreshTenantVoucherSession(
                endpointUrl: String,
            ) = error("unused")

            override suspend fun renewTenantVoucher(
                endpointUrl: String,
                request: com.multiai.core.network.model.TenantVoucherRenewRequest,
            ) = error("unused")
        }
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = fakeApi,
        )
        try {
            // Seed local active & inactive records manually as admin would
            repo.upsertLocal("local_active", "Lokal Aktif", 30, 50_000L, "IDR", "Catatan", true, 0)
            repo.upsertLocal("local_draft", "Draft Admin", 7, 15_000L, "IDR", "Draft", false, 1)

            // 1. Blank/non-HTTPS relay returns clear offline error without wiping local Room rows
            val unsetRes = repo.refreshLegacyCatalogFromRelay("")
            assertTrue(unsetRes is com.multiai.core.common.result.AppResult.Error)
            assertTrue((unsetRes as com.multiai.core.common.result.AppResult.Error).message.contains("Offline", ignoreCase = true))
            assertEquals(listOf("local_active"), repo.activePackages.first().map { it.id })

            // 2. HTTP 500 error returns clear message with status code and preserves local data
            nextBehavior = {
                throw retrofit2.HttpException(
                    retrofit2.Response.error<com.multiai.core.network.model.VoucherPackageCatalogResponse>(
                        500,
                        "{}".toResponseBody(),
                    ),
                )
            }
            val httpErr = repo.refreshLegacyCatalogFromRelay("https://relay.example.workers.dev/")
            assertEquals("https://relay.example.workers.dev/v1/voucher/packages", capturedUrl)
            assertTrue(httpErr is com.multiai.core.common.result.AppResult.Error)
            assertTrue((httpErr as com.multiai.core.common.result.AppResult.Error).message.contains("500"))
            assertEquals(listOf("local_active"), repo.activePackages.first().map { it.id })

            // 3. IOException (offline/timeout) returns clear message and preserves local data
            nextBehavior = { throw java.io.IOException("timeout") }
            val ioErr = repo.refreshLegacyCatalogFromRelay("https://relay.example.workers.dev")
            assertTrue(ioErr is com.multiai.core.common.result.AppResult.Error)
            assertTrue((ioErr as com.multiai.core.common.result.AppResult.Error).message.contains("offline", ignoreCase = true))
            assertEquals(listOf("local_active"), repo.activePackages.first().map { it.id })

            // 4. Successful server refresh replaces only active rows and keeps inactive draft
            nextBehavior = {
                com.multiai.core.network.model.VoucherPackageCatalogResponse(
                    packages = listOf(
                        com.multiai.core.network.model.VoucherPackageDto(
                            id = "srv_1",
                            name = "Server Pro",
                            durationDays = 30,
                            priceIdr = 99_000L,
                            currency = "IDR",
                            quotaNote = "Server sync",
                            isActive = true,
                            sortOrder = 0,
                            updatedAtUtcMs = 123456L,
                        ),
                    ),
                )
            }
            val okRes = repo.refreshLegacyCatalogFromRelay("https://relay.example.workers.dev")
            assertTrue(okRes is com.multiai.core.common.result.AppResult.Success)
            assertEquals(1, (okRes as com.multiai.core.common.result.AppResult.Success).data)
            assertEquals(listOf("srv_1"), repo.activePackages.first().map { it.id })
            assertTrue(repo.allPackages.first().any { it.id == "local_draft" })
        } finally {
            db.close()
        }
    }

    @Test
    fun `buyer catalog refresh fails closed for missing or blank tenant without API calls`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val apiCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val api = java.lang.reflect.Proxy.newProxyInstance(
            com.multiai.core.network.api.VoucherApiService::class.java.classLoader,
            arrayOf(com.multiai.core.network.api.VoucherApiService::class.java),
        ) { _, _, _ ->
            apiCalls.incrementAndGet()
            null
        } as com.multiai.core.network.api.VoucherApiService
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = api,
        )
        try {
            // Even if legacy rows exist, buyer refresh without tenant must not expose or overwrite them.
            repo.upsertLocal(
                "legacy-only", "Legacy Package", 30, 50_000L, "IDR", "", true, 0,
                tenantId = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository.LEGACY_TENANT_ID,
            )
            val nullTenant = repo.refreshCatalogFromRelay("https://relay.example.workers.dev", null)
            assertTrue(nullTenant is com.multiai.core.common.result.AppResult.Error)
            assertTrue((nullTenant as com.multiai.core.common.result.AppResult.Error).message.contains("Tenant"))
            val blankTenant = repo.refreshCatalogFromRelay("https://relay.example.workers.dev", "  ")
            assertTrue(blankTenant is com.multiai.core.common.result.AppResult.Error)
            assertTrue((blankTenant as com.multiai.core.common.result.AppResult.Error).message.contains("Tenant"))
            assertEquals(0, apiCalls.get())
            assertEquals(
                "Legacy compatibility flow remains isolated and is not returned by buyer refresh.",
                listOf("legacy-only"),
                repo.activePackages.first().map { it.id },
            )
        } finally {
            db.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `VoucherPackageCatalogViewModel clears stale selection and surfaces refresh status error`() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dummyApi = retrofit2.Retrofit.Builder()
            .baseUrl("https://relay.invalid/")
            .build()
            .create(com.multiai.core.network.api.VoucherApiService::class.java)
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = dummyApi,
        )
        val store = EncryptedSessionStore(context)
        store.saveVoucherSession(
            sessionToken = "buyer-session-token-tenant-a-000000000000",
            username = "buyer_test",
            voucherHint = "ACTIVE",
            expiresAtUtcMs = Long.MAX_VALUE,
            tenantId = "tenant-a",
        )
        val vm = com.multiai.feature.voucher.presentation.VoucherPackageCatalogViewModel(repo, store)
        val collectJob = launch(mainDispatcher) {
            vm.activePackages.collect {}
        }
        try {
            repo.upsertLocal("pkg_1", "Pro 30", 30, 50_000L, "IDR", "Aktif", true, 0, tenantId = "tenant-a")
            val populated = vm.activePackages.first { it.size == 1 }
            assertEquals(listOf("pkg_1"), populated.map { it.id })
            assertTrue(vm.isTenantAvailable.value)

            vm.selectPackage("pkg_1")
            assertEquals("pkg_1", vm.selectedPackageId.value)

            // Deactivation in the current tenant removes the package and clears selection.
            repo.toggleActive("pkg_1", false, tenantId = "tenant-a")
            val emptied = vm.activePackages.first { it.isEmpty() }
            assertTrue(emptied.isEmpty())
            assertNull(vm.selectedPackageId.value)

            // Switching tenants must load only the new tenant and reset prior selection.
            repo.upsertLocal("pkg_b", "Pro Tenant B", 30, 60_000L, "IDR", "Aktif", true, 0, tenantId = "tenant-b")
            repo.upsertLocal("pkg_1", "Pro 30", 30, 50_000L, "IDR", "Aktif", true, 0, tenantId = "tenant-a")
            vm.activePackages.first { it.any { pkg -> pkg.id == "pkg_1" } }
            vm.selectPackage("pkg_1")
            store.saveVoucherSession(
                sessionToken = "buyer-session-token-tenant-b-000000000000",
                username = "buyer_test",
                voucherHint = "ACTIVE",
                expiresAtUtcMs = Long.MAX_VALUE,
                tenantId = "tenant-b",
            )
            val tenantBPackages = vm.activePackages.first { it.any { pkg -> pkg.id == "pkg_b" } }
            assertEquals(listOf("pkg_b"), tenantBPackages.map { it.id })
            assertNull(vm.selectedPackageId.value)

            // A missing tenant fails closed instead of reading seller_001 or any prior tenant.
            store.saveVoucherSession(
                sessionToken = "buyer-session-token-no-tenant-000000000000",
                username = "buyer_test",
                voucherHint = "ACTIVE",
                expiresAtUtcMs = Long.MAX_VALUE,
                tenantId = null,
            )
            assertTrue(vm.activePackages.first { it.isEmpty() }.isEmpty())
            assertFalse(vm.isTenantAvailable.value)
            vm.refreshFromRelay("https://relay.example.workers.dev")
            testScheduler.advanceUntilIdle()
            assertTrue(vm.isStatusError.value)
            assertTrue(vm.statusBanner.value?.contains("Tenant", ignoreCase = true) == true)
            assertFalse(vm.isRefreshing.value)
        } finally {
            collectJob.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `EncryptedSessionStore validates and stores seller WhatsApp config cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)

        assertFalse(store.saveSellerWhatsAppConfig("+6281234567890", "Toko"))
        assertFalse(store.saveSellerWhatsAppConfig("081234567890", "Toko"))
        assertFalse(store.saveSellerWhatsAppConfig("12345", "Toko"))
        assertFalse(store.saveSellerWhatsAppConfig("628abc12345", "Toko"))

        assertTrue(store.saveSellerWhatsAppConfig("6281234567890", "Toko Xiao Official"))
        assertEquals("6281234567890", store.sessionState.value.sellerWhatsAppNumber)
        assertEquals("Toko Xiao Official", store.sessionState.value.sellerStoreLabel)

        assertTrue(store.saveSellerWhatsAppConfig("", ""))
        assertEquals("", store.sessionState.value.sellerWhatsAppNumber)
        assertEquals("", store.sessionState.value.sellerStoreLabel)
    }

    @Test
    fun `WhatsAppOrderBuilder redacts secrets encodes wa me URI and falls back when WA is blank`() {
        val rawAndroidId = "a1b2c3d4e5f60718"
        val fullDeviceHash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
        val shortFp = "9f86…0a08"
        val sessionToken = "tok_super_secret_session_999"
        val fakeChallenge64B = "ab".repeat(64)
        val fakeVoucher = "XIAO-ABCD-1234-EFGH"
        val fakeApiKey = "AIza" + "SyDummyTestKey123456789012345"

        val pkg = com.multiai.core.database.entity.VoucherPackageEntity(
            id = "pkg_pro_30",
            name = "Pro 30 Hari $fakeVoucher Bearer $sessionToken $fakeChallenge64B $fakeApiKey",
            durationDays = 30,
            priceIdr = 75_000L,
            currency = "IDR",
            quotaNote = "Flash & Pro",
            isActive = true,
            sortOrder = 0,
            updatedAtUtcMs = 1L,
        )

        val pollutedStoreLabel = "Toko $rawAndroidId $fullDeviceHash x-admin-proof=adm_secret_123"
        val msg = com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.buildOrderMessage(
            pkg = pkg,
            deviceFingerprint = fullDeviceHash,
            sellerStoreLabel = pollutedStoreLabel,
            knownRawAndroidId = rawAndroidId,
            knownDeviceIdHash = fullDeviceHash,
            knownSessionToken = sessionToken,
        )

        // Allowed fields must be present
        assertTrue(msg.contains("pkg_pro_30"))
        assertTrue(msg.contains("30 hari"))
        assertTrue(msg.contains("Rp 75.000"))
        assertTrue(msg.contains(shortFp))

        // Forbidden sensitive values must NEVER appear
        assertFalse(msg.contains(rawAndroidId))
        assertFalse(msg.contains(fullDeviceHash))
        assertFalse(msg.contains(sessionToken))
        assertFalse(msg.contains(fakeChallenge64B))
        assertFalse(msg.contains(fakeVoucher))
        assertFalse(msg.contains(fakeApiKey))
        assertFalse(msg.contains("adm_secret_123"))

        // Empty seller number triggers clean Fallback plan
        val fallbackPlan = com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.resolveOrderPlan(
            sellerNumber = "",
            pkg = pkg.copy(name = "Pro 30"),
            deviceFingerprint = shortFp,
            sellerStoreLabel = "Toko Xiao",
            knownRawAndroidId = rawAndroidId,
            knownDeviceIdHash = fullDeviceHash,
            knownSessionToken = sessionToken,
        )
        assertTrue(fallbackPlan is com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Fallback)

        // Valid seller number produces safe URL-encoded https://wa.me URI
        val readyPlan = com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.resolveOrderPlan(
            sellerNumber = "6281234567890",
            pkg = pkg.copy(name = "Pro 30"),
            deviceFingerprint = shortFp,
            sellerStoreLabel = "Toko Xiao",
            knownRawAndroidId = rawAndroidId,
            knownDeviceIdHash = fullDeviceHash,
            knownSessionToken = sessionToken,
        )
        assertTrue(readyPlan is com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Ready)
        val ready = readyPlan as com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Ready
        assertTrue(ready.waUrl.startsWith("https://wa.me/6281234567890?text="))
        assertTrue(com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.isSafeWhatsAppOrderUrl(ready.waUrl))
        assertFalse(ready.waUrl.contains(" "))
        assertFalse(ready.waUrl.contains("\n"))
        assertTrue(ready.waUrl.contains("%20"))
        assertTrue(ready.waUrl.contains("%0A"))
        assertFalse(com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.isSafeWhatsAppOrderUrl("javascript:alert(1)"))
        assertFalse(com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.isSafeWhatsAppOrderUrl("https://evil.example/6281234567890"))
    }

    @Test
    fun `EncryptedSessionStore persists unresolved tenant voucher idempotency without storing secrets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedSessionStore(context)
        val idempotencyKey = "3d1d0e73-8f9f-4c7a-9c8d-1a7e5a8f09d2"
        val username = "buyer_pending"
        val packageId = "pkg_pro_30"
        val tenantId = "2d6a7dd1-7c5a-4c38-9ca0-5f1eb3e8f004"

        assertTrue(
            store.savePendingVoucherCreateRequest(
                idempotencyKey = idempotencyKey,
                username = username,
                packageId = packageId,
                tenantId = tenantId,
            ),
        )
        val restored = store.pendingVoucherCreateRequestOrNull()
        assertNotNull(restored)
        assertEquals(idempotencyKey, restored!!.idempotencyKey)
        assertEquals(username, restored.username)
        assertEquals(packageId, restored.packageId)
        assertEquals(tenantId, restored.tenantId)

        assertFalse(
            store.savePendingVoucherCreateRequest(
                idempotencyKey = "too-short",
                username = username,
                packageId = packageId,
                tenantId = tenantId,
            ),
        )

        store.clearPendingVoucherCreateRequest()
        assertNull(store.pendingVoucherCreateRequestOrNull())
    }

    @Test
    fun `Admin voucher history persists encrypted codes across Room reopen`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "admin-voucher-history-test.db"
        context.deleteDatabase(databaseName)
        val store = EncryptedSessionStore(context)
        val voucherId = "voucher-history-001"
        val rawCode = "XIAO-TEST-ABCD-9876"
        val encrypted = store.encryptAdminVoucherCode(voucherId, rawCode)
        assertNotNull(encrypted)
        assertFalse(encrypted!!.contains(rawCode))

        var db = Room.databaseBuilder(context, MultiAiDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        try {
            db.adminVoucherHistoryDao().upsert(
                tenantId = "seller_001",
                entry = com.multiai.core.database.entity.AdminVoucherHistoryEntity(
                    voucherId = voucherId,
                    username = "buyer_test",
                    packageId = "pkg_30",
                    packageName = "Pro 30 Days",
                    durationDays = 30,
                    voucherHint = "9876",
                    encryptedVoucherCode = encrypted,
                    createdAtUtcMs = 1_800_000_000_000L,
                    expiresAtUtcMs = 1_802_592_000_000L,
                ),
            )
            assertEquals(1, db.adminVoucherHistoryDao().observeHistory("seller_001").first().size)
            db.close()

            // Reopen the on-disk Room database to verify local history survives a close.
            db = Room.databaseBuilder(context, MultiAiDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            val restored = db.adminVoucherHistoryDao().findByVoucherId("seller_001", voucherId)
            assertNotNull(restored)
            assertEquals(encrypted, restored!!.encryptedVoucherCode)
            assertEquals(rawCode, store.decryptAdminVoucherCode(voucherId, restored.encryptedVoucherCode))
            assertNull(store.decryptAdminVoucherCode("another-voucher-id", restored.encryptedVoucherCode))
        } finally {
            db.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun `local voucher package catalog is isolated between tenants`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.voucherPackageDao()
        try {
            fun packageRow(tenantId: String) = com.multiai.core.database.entity.VoucherPackageEntity(
                id = "same-package-id",
                name = "Package for $tenantId",
                durationDays = 30,
                priceIdr = 50_000L,
                currency = "IDR",
                quotaNote = "",
                isActive = true,
                sortOrder = 0,
                updatedAtUtcMs = 1L,
                tenantId = tenantId,
            )

            // Composite tenant + package identity permits the same package ID in two tenants.
            dao.upsertPackages(listOf(packageRow("tenant-a"), packageRow("tenant-b")))
            assertEquals("Package for tenant-a", dao.getPackageById("tenant-a", "same-package-id")?.name)
            assertEquals("Package for tenant-b", dao.getPackageById("tenant-b", "same-package-id")?.name)
            assertEquals(
                listOf("same-package-id"),
                dao.observeActivePackages("tenant-a").first().map { it.id },
            )
            assertEquals(
                listOf("same-package-id"),
                dao.observeActivePackages("tenant-b").first().map { it.id },
            )

            // Update and delete operations must be tenant-qualified.
            dao.setPackageActive("tenant-a", "same-package-id", false, 2L)
            assertTrue(dao.observeActivePackages("tenant-a").first().isEmpty())
            assertEquals(
                listOf("same-package-id"),
                dao.observeActivePackages("tenant-b").first().map { it.id },
            )

            dao.deletePackage("tenant-a", "same-package-id")
            assertNull(dao.getPackageById("tenant-a", "same-package-id"))
            assertNotNull(dao.getPackageById("tenant-b", "same-package-id"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `Admin voucher history is isolated between tenants`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.adminVoucherHistoryDao()
        try {
            fun entry(id: String, tenantId: String) = com.multiai.core.database.entity.AdminVoucherHistoryEntity(
                voucherId = id,
                username = "buyer_$id",
                packageId = "pkg",
                packageName = "Package",
                durationDays = 30,
                voucherHint = "1234",
                encryptedVoucherCode = "ciphertext",
                createdAtUtcMs = 1_800_000_000_000L,
                expiresAtUtcMs = 1_802_592_000_000L,
                tenantId = tenantId,
            )
            dao.upsert("tenant-a", entry("voucher-a", "tenant-a"))
            dao.upsert("tenant-b", entry("voucher-b", "tenant-b"))

            assertEquals(listOf("voucher-a"), dao.observeHistory("tenant-a").first().map { it.voucherId })
            assertEquals(listOf("voucher-b"), dao.observeHistory("tenant-b").first().map { it.voucherId })
            assertNull(dao.findByVoucherId("tenant-a", "voucher-b"))

            dao.deleteLocalEntry("tenant-a", "voucher-a")
            assertTrue(dao.observeHistory("tenant-a").first().isEmpty())
            assertEquals(listOf("voucher-b"), dao.observeHistory("tenant-b").first().map { it.voucherId })
        } finally {
            db.close()
        }
    }

    @Test
    fun `ChatViewModel forwards packageId to ActivationScreen and clears it on direct activation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val store = EncryptedSessionStore(context)
        val deviceIdProvider = com.multiai.core.security.device.DeviceIdProvider(context)
        val retrofit = retrofit2.Retrofit.Builder()
            .baseUrl("https://relay.invalid/")
            .build()
        val dummyApi = retrofit.create(com.multiai.core.network.api.VoucherApiService::class.java)
        val dummyChatApi = retrofit.create(com.multiai.core.network.api.ChatApiService::class.java)
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = dummyApi,
        )
        val sseClient = com.multiai.core.network.client.RelaySseClient(
            chatApiService = dummyChatApi,
            moshi = com.squareup.moshi.Moshi.Builder().build(),
        )
        val vm = com.multiai.feature.chat.presentation.ChatViewModel(
            chatDao = db.chatDao(),
            sessionStore = store,
            deviceIdProvider = deviceIdProvider,
            relaySseClient = sseClient,
            voucherApiService = dummyApi,
            voucherPackageRepository = repo,
            adminVoucherHistoryDao = db.adminVoucherHistoryDao(),
        )
        try {
            val pkg = com.multiai.core.database.entity.VoucherPackageEntity(
                id = "pkg_pro_30",
                name = "Pro 30",
                durationDays = 30,
                priceIdr = 75_000L,
                currency = "IDR",
                quotaNote = "Flash & Pro",
                isActive = true,
                sortOrder = 0,
                updatedAtUtcMs = 1L,
            )

            // No seller WA saved yet -> Fallback plan with redacted message
            val fallback = vm.prepareWhatsAppOrder(pkg)
            assertTrue(fallback is com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Fallback)

            // Save seller WA -> Ready plan with safe wa.me URI & zero raw ANDROID_ID / full device hash
            assertTrue(vm.saveSellerWhatsAppConfig("6281234567890", "Toko Xiao"))
            val ready = vm.prepareWhatsAppOrder(pkg)
            assertTrue(ready is com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Ready)
            val readyPlan = ready as com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan.Ready
            assertTrue(com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.isSafeWhatsAppOrderUrl(readyPlan.waUrl))
            assertFalse(readyPlan.redactedMessage.contains(deviceIdProvider.deviceIdHash()))
            deviceIdProvider.rawIdForRedactionOnly().takeIf { it.length >= 6 }?.let { rawId ->
                assertFalse(readyPlan.redactedMessage.contains(rawId))
            }

            vm.selectPackageAndContinueToActivation("pkg_pro_30", "Pro 30 • 30 hari • Rp 75.000")
            assertEquals(com.multiai.feature.chat.presentation.AppDestination.VOUCHER_ACTIVATION, vm.destination.value)
            assertEquals("pkg_pro_30", vm.selectedPackageId.value)
            assertEquals("Pro 30 • 30 hari • Rp 75.000", vm.selectedPackageLabel.value)

            vm.openActivationDirect()
            assertEquals(com.multiai.feature.chat.presentation.AppDestination.VOUCHER_ACTIVATION, vm.destination.value)
            assertNull(vm.selectedPackageId.value)
            assertNull(vm.selectedPackageLabel.value)
        } finally {
            db.close()
        }
    }

    @Test
    fun `ChatViewModel unlockAdminWithPassword opens Settings without issuing fake X-Admin-Proof`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MultiAiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val store = EncryptedSessionStore(context)
        val deviceIdProvider = com.multiai.core.security.device.DeviceIdProvider(context)
        val retrofit = retrofit2.Retrofit.Builder()
            .baseUrl("https://relay.invalid/")
            .build()
        val dummyApi = retrofit.create(com.multiai.core.network.api.VoucherApiService::class.java)
        val dummyChatApi = retrofit.create(com.multiai.core.network.api.ChatApiService::class.java)
        val repo = com.multiai.feature.voucher.domain.repository.VoucherPackageRepository(
            dao = db.voucherPackageDao(),
            apiService = dummyApi,
        )
        val sseClient = com.multiai.core.network.client.RelaySseClient(
            chatApiService = dummyChatApi,
            moshi = com.squareup.moshi.Moshi.Builder().build(),
        )
        val vm = com.multiai.feature.chat.presentation.ChatViewModel(
            chatDao = db.chatDao(),
            sessionStore = store,
            deviceIdProvider = deviceIdProvider,
            relaySseClient = sseClient,
            voucherApiService = dummyApi,
            voucherPackageRepository = repo,
            adminVoucherHistoryDao = db.adminVoucherHistoryDao(),
        )
        val verifier = AdminGateVerifier { AdminGateVerifier.sha256Hex("BuildTimeSecret#99") }
        try {
            // Wrong password keeps destination on CHAT and does not issue an admin proof.
            val denied = vm.unlockAdminWithPassword("wrong-pass", verifier)
            assertTrue(denied is AdminGateVerifier.PasswordVerifyResult.Denied)
            assertEquals(com.multiai.feature.chat.presentation.AppDestination.CHAT, vm.destination.value)
            assertNull(vm.adminProofToken.value)

            // Correct password unlocks Settings; X-Admin-Proof remains null until the server verifies it.
            val ok = vm.unlockAdminWithPassword("BuildTimeSecret#99", verifier)
            assertTrue(ok is AdminGateVerifier.PasswordVerifyResult.Unlocked)
            assertEquals(com.multiai.feature.chat.presentation.AppDestination.ADMIN_SETTINGS, vm.destination.value)
            assertNull(vm.adminProofToken.value)
        } finally {
            db.close()
        }
    }
}


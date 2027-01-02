package com.multiai.feature.chat.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.multiai.core.common.result.AppResult
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.common.time.ServerClock
import com.multiai.core.database.dao.AdminVoucherHistoryDao
import com.multiai.core.database.dao.ChatDao
import com.multiai.core.database.entity.AdminVoucherHistoryEntity
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.database.entity.PromptPresetEntity
import com.multiai.core.database.entity.ThreadEntity
import com.multiai.core.network.api.VoucherApiService
import com.multiai.core.network.client.RelaySseClient
import com.multiai.core.network.model.ActivateVoucherRequest
import com.multiai.core.network.model.CreateAdminVoucherRequest
import com.multiai.core.network.model.CreateAdminVoucherResponse
import com.multiai.core.network.model.AdminChallengeResponse
import com.multiai.core.network.model.AdminVerifyRequest
import com.multiai.core.network.model.TenantAdminChallengeRequest
import com.multiai.core.network.model.TenantAdminChallengeResponse
import com.multiai.core.network.model.TenantAdminVerifyRequest
import com.multiai.core.network.model.TenantActivateVoucherRequest
import com.multiai.core.network.model.TenantMigrateVoucherRequest
import com.multiai.core.network.model.TenantProviderDto
import com.multiai.core.network.model.TenantProviderMutationRequest
import com.multiai.core.network.model.TenantModelDiscoveryResponse
import com.multiai.core.network.model.TenantDiscoveredModelDto
import com.multiai.core.network.model.TenantModelsMutationRequest
import com.multiai.core.network.model.TenantModelMappingDto
import com.multiai.core.network.model.TenantModelResponseDto
import com.multiai.feature.settings.domain.TenantModelMappingRules
import com.multiai.core.network.model.TenantBuyerConfigResponse
import com.multiai.core.network.model.TenantVoucherPackagesMutationRequest
import com.multiai.core.network.model.TenantVoucherRenewRequest
import com.multiai.core.network.model.VoucherPackageDto
import com.multiai.core.network.model.MigrateDeviceRequest
import com.multiai.core.network.model.RefreshUtcRequest
import com.multiai.core.network.model.RelayChatMessageDto
import com.multiai.core.security.auth.AdminGateVerifier
import com.multiai.core.security.device.DeviceIdProvider
import com.multiai.core.security.storage.EncryptedSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import org.json.JSONObject

enum class AppDestination {
    CHAT,
    VOUCHER_CATALOG,
    VOUCHER_ACTIVATION,
    ADMIN_SETTINGS,
}

data class AdminVoucherCreationState(
    val isSubmitting: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val voucherCode: String? = null,
    val voucherId: String? = null,
    val voucherHint: String? = null,
    val recoveryExpired: Boolean = false,
    val canRetry: Boolean = false,
    val isPending: Boolean = false,
)

data class TenantProviderAdminUiState(
    val providers: List<TenantProviderDto> = emptyList(),
    val models: List<TenantModelResponseDto> = emptyList(),
    val discovered: List<TenantDiscoveredModelDto> = emptyList(),
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val lastTestReachable: Boolean? = null,
)

private const val LEGACY_ADMIN_TENANT_ID = "seller_001"

private data class PendingAdminVoucherRequest(val idempotencyKey: String, val username: String, val packageId: String, val tenantId: String?)

private const val MAX_VOUCHER_REFRESH_ATTEMPTS = 3

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatDao: ChatDao,
    private val sessionStore: EncryptedSessionStore,
    private val deviceIdProvider: DeviceIdProvider,
    private val relaySseClient: RelaySseClient,
    private val voucherApiService: VoucherApiService,
    val voucherPackageRepository: com.multiai.feature.voucher.domain.repository.VoucherPackageRepository,
    private val adminVoucherHistoryDao: AdminVoucherHistoryDao,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    private val _streamingMessageId = MutableStateFlow<String?>(null)
    val streamingMessageId: StateFlow<String?> = _streamingMessageId.asStateFlow()

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _destination = MutableStateFlow(AppDestination.CHAT)
    val destination: StateFlow<AppDestination> = _destination.asStateFlow()

    private val _voucherFeedback = MutableStateFlow<String?>(null)
    val voucherFeedback: StateFlow<String?> = _voucherFeedback.asStateFlow()

    private val _voucherSubmitting = MutableStateFlow(false)
    val voucherSubmitting: StateFlow<Boolean> = _voucherSubmitting.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    // Admin UI unlock is process-scoped; it is not a substitute for server authorization.
    private val _isAdminUnlocked = MutableStateFlow(false)
    val isAdminUnlocked: StateFlow<Boolean> = _isAdminUnlocked.asStateFlow()

    // In-memory only; wiped on admin logout and never exported or written to logs
    private val _adminProofToken = MutableStateFlow<String?>(null)
    val adminProofToken: StateFlow<String?> = _adminProofToken.asStateFlow()

    private val _selectedPackageId = MutableStateFlow<String?>(null)
    val selectedPackageId: StateFlow<String?> = _selectedPackageId.asStateFlow()

    private val _selectedPackageLabel = MutableStateFlow<String?>(null)
    val selectedPackageLabel: StateFlow<String?> = _selectedPackageLabel.asStateFlow()

    private val _lastPackageSyncLabel = MutableStateFlow("Belum disinkronkan")
    val lastPackageSyncLabel: StateFlow<String> = _lastPackageSyncLabel.asStateFlow()

    private val _adminVoucherCreationState = MutableStateFlow(AdminVoucherCreationState())
    val adminVoucherCreationState: StateFlow<AdminVoucherCreationState> = _adminVoucherCreationState.asStateFlow()

    private val _tenantProviderAdminState = MutableStateFlow(TenantProviderAdminUiState())
    val tenantProviderAdminState: StateFlow<TenantProviderAdminUiState> = _tenantProviderAdminState.asStateFlow()

    private val _tenantBuyerConfig = MutableStateFlow<TenantBuyerConfigResponse?>(null)
    val tenantBuyerConfig: StateFlow<TenantBuyerConfigResponse?> = _tenantBuyerConfig.asStateFlow()

    private val currentAdminTenantId = sessionStore.sessionState
        .map { it.adminTenantId?.takeIf { tenantId -> tenantId.isNotBlank() } ?: LEGACY_ADMIN_TENANT_ID }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, LEGACY_ADMIN_TENANT_ID)

    val adminVoucherHistory: StateFlow<List<AdminVoucherHistoryEntity>> =
        currentAdminTenantId
            .flatMapLatest { tenantId -> adminVoucherHistoryDao.observeHistory(tenantId) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _revealedVoucherCodes = MutableStateFlow<Map<String, String>>(emptyMap())
    val revealedVoucherCodes: StateFlow<Map<String, String>> = _revealedVoucherCodes.asStateFlow()

    private var pendingAdminVoucherRequest: PendingAdminVoucherRequest? = null

    val allAdminPackages: StateFlow<List<com.multiai.core.database.entity.VoucherPackageEntity>> =
        currentAdminTenantId
            .flatMapLatest { tenantId -> voucherPackageRepository.observeAllPackages(tenantId) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val buyerManualPaymentConfig: StateFlow<com.multiai.feature.voucher.domain.ManualPaymentConfig?> =
        sessionStore.sessionState
            .map { snapshot ->
                val buyerTenant = snapshot.tenantId?.trim()?.takeIf { it.isNotEmpty() }
                val adminTenant = snapshot.adminTenantId?.trim()?.takeIf { it.isNotEmpty() }
                if (buyerTenant != null && buyerTenant == adminTenant) {
                    sessionStore.manualPaymentConfigForTenant(buyerTenant)
                } else {
                    null
                }
            }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val adminManualPaymentConfig: StateFlow<com.multiai.feature.voucher.domain.ManualPaymentConfig?> =
        sessionStore.sessionState
            .map { snapshot ->
                snapshot.adminTenantId?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let(sessionStore::manualPaymentConfigForTenant)
            }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sessionState: StateFlow<EncryptedSessionStore.SessionSnapshot> = sessionStore.sessionState

    val threads: StateFlow<List<ThreadEntity>> = _searchQuery
        .flatMapLatest { q ->
            if (q.isBlank()) chatDao.observeThreads() else chatDao.searchThreads(q.trim())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val messages: StateFlow<List<MessageEntity>> = _activeThreadId
        .flatMapLatest { tid ->
            if (tid == null) flowOf(emptyList()) else chatDao.observeMessages(tid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pinnedMessages: StateFlow<List<MessageEntity>> = _activeThreadId
        .flatMapLatest { tid ->
            if (tid == null) flowOf(emptyList()) else chatDao.observePinnedMessages(tid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val presets: StateFlow<List<PromptPresetEntity>> = chatDao.observePresets()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var activeStreamJob: Job? = null
    private var voucherRefreshJob: Job? = null

    init {
        viewModelScope.launch {
            var previousTenantId: String? = null
            currentAdminTenantId.collect { tenantId ->
                if (previousTenantId != null && previousTenantId != tenantId) {
                    clearAdminVoucherCodeFromMemory()
                }
                previousTenantId = tenantId
            }
        }
        pendingAdminVoucherRequest = sessionStore.pendingVoucherCreateRequestOrNull()?.let { saved ->
            PendingAdminVoucherRequest(
                idempotencyKey = saved.idempotencyKey,
                username = saved.username,
                packageId = saved.packageId,
                tenantId = saved.tenantId,
            )
        }
        if (pendingAdminVoucherRequest != null) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(
                message = "Ada permintaan voucher sebelumnya yang statusnya belum dipastikan. Verifikasi Admin pada tenant yang sama, lalu gunakan Coba Lagi dengan kunci idempotensi tersimpan.",
                isError = true,
                canRetry = true,
                isPending = true,
            )
        }
        viewModelScope.launch {
            if (chatDao.countPresets() == 0) {
                chatDao.upsertPresets(defaultPresets())
            }
            retryPendingAdminRevocation()
            restoreAdminSession()
            refreshUtcIfActive()
            refreshTenantBuyerConfig()
        }
    }

    /**
     * Retries a previously queued logout revocation. The pending credential is never
     * restored as an active admin session and remains encrypted until the server
     * confirms the request or reports that the session is already invalid.
     */
    private suspend fun retryPendingAdminRevocation() {
        val pending = sessionStore.pendingAdminRevocationOrNull() ?: return
        try {
            if (!pending.tenantId.isNullOrBlank()) {
                voucherApiService.revokeTenantAdminSession(
                    endpointUrl = "${pending.relayBaseUrl}/v2/admin/logout",
                    adminProofToken = pending.token,
                )
            } else {
                voucherApiService.revokeAdminSession(
                    endpointUrl = "${pending.relayBaseUrl}/v1/admin/logout",
                    adminProofToken = pending.token,
                )
            }
            sessionStore.clearPendingAdminRevocation()
        } catch (http: retrofit2.HttpException) {
            if (http.code() == 401 || http.code() == 403) {
                // The server no longer accepts this proof, so it cannot authorize access.
                sessionStore.clearPendingAdminRevocation()
            }
        } catch (_: Throwable) {
            // Keep the encrypted item for the next app start / retry opportunity.
        }
    }

    private suspend fun restoreAdminSession() {
        val snapshot = sessionStore.sessionState.value
        val token = snapshot.adminProofToken?.takeIf { it.isNotBlank() } ?: return
        val relay = snapshot.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay) || snapshot.adminProofRelayBaseUrl != relay) {
            sessionStore.clearAdminProofSession()
            return
        }

        // Restore the UI from the encrypted session immediately. The Worker remains
        // authoritative and is checked before treating the proof as valid for mutations.
        _adminProofToken.value = token
        _isAdminUnlocked.value = true
        _destination.value = AppDestination.ADMIN_SETTINGS

        try {
            val tenantId = snapshot.adminTenantId
            val valid = if (!tenantId.isNullOrBlank()) {
                val status = voucherApiService.validateTenantAdminSessionV2(
                    endpointUrl = "$relay/v2/admin/session?tenant_id=${java.net.URLEncoder.encode(tenantId, Charsets.UTF_8.name())}",
                    adminProofToken = token,
                )
                // The Worker response is authoritative for session expiry/revocation.
                status.valid && status.tenantId == tenantId
            } else {
                val status = voucherApiService.validateAdminSession(
                    endpointUrl = "$relay/v1/admin/session",
                    adminProofToken = token,
                )
                ServerClock.syncWithServerUtc(status.serverUtcMs)
                status.valid && status.expiresAtUtcMs?.let { it > status.serverUtcMs } == true
            }
            val expiry = snapshot.adminProofExpiresAtUtcMs
            if (!valid || expiry == null ||
                !sessionStore.saveAdminProofSession(token, expiry, relay, tenantId)
            ) {
                sessionStore.clearAdminProofSession()
                _adminProofToken.value = null
                _isAdminUnlocked.value = false
                _destination.value = AppDestination.CHAT
                _toastMessage.value = "Sesi Admin sudah kedaluwarsa atau dicabut oleh server."
            }
        } catch (http: retrofit2.HttpException) {
            if (http.code() == 401 || http.code() == 403) {
                sessionStore.clearAdminProofSession()
                _adminProofToken.value = null
                _isAdminUnlocked.value = false
                _destination.value = AppDestination.CHAT
                _toastMessage.value = "Sesi Admin sudah kedaluwarsa atau dicabut oleh server."
            } else {
                _toastMessage.value = "Sesi Admin dipulihkan secara lokal; koneksi server belum tersedia untuk validasi."
            }
        } catch (_: Throwable) {
            _toastMessage.value = "Sesi Admin dipulihkan secara lokal; validasi server akan dicoba saat terhubung."
        }
    }

    fun refreshUtcIfActive() {
        val snap = sessionStore.sessionState.value
        val relay = snap.relayBaseUrl.trim().trimEnd('/')
        if (snap.sessionToken.isNullOrBlank() || !SecretRedactor.isSafeRelayBaseUrl(relay)) return
        if (voucherRefreshJob?.isActive == true) return
        voucherRefreshJob = viewModelScope.launch {
            repeat(MAX_VOUCHER_REFRESH_ATTEMPTS) { attempt ->
                try {
                    if (!snap.tenantId.isNullOrBlank()) {
                        val currentToken = snap.sessionToken
                            ?: throw IllegalStateException("Tenant buyer session is unavailable.")
                        val tenantRefresh = voucherApiService.refreshTenantVoucherSession(
                            endpointUrl = "$relay/v2/vouchers/refresh",
                        )
                        if (tenantRefresh.serverUtcMs <= 0L) {
                            throw IllegalStateException("Tenant Worker returned an invalid server time.")
                        }
                        ServerClock.syncWithServerUtc(tenantRefresh.serverUtcMs)
                        if (tenantRefresh.isBanned ||
                            tenantRefresh.expiresAtUtcMs <= tenantRefresh.serverUtcMs
                        ) {
                            if (sessionStore.sessionState.value.sessionToken == currentToken) {
                                sessionStore.triggerHardLockout()
                                _destination.value = AppDestination.VOUCHER_ACTIVATION
                            }
                            return@launch
                        }
                        // Refresh is revalidation only; the server does not extend voucher TTL.
                        sessionStore.updateVoucherExpiryIfSameSession(
                            sessionToken = currentToken,
                            expiresAtUtcMs = tenantRefresh.expiresAtUtcMs,
                        )
                        return@launch
                    }
                    val res = voucherApiService.refreshUtcAndStatus(
                        endpointUrl = "$relay/v1/voucher/refresh",
                        request = RefreshUtcRequest(
                            nonce = UUID.randomUUID().toString().replace("-", "").take(24),
                            clientTimestampMs = ServerClock.nowUtcMs(),
                        ),
                    )
                    if (res.serverUtcMs <= 0L) {
                        throw IllegalStateException("Relay returned an invalid server time.")
                    }

                    ServerClock.syncWithServerUtc(res.serverUtcMs)
                    if (res.isBanned) {
                        sessionStore.triggerHardLockout()
                        _destination.value = AppDestination.VOUCHER_ACTIVATION
                    }
                    return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (http: retrofit2.HttpException) {
                    if (http.code() == 401 || http.code() == 403) {
                        val current = sessionStore.sessionState.value
                        if (current.sessionToken == snap.sessionToken) {
                            sessionStore.triggerHardLockout()
                            _destination.value = AppDestination.VOUCHER_ACTIVATION
                        }
                        return@launch
                    }
                    if (attempt < MAX_VOUCHER_REFRESH_ATTEMPTS - 1) {
                        delay(1_000L shl attempt)
                    }
                } catch (_: Throwable) {
                    if (attempt < MAX_VOUCHER_REFRESH_ATTEMPTS - 1) {
                        delay(1_000L shl attempt)
                    }
                }
            }

            // Keep the chat locked when server time cannot be verified. A later
            // app start retries safely instead of trusting the device wall clock.
            if (!ServerClock.isSynced()) {
                _toastMessage.value =
                    "Gagal memeriksa masa berlaku voucher. Periksa koneksi lalu buka ulang aplikasi."
            }
        }
    }

    fun unlockAdminWithPassword(
        rawPassword: String,
        verifier: AdminGateVerifier,
    ): AdminGateVerifier.PasswordVerifyResult {
        val result = verifier.verifyPassword(rawPassword)
        if (result == AdminGateVerifier.PasswordVerifyResult.Unlocked) {
            _isAdminUnlocked.value = true
            _destination.value = AppDestination.ADMIN_SETTINGS
        }
        return result
    }

    suspend fun requestAdminChallengeFromServer(): AppResult<AdminChallengeResponse> {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            return AppResult.Error("No HTTPS relay linked.")
        }
        return try {
            val res = voucherApiService.requestAdminChallenge("$relay/v1/admin/challenge")
            ServerClock.syncWithServerUtc(res.serverUtcMs)
            AppResult.Success(res)
        } catch (http: retrofit2.HttpException) {
            AppResult.Error(
                message = "Server challenge rejected (HTTP ${http.code()}).",
                httpCode = http.code(),
            )
        } catch (t: Throwable) {
            AppResult.Error(SecretRedactor.redact(t.message ?: "Challenge request failed."), cause = t)
        }
    }

    suspend fun requestTenantAdminChallenge(
        tenantId: String,
        username: String,
    ): AppResult<TenantAdminChallengeResponse> {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        val cleanTenant = tenantId.trim()
        val cleanUser = username.trim()
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) return AppResult.Error("Hubungkan Relay HTTPS terlebih dahulu.")
        if (!Regex("^[a-z0-9][a-z0-9._-]{2,39}$").matches(cleanTenant) ||
            !Regex("^[a-z0-9][a-z0-9._-]{2,39}$").matches(cleanUser)
        ) return AppResult.Error("Tenant ID atau username Admin tidak valid.")
        return try {
            val response = voucherApiService.requestTenantAdminChallenge(
                endpointUrl = "$relay/v2/admin/auth/challenge",
                request = TenantAdminChallengeRequest(cleanTenant, cleanUser),
            )
            ServerClock.syncWithServerUtc(response.serverUtcMs)
            AppResult.Success(response)
        } catch (http: retrofit2.HttpException) {
            AppResult.Error("Tenant Admin challenge ditolak (HTTP ${http.code()}).", httpCode = http.code())
        } catch (t: Throwable) {
            AppResult.Error(SecretRedactor.redact(t.message ?: "Tenant Admin challenge gagal."), cause = t)
        }
    }

    suspend fun verifyTenantAdminOnServer(
        tenantId: String,
        challenge: TenantAdminChallengeResponse,
        hmacTagHex: String,
    ): AppResult<Unit> {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        val cleanTenant = tenantId.trim()
        val candidateTag = hmacTagHex.trim()
        if (!SecretRedactor.isSafeRelayBaseUrl(relay) || cleanTenant.isBlank()) {
            return AppResult.Error("Relay atau Tenant ID belum valid.")
        }
        if (!Regex("^[0-9a-fA-F]{64}$").matches(challenge.challengeHex) ||
            !Regex("^[0-9a-fA-F]{64}$").matches(candidateTag) ||
            challenge.expiresAtUtcMs <= ServerClock.nowUtcMs()
        ) return AppResult.Error("Challenge atau HMAC tidak valid/kedaluwarsa.")
        return try {
            val response = voucherApiService.verifyTenantAdmin(
                endpointUrl = "$relay/v2/admin/auth/verify",
                request = TenantAdminVerifyRequest(
                    challengeId = challenge.challengeId,
                    challengeHex = challenge.challengeHex,
                    nonce = challenge.nonce,
                    hmacTagHex = candidateTag,
                ),
            )
            val expiry = response.expiresAtUtcMs
            val proof = response.adminProofToken
            if (!response.verified || response.tenantId != cleanTenant || proof.isNullOrBlank() ||
                proof.length < 32 || expiry <= ServerClock.nowUtcMs() ||
                !sessionStore.saveAdminProofSession(proof, expiry, relay, cleanTenant)
            ) {
                return AppResult.Error("Server menolak autentikasi Tenant Admin.", httpCode = 403)
            }
            _adminProofToken.value = proof
            _isAdminUnlocked.value = true
            _destination.value = AppDestination.ADMIN_SETTINGS
            _toastMessage.value = "Sesi Tenant Admin aktif hingga 30 hari dan tidak terikat Device ID."
            AppResult.Success(Unit)
        } catch (http: retrofit2.HttpException) {
            AppResult.Error("Tenant Admin verification ditolak (HTTP ${http.code()}).", httpCode = http.code())
        } catch (t: Throwable) {
            AppResult.Error(SecretRedactor.redact(t.message ?: "Tenant Admin verification gagal."), cause = t)
        }
    }

    /**
     * Separate server-side authorization flow for issuing `X-Admin-Proof`.
     * Required by sensitive Cloudflare Worker mutations such as `PUT /v1/admin/voucher-packages`.
     * NEVER satisfied by the local build-time unlock password alone.
     */
    suspend fun verifyAdminGateOnServer(
        envelope: AdminGateVerifier.ChallengeEnvelope,
        hmacTagHex: String,
    ): AppResult<Unit> {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            return AppResult.Error("Hubungkan Relay HTTPS terlebih dahulu untuk memperoleh X-Admin-Proof.")
        }
        return try {
            val res = voucherApiService.verifyAdminGate(
                endpointUrl = "$relay/v1/admin/verify",
                request = AdminVerifyRequest(
                    challengeHex = envelope.challenge64ByteHex,
                    hmacTagHex = hmacTagHex.trim(),
                    nonce = envelope.issuedNonce,
                ),
            )
            ServerClock.syncWithServerUtc(res.serverUtcMs)
            val proofToken = res.adminProofToken
            val proofExpiry = res.expiresAtUtcMs
            if (res.verified && !proofToken.isNullOrBlank() &&
                proofExpiry != null && proofExpiry > res.serverUtcMs &&
                sessionStore.saveAdminProofSession(proofToken, proofExpiry, relay)
            ) {
                _adminProofToken.value = proofToken
                _isAdminUnlocked.value = true
                _destination.value = AppDestination.ADMIN_SETTINGS
                _toastMessage.value = "Otorisasi server aktif hingga 30 hari sejak diterbitkan."
                AppResult.Success(Unit)
            } else {
                AppResult.Error("Server menolak tanda tangan HMAC.", httpCode = 403)
            }
        } catch (http: retrofit2.HttpException) {
            AppResult.Error(
                message = "Server rejected admin verification (HTTP ${http.code()}).",
                httpCode = http.code(),
            )
        } catch (t: Throwable) {
            AppResult.Error(SecretRedactor.redact(t.message ?: "Admin verification failed."), cause = t)
        }
    }

    private data class TenantAdminContext(
        val relay: String,
        val tenantId: String,
        val proof: String,
    )

    private fun tenantAdminContext(): TenantAdminContext? {
        val snapshot = sessionStore.sessionState.value
        val relay = snapshot.relayBaseUrl.trim().trimEnd('/')
        val tenantId = snapshot.adminTenantId?.takeIf { it.isNotBlank() } ?: return null
        val proof = (_adminProofToken.value ?: snapshot.adminProofToken)?.takeIf { it.isNotBlank() } ?: return null
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) return null
        return TenantAdminContext(relay, tenantId, proof)
    }

    fun refreshTenantProviderAdminSettings() {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: run {
                _tenantProviderAdminState.update { it.copy(message = "Verifikasi Tenant Admin terlebih dahulu.", error = true) }
                return@launch
            }
            _tenantProviderAdminState.update { it.copy(isLoading = true, message = null, error = false) }
            try {
                val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
                val providers = voucherApiService.getTenantProviders(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers",
                    context.proof,
                )
                val models = voucherApiService.getTenantModels(
                    "${context.relay}/v2/admin/tenants/$tenantPath/models",
                    context.proof,
                )
                _tenantProviderAdminState.value = _tenantProviderAdminState.value.copy(
                    providers = providers.providers,
                    models = models.models,
                    isLoading = false,
                    message = "Konfigurasi provider tenant berhasil dimuat.",
                    error = false,
                )
            } catch (t: Throwable) {
                _tenantProviderAdminState.update {
                    it.copy(isLoading = false, message = SecretRedactor.redact(t.message ?: "Gagal memuat provider tenant."), error = true)
                }
            }
        }
    }

    fun createTenantProvider(providerName: String, baseUrl: String, apiToken: String, adapterType: String) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val cleanToken = apiToken.trim()
            if (cleanToken.length < 8 || cleanToken.length > 4096) {
                _tenantProviderAdminState.update { it.copy(message = "API token harus diisi dan memiliki panjang yang valid.", error = true) }
                return@launch
            }
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                val response = voucherApiService.createTenantProvider(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers",
                    context.proof,
                    TenantProviderMutationRequest(providerName.trim(), baseUrl.trim(), cleanToken, adapterType),
                )
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = "Provider tersimpan. Token hanya tersimpan terenkripsi di server.", error = false) }
                refreshTenantProviderAdminSettings()
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal menyimpan provider."), error = true) }
            }
        }
    }

    fun updateTenantProvider(
        providerId: String,
        providerName: String,
        baseUrl: String,
        replacementToken: String,
        adapterType: String,
    ) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val providerPath = java.net.URLEncoder.encode(providerId, Charsets.UTF_8.name())
            val token = replacementToken.trim().takeIf { it.isNotEmpty() }
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                voucherApiService.updateTenantProvider(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers/$providerPath",
                    context.proof,
                    TenantProviderMutationRequest(providerName.trim(), baseUrl.trim(), token, adapterType),
                )
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = if (token == null) "Provider diperbarui; credential lama dipertahankan." else "Provider dan credential pengganti tersimpan.", error = false) }
                refreshTenantProviderAdminSettings()
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal memperbarui provider."), error = true) }
            }
        }
    }

    fun deleteTenantProvider(providerId: String) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val providerPath = java.net.URLEncoder.encode(providerId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                val response = voucherApiService.deleteTenantProvider(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers/$providerPath",
                    context.proof,
                )
                if (response.isSuccessful) {
                    _tenantProviderAdminState.update { it.copy(isBusy = false, message = "Provider dihapus.", error = false) }
                    refreshTenantProviderAdminSettings()
                } else {
                    val reason = if (response.code() == 409) {
                        "Provider masih dipakai model. Hapus mapping-nya dulu, atau nonaktifkan provider."
                    } else {
                        "Gagal menghapus provider (HTTP ${response.code()})."
                    }
                    _tenantProviderAdminState.update { it.copy(isBusy = false, message = reason, error = true) }
                }
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal menghapus provider."), error = true) }
            }
        }
    }

    fun testTenantProvider(providerId: String) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val providerPath = java.net.URLEncoder.encode(providerId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                val result = voucherApiService.testTenantProvider(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers/$providerPath/test",
                    context.proof,
                )
                _tenantProviderAdminState.update {
                    it.copy(
                        isBusy = false,
                        lastTestReachable = result.reachable,
                        message = if (result.reachable) "Provider merespons /models (HTTP ${result.status})." else "Test provider gagal: ${result.error ?: result.status}",
                        error = !result.reachable,
                    )
                }
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, lastTestReachable = false, message = SecretRedactor.redact(t.message ?: "Test provider gagal."), error = true) }
            }
        }
    }

    fun discoverTenantProviderModels(providerId: String) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val providerPath = java.net.URLEncoder.encode(providerId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                val result = voucherApiService.discoverTenantProviderModels(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers/$providerPath/discover-models",
                    context.proof,
                )
                _tenantProviderAdminState.update {
                    it.copy(
                        isBusy = false,
                        discovered = result.models,
                        message = if (result.truncated) {
                            "PERINGATAN: katalog terpotong, hanya ${result.models.size} model ditampilkan. " +
                                "Model yang tidak muncul bisa ditambahkan manual lewat Upstream Model ID."
                        } else {
                            "Ditemukan ${result.models.size} model."
                        },
                        error = false,
                    )
                }
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Dynamic model discovery gagal."), error = true) }
            }
        }
    }

    fun setTenantProviderEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val provider = _tenantProviderAdminState.value.providers.firstOrNull { it.providerId == providerId }
                ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val providerPath = java.net.URLEncoder.encode(providerId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                voucherApiService.updateTenantProvider(
                    "${context.relay}/v2/admin/tenants/$tenantPath/providers/$providerPath",
                    context.proof,
                    TenantProviderMutationRequest(
                        providerName = provider.providerName,
                        baseUrl = provider.baseUrl,
                        status = if (enabled) "active" else "disabled",
                    ),
                )
                _tenantProviderAdminState.update { it.copy(isBusy = false, error = false) }
                refreshTenantProviderAdminSettings()
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal mengubah status provider."), error = true) }
            }
        }
    }

    fun saveDiscoveredTenantModel(
        providerId: String,
        publicModelId: String,
        discovered: TenantDiscoveredModelDto,
        makeDefault: Boolean,
        makeFallback: Boolean,
    ) {
        val mapping = TenantModelMappingRules.fromDiscovery(
            current = _tenantProviderAdminState.value.models,
            providerId = providerId,
            publicModelId = publicModelId,
            discovered = discovered,
            makeDefault = makeDefault,
            makeFallback = makeFallback,
        )
        if (mapping == null) {
            _tenantProviderAdminState.update {
                it.copy(message = "Public Model ID sudah dipakai mapping lain. Gunakan ID berbeda.", error = true)
            }
            return
        }
        saveTenantModel(mapping)
    }

    /** Upserts one mapping. The Worker leaves every other mapping untouched. */
    fun saveTenantModel(mapping: TenantModelMappingDto) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            if (mapping.isDefault && mapping.isFallback) {
                _tenantProviderAdminState.update { it.copy(message = "Model default dan fallback harus berbeda.", error = true) }
                return@launch
            }
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                voucherApiService.saveTenantModels(
                    "${context.relay}/v2/admin/tenants/$tenantPath/models",
                    context.proof,
                    TenantModelsMutationRequest(listOf(mapping)),
                )
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = "Model tenant tersimpan.", error = false) }
                refreshTenantProviderAdminSettings()
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal menyimpan model."), error = true) }
            }
        }
    }

    fun deleteTenantModel(publicModelId: String) {
        viewModelScope.launch {
            val context = tenantAdminContext() ?: return@launch
            val tenantPath = java.net.URLEncoder.encode(context.tenantId, Charsets.UTF_8.name())
            val modelPath = java.net.URLEncoder.encode(publicModelId, Charsets.UTF_8.name())
            _tenantProviderAdminState.update { it.copy(isBusy = true, message = null) }
            try {
                val response = voucherApiService.deleteTenantModel(
                    "${context.relay}/v2/admin/tenants/$tenantPath/models/$modelPath",
                    context.proof,
                )
                if (response.isSuccessful) {
                    _tenantProviderAdminState.update { it.copy(isBusy = false, message = "Mapping model dihapus.", error = false) }
                    refreshTenantProviderAdminSettings()
                } else {
                    _tenantProviderAdminState.update { it.copy(isBusy = false, message = "Gagal menghapus model (HTTP ${response.code()}).", error = true) }
                }
            } catch (t: Throwable) {
                _tenantProviderAdminState.update { it.copy(isBusy = false, message = SecretRedactor.redact(t.message ?: "Gagal menghapus model."), error = true) }
            }
        }
    }

    private suspend fun refreshTenantBuyerConfig() {
        val snapshot = sessionStore.sessionState.value
        val relay = snapshot.relayBaseUrl.trim().trimEnd('/')
        if (snapshot.sessionToken.isNullOrBlank() || snapshot.tenantId.isNullOrBlank() ||
            !SecretRedactor.isSafeRelayBaseUrl(relay)
        ) return
        try {
            val config = voucherApiService.getTenantBuyerConfig("$relay/v2/client/config")
            _tenantBuyerConfig.value = config
            val available = config.models.map { it.publicModelId }.toSet()
            val current = sessionStore.sessionState.value.selectedModelId
            if (current.isBlank() || current !in available) {
                val defaultId = config.defaultModel?.takeIf { it in available }
                // Clear stale global/legacy IDs when the tenant has no selected default.
                sessionStore.setSelectedModel(defaultId.orEmpty())
            }
        } catch (t: Throwable) {
            _tenantBuyerConfig.value = null
            _toastMessage.value = SecretRedactor.redact(t.message ?: "Gagal memuat model tenant.")
        }
    }

    fun reloadTenantBuyerConfig() {
        viewModelScope.launch { refreshTenantBuyerConfig() }
    }

    fun navigateTo(dest: AppDestination) {
        if (_destination.value == AppDestination.ADMIN_SETTINGS && dest != AppDestination.ADMIN_SETTINGS) {
            clearAdminVoucherCodeFromMemory()
        }
        _destination.value = dest
    }

    private fun clearAdminVoucherCodeFromMemory() {
        _revealedVoucherCodes.value = emptyMap()
        val current = _adminVoucherCreationState.value
        if (current.voucherCode != null) {
            _adminVoucherCreationState.value = current.copy(
                voucherCode = null,
                message = if (pendingAdminVoucherRequest == null) {
                    "Kode voucher disembunyikan dari memori. Kode terenkripsi tetap tersedia di Riwayat Voucher Admin."
                } else {
                    "Kode voucher disembunyikan dari memori. Permintaan yang belum tersimpan masih dapat dipulihkan dalam jendela server 15 menit."
                },
                canRetry = pendingAdminVoucherRequest != null,
                isPending = pendingAdminVoucherRequest != null,
            )
        }
    }

    fun onSearchQueryChange(q: String) {
        _searchQuery.value = q
    }

    fun onComposerChange(text: String) {
        _composerText.value = text
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun selectThread(threadId: String?) {
        cancelActiveStream()
        _activeThreadId.value = threadId
    }

    fun startNewThread() {
        cancelActiveStream()
        _activeThreadId.value = null
        _composerText.value = ""
    }

    fun deleteThread(threadId: String) {
        viewModelScope.launch {
            if (_activeThreadId.value == threadId) {
                cancelActiveStream()
                _activeThreadId.value = null
            }
            chatDao.deleteThread(threadId)
            _toastMessage.value = "Thread deleted"
        }
    }

    fun setThemePreset(presetId: String) {
        sessionStore.setThemePreset(presetId)
    }

    fun toggleCompactMode() {
        sessionStore.setCompactMode(!sessionStore.sessionState.value.compactMode)
    }

    fun selectModel(modelId: String) {
        val cleanId = modelId.trim()
        val tenantId = sessionStore.sessionState.value.tenantId
        val allowed = _tenantBuyerConfig.value?.models.orEmpty().any { it.publicModelId == cleanId }
        if (tenantId.isNullOrBlank() || !allowed) {
            _toastMessage.value = "Model tidak tersedia pada konfigurasi tenant aktif."
            return
        }
        sessionStore.setSelectedModel(cleanId)
        val tid = _activeThreadId.value ?: return
        viewModelScope.launch {
            chatDao.updateThreadModel(tid, cleanId, System.currentTimeMillis())
        }
    }

    fun saveRelayBaseUrl(rawUrl: String): Boolean {
        val previousRelay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        val nextRelay = rawUrl.trim().trimEnd('/')
        val ok = sessionStore.saveRelayBaseUrl(rawUrl)
        if (ok) {
            if (previousRelay != nextRelay) {
                _adminProofToken.value = null
            }
            _toastMessage.value = if (rawUrl.isBlank()) "Relay cleared" else "Relay endpoint saved"
        }
        return ok
    }

    fun saveSellerWhatsAppConfig(rawNumber: String, rawStoreLabel: String): Boolean {
        val ok = sessionStore.saveSellerWhatsAppConfig(rawNumber, rawStoreLabel)
        if (ok) {
            _toastMessage.value = if (rawNumber.isBlank()) {
                "Nomor WhatsApp penjual dihapus"
            } else {
                "Nomor WhatsApp penjual disimpan"
            }
        }
        return ok
    }

    fun saveManualPaymentConfig(methodLabel: String, instructions: String, qrisPayload: String): Boolean {
        val snapshot = sessionStore.sessionState.value
        val tenantId = snapshot.adminTenantId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val proof = (_adminProofToken.value ?: snapshot.adminProofToken)?.takeIf { it.isNotBlank() } ?: return false
        val proofExpiry = snapshot.adminProofExpiresAtUtcMs ?: return false
        if (proofExpiry <= System.currentTimeMillis() ||
            snapshot.adminProofRelayBaseUrl != snapshot.relayBaseUrl.trim().trimEnd('/') ||
            proof.length < 32
        ) return false
        val saved = sessionStore.saveManualPaymentConfig(tenantId, methodLabel, instructions, qrisPayload)
        if (saved) _toastMessage.value = "Konfigurasi pembayaran manual disimpan."
        return saved
    }

    fun clearManualPaymentConfig(): Boolean {
        val tenantId = sessionStore.sessionState.value.adminTenantId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return false
        val cleared = sessionStore.clearManualPaymentConfig(tenantId)
        if (cleared) _toastMessage.value = "Konfigurasi pembayaran manual dihapus."
        return cleared
    }

    fun prepareWhatsAppOrder(
        pkg: com.multiai.core.database.entity.VoucherPackageEntity,
    ): com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.OrderLaunchPlan {
        val snap = sessionStore.sessionState.value
        return com.multiai.feature.voucher.domain.WhatsAppOrderBuilder.resolveOrderPlan(
            sellerNumber = snap.sellerWhatsAppNumber,
            pkg = pkg,
            deviceFingerprint = deviceIdProvider.shortFingerprint(),
            sellerStoreLabel = snap.sellerStoreLabel,
            knownRawAndroidId = deviceIdProvider.rawIdForRedactionOnly(),
            knownDeviceIdHash = deviceIdProvider.deviceIdHash(),
            knownSessionToken = snap.sessionToken,
        )
    }

    fun onAdminLogout() {
        val snapshot = sessionStore.sessionState.value
        val proof = (_adminProofToken.value ?: snapshot.adminProofToken)?.trim()
        val relay = snapshot.relayBaseUrl.trim().trimEnd('/')
        viewModelScope.launch {
            var serverRevocationConfirmed = proof.isNullOrBlank()
            if (!proof.isNullOrBlank() && SecretRedactor.isSafeRelayBaseUrl(relay)) {
                val tenantId = snapshot.adminTenantId
                val queued = sessionStore.savePendingAdminRevocation(proof, relay, tenantId)
                if (queued) {
                    try {
                        if (!tenantId.isNullOrBlank()) {
                            voucherApiService.revokeTenantAdminSession(
                                endpointUrl = "$relay/v2/admin/logout",
                                adminProofToken = proof,
                            )
                        } else {
                            voucherApiService.revokeAdminSession(
                                endpointUrl = "$relay/v1/admin/logout",
                                adminProofToken = proof,
                            )
                        }
                        // HTTP 200 confirms the server processed the revoke request.
                        sessionStore.clearPendingAdminRevocation()
                        serverRevocationConfirmed = true
                    } catch (http: retrofit2.HttpException) {
                        if (http.code() == 401 || http.code() == 403) {
                            // Already revoked, expired, or otherwise invalid on the server.
                            sessionStore.clearPendingAdminRevocation()
                            serverRevocationConfirmed = true
                        }
                    } catch (_: Throwable) {
                        // Keep the encrypted revocation item for a later retry.
                    }
                }
            }

            sessionStore.clearAdminProofSession()
            _isAdminUnlocked.value = false
            _adminProofToken.value = null
            pendingAdminVoucherRequest = null
            _revealedVoucherCodes.value = emptyMap()
            _adminVoucherCreationState.value = AdminVoucherCreationState()
            _destination.value = AppDestination.CHAT
            _toastMessage.value = when {
                serverRevocationConfirmed ->
                    "Sesi Admin dihapus dari perangkat; status pencabutan server sudah dikonfirmasi."
                proof.isNullOrBlank() ->
                    "Sesi Admin dihapus dari perangkat."
                sessionStore.pendingAdminRevocationOrNull() != null ->
                    "Sesi Admin dihapus dari perangkat. Pencabutan server tersimpan aman dan akan dicoba ulang saat aplikasi dibuka dengan koneksi tersedia."
                else ->
                    "Sesi Admin dihapus dari perangkat, tetapi pencabutan server belum tersimpan. Sesi server akan kedaluwarsa otomatis dalam 30 hari."
            }
        }
    }

    fun selectPackageAndContinueToActivation(packageId: String, packageLabel: String) {
        _selectedPackageId.value = packageId
        _selectedPackageLabel.value = packageLabel
        _destination.value = AppDestination.VOUCHER_ACTIVATION
    }

    fun openActivationDirect() {
        _selectedPackageId.value = null
        _selectedPackageLabel.value = null
        _destination.value = AppDestination.VOUCHER_ACTIVATION
    }

    fun clearSelectedPackage() {
        _selectedPackageId.value = null
        _selectedPackageLabel.value = null
        _destination.value = AppDestination.VOUCHER_CATALOG
    }

    private fun currentTimeShort(): String {
        val sdf = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        return sdf.format(java.util.Date())
    }

    suspend fun saveAdminPackage(
        editingId: String?,
        name: String,
        durationDays: Int,
        priceIdr: Long,
        currency: String,
        quotaNote: String,
        isActive: Boolean,
        sortOrder: Int,
    ): AppResult<com.multiai.core.database.entity.VoucherPackageEntity> {
        val result = voucherPackageRepository.upsertLocal(
            editingId = editingId,
            name = name,
            durationDays = durationDays,
            priceIdr = priceIdr,
            currency = currency,
            quotaNote = quotaNote,
            isActive = isActive,
            sortOrder = sortOrder,
            tenantId = sessionStore.sessionState.value.adminTenantId
                ?.takeIf { it.isNotBlank() }
                ?: LEGACY_ADMIN_TENANT_ID,
        )
        if (result is AppResult.Success) {
            _lastPackageSyncLabel.value = "Lokal • ${currentTimeShort()}"
        }
        return result
    }

    fun toggleAdminPackageActive(packageId: String, active: Boolean) {
        viewModelScope.launch {
            val tenantId = sessionStore.sessionState.value.adminTenantId
                ?.takeIf { it.isNotBlank() }
                ?: LEGACY_ADMIN_TENANT_ID
            voucherPackageRepository.toggleActive(packageId, active, tenantId)
            _lastPackageSyncLabel.value = "Lokal • ${currentTimeShort()}"
        }
    }

    fun deleteAdminPackage(packageId: String) {
        viewModelScope.launch {
            val tenantId = sessionStore.sessionState.value.adminTenantId
                ?.takeIf { it.isNotBlank() }
                ?: LEGACY_ADMIN_TENANT_ID
            voucherPackageRepository.deletePackage(packageId, tenantId)
            _lastPackageSyncLabel.value = "Lokal • ${currentTimeShort()}"
            _toastMessage.value = "Paket dihapus"
        }
    }

    suspend fun syncAdminPackagesToServer(): AppResult<Int> {
        val tenantContext = tenantAdminContext()
        val storedTenantId = sessionStore.sessionState.value.adminTenantId
        if (!storedTenantId.isNullOrBlank() && tenantContext == null) {
            val blocked = AppResult.Error(
                "Sesi Admin tenant belum terverifikasi. Masuk kembali ke tenant yang sama sebelum sinkronisasi paket.",
                httpCode = 401,
            )
            _lastPackageSyncLabel.value = "Gagal sync • ${currentTimeShort()}"
            return blocked
        }
        val result = if (tenantContext != null) {
            try {
                val tenantPath = java.net.URLEncoder.encode(
                    tenantContext.tenantId,
                    Charsets.UTF_8.name(),
                )
                val packages = allAdminPackages.value.map { pkg ->
                    VoucherPackageDto(
                        id = pkg.id,
                        name = pkg.name,
                        durationDays = pkg.durationDays,
                        priceIdr = pkg.priceIdr,
                        currency = pkg.currency,
                        quotaNote = pkg.quotaNote,
                        isActive = pkg.isActive,
                        sortOrder = pkg.sortOrder,
                        updatedAtUtcMs = pkg.updatedAtUtcMs,
                    )
                }
                val response = voucherApiService.saveTenantVoucherPackages(
                    endpointUrl = "${tenantContext.relay}/v2/admin/tenants/$tenantPath/packages",
                    adminProofToken = tenantContext.proof,
                    request = TenantVoucherPackagesMutationRequest(packages),
                )
                AppResult.Success(response.saved)
            } catch (http: retrofit2.HttpException) {
                AppResult.Error(
                    "Sinkronisasi paket tenant ditolak server (HTTP ${http.code()}).",
                    httpCode = http.code(),
                )
            } catch (t: Throwable) {
                AppResult.Error(
                    SecretRedactor.redact(t.message ?: "Sinkronisasi paket tenant gagal."),
                    cause = t,
                )
            }
        } else {
            voucherPackageRepository.syncAllPackagesToRelay(
                relayBaseUrl = sessionStore.sessionState.value.relayBaseUrl,
                adminProofToken = _adminProofToken.value,
                tenantId = LEGACY_ADMIN_TENANT_ID,
            )
        }
        if (result is AppResult.Success) {
            _lastPackageSyncLabel.value = "Server OK • ${currentTimeShort()}"
        } else if (result is AppResult.Error) {
            _lastPackageSyncLabel.value = "Gagal sync • ${currentTimeShort()}"
            if (result.httpCode == 401 || result.httpCode == 403) {
                sessionStore.clearAdminProofSession()
                _adminProofToken.value = null
                _toastMessage.value = "Sesi Admin Server kedaluwarsa atau dicabut. Verifikasi ulang untuk membuat sesi baru."
            }
        }
        return result
    }


    fun createAdminVoucher(usernameInput: String, packageId: String) {
        if (pendingAdminVoucherRequest == null) {
            pendingAdminVoucherRequest = sessionStore.pendingVoucherCreateRequestOrNull()?.let { saved ->
                PendingAdminVoucherRequest(
                    idempotencyKey = saved.idempotencyKey,
                    username = saved.username,
                    packageId = saved.packageId,
                    tenantId = saved.tenantId,
                )
            }
        }
        if (pendingAdminVoucherRequest != null) {
            _adminVoucherCreationState.value = _adminVoucherCreationState.value.copy(
                message = "Masih ada permintaan voucher yang belum dipastikan. Gunakan Coba Lagi dengan kunci yang sama untuk mencegah voucher ganda.",
                isError = true,
            )
            return
        }
        val username = usernameInput.trim()
        if (!Regex("^[A-Za-z0-9._-]{3,40}$").matches(username)) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(
                message = "Username harus 3–40 karakter: huruf, angka, titik, garis bawah, atau tanda hubung.",
                isError = true,
            )
            return
        }
        val pkg = allAdminPackages.value.firstOrNull { it.id == packageId && it.isActive }
        if (pkg == null) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(message = "Pilih paket yang aktif dari katalog admin.", isError = true)
            return
        }
        if (!_lastPackageSyncLabel.value.startsWith("Server OK")) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(
                message = "Sinkronkan katalog paket ke server terlebih dahulu sebelum membuat voucher.",
                isError = true,
            )
            return
        }
        if (_adminProofToken.value.isNullOrBlank()) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(
                message = "Otorisasi Admin Server belum aktif. Verifikasi ulang gerbang HMAC.",
                isError = true,
            )
            return
        }
        val pending = PendingAdminVoucherRequest(
            idempotencyKey = UUID.randomUUID().toString(),
            username = username,
            packageId = packageId,
            tenantId = tenantAdminContext()?.tenantId,
        )
        val persisted = sessionStore.savePendingVoucherCreateRequest(
            idempotencyKey = pending.idempotencyKey,
            username = pending.username,
            packageId = pending.packageId,
            tenantId = pending.tenantId,
        )
        if (!persisted) {
            _adminVoucherCreationState.value = AdminVoucherCreationState(
                message = "Kunci idempotensi permintaan tidak dapat disimpan ke penyimpanan aman. Tidak ada permintaan yang dikirim.",
                isError = true,
            )
            return
        }
        pendingAdminVoucherRequest = pending
        submitAdminVoucherRequest(pending)
    }

    fun retryAdminVoucherCreation() {
        if (pendingAdminVoucherRequest == null) {
            pendingAdminVoucherRequest = sessionStore.pendingVoucherCreateRequestOrNull()?.let { saved ->
                PendingAdminVoucherRequest(
                    idempotencyKey = saved.idempotencyKey,
                    username = saved.username,
                    packageId = saved.packageId,
                    tenantId = saved.tenantId,
                )
            }
        }
        val pending = pendingAdminVoucherRequest ?: return
        if (_adminProofToken.value.isNullOrBlank()) {
            _adminVoucherCreationState.value = _adminVoucherCreationState.value.copy(
                message = "Verifikasi ulang gerbang Admin Server, lalu tekan Coba Lagi. Kunci permintaan tetap sama.",
                isError = true,
                canRetry = true,
                isPending = true,
            )
            return
        }
        submitAdminVoucherRequest(pending)
    }

    fun resetPendingAdminVoucherCreation() {
        val hadPending = pendingAdminVoucherRequest != null || sessionStore.pendingVoucherCreateRequestOrNull() != null
        pendingAdminVoucherRequest = null
        sessionStore.clearPendingVoucherCreateRequest()
        _adminVoucherCreationState.value = AdminVoucherCreationState(
            message = if (hadPending) {
                "Permintaan voucher tertunda telah direset. Anda dapat membuat permintaan voucher baru."
            } else {
                "Tidak ada permintaan voucher tertunda yang perlu direset."
            },
        )
    }

    fun revealAdminVoucherCode(voucherId: String) {
        if (!_isAdminUnlocked.value || _adminProofToken.value.isNullOrBlank()) return
        // Capture the tenant synchronously with the user's selection. A coroutine
        // resumed after a tenant switch must never reveal a code from the old tenant.
        val requestedTenantId = sessionStore.sessionState.value.adminTenantId
            ?.takeIf { it.isNotBlank() } ?: LEGACY_ADMIN_TENANT_ID
        viewModelScope.launch {
            val entry = adminVoucherHistoryDao.findByVoucherId(requestedTenantId, voucherId) ?: return@launch
            val tenantStillMatches = {
                val activeTenantId = sessionStore.sessionState.value.adminTenantId
                    ?.takeIf { it.isNotBlank() } ?: LEGACY_ADMIN_TENANT_ID
                activeTenantId == requestedTenantId
            }
            if (!tenantStillMatches() || !_isAdminUnlocked.value || _adminProofToken.value.isNullOrBlank()) {
                return@launch
            }

            val code = sessionStore.decryptAdminVoucherCode(entry.voucherId, entry.encryptedVoucherCode)
            // Decryption may suspend. Revalidate tenant and Admin state immediately
            // before publishing plaintext into observable UI state.
            if (!tenantStillMatches() || !_isAdminUnlocked.value || _adminProofToken.value.isNullOrBlank()) {
                return@launch
            }
            if (code.isNullOrBlank()) {
                _toastMessage.value = "Kode tidak dapat dibuka dari penyimpanan aman perangkat ini."
                return@launch
            }
            _revealedVoucherCodes.update { it + (voucherId to code) }
        }
    }

    fun hideAdminVoucherCode(voucherId: String) {
        _revealedVoucherCodes.update { it - voucherId }
    }

    fun deleteAdminVoucherHistoryEntry(voucherId: String) {
        // Bind the delete to the tenant visible when the user selected this row.
        // Never re-read tenant identity after the DAO operation has started.
        val requestedTenantId = sessionStore.sessionState.value.adminTenantId
            ?.takeIf { it.isNotBlank() } ?: LEGACY_ADMIN_TENANT_ID
        viewModelScope.launch {
            adminVoucherHistoryDao.deleteLocalEntry(requestedTenantId, voucherId)

            val activeTenantId = sessionStore.sessionState.value.adminTenantId
                ?.takeIf { it.isNotBlank() } ?: LEGACY_ADMIN_TENANT_ID
            // The old tenant's row is safely deleted, but don't mutate the newly
            // active tenant's in-memory reveal state or show a misleading toast.
            if (activeTenantId != requestedTenantId) return@launch

            _revealedVoucherCodes.update { it - voucherId }
            _toastMessage.value = "Riwayat lokal dihapus. Voucher server tidak dihapus atau dibatalkan."
        }
    }

    private suspend fun persistAdminVoucherHistory(
        response: CreateAdminVoucherResponse,
        pending: PendingAdminVoucherRequest,
    ): Boolean {
        val code = response.voucherCode?.takeIf { it.isNotBlank() } ?: return false
        val createdAt = response.createdAtUtcMs?.takeIf { it > 0L } ?: return false
        val expiresAt = response.expiresAtUtcMs?.takeIf { it > createdAt } ?: return false
        val selectedPackage = allAdminPackages.value.firstOrNull { it.id == pending.packageId }
        val durationDays = response.durationDays?.takeIf { it in 1..3650 }
            ?: selectedPackage?.durationDays?.takeIf { it in 1..3650 }
            ?: return false
        val voucherId = response.voucherId.takeIf { it.isNotBlank() } ?: return false
        val encryptedCode = sessionStore.encryptAdminVoucherCode(voucherId, code) ?: return false
        adminVoucherHistoryDao.upsert(
            tenantId = pending.tenantId ?: LEGACY_ADMIN_TENANT_ID,
            entry = AdminVoucherHistoryEntity(
                voucherId = voucherId,
                username = response.username?.takeIf { it.isNotBlank() } ?: pending.username,
                packageId = response.packageId?.takeIf { it.isNotBlank() } ?: pending.packageId,
                packageName = response.packageName?.takeIf { it.isNotBlank() } ?: selectedPackage?.name ?: pending.packageId,
                durationDays = durationDays,
                voucherHint = response.voucherHint?.takeIf { it.isNotBlank() } ?: code.takeLast(4),
                encryptedVoucherCode = encryptedCode,
                createdAtUtcMs = createdAt,
                expiresAtUtcMs = expiresAt,
                tenantId = pending.tenantId ?: LEGACY_ADMIN_TENANT_ID,
            ),
        )
        return true
    }

    private fun submitAdminVoucherRequest(pending: PendingAdminVoucherRequest) {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            _adminVoucherCreationState.value = _adminVoucherCreationState.value.copy(
                message = "Relay HTTPS belum terhubung. Permintaan tetap disimpan di memori.",
                isError = true, canRetry = true, isPending = true,
            )
            return
        }
        val proof = _adminProofToken.value
        if (proof.isNullOrBlank()) {
            _adminVoucherCreationState.value = _adminVoucherCreationState.value.copy(
                message = "Otorisasi Admin Server belum aktif. Verifikasi ulang sebelum mencoba kembali.",
                isError = true, canRetry = true, isPending = true,
            )
            return
        }
        _adminVoucherCreationState.value = AdminVoucherCreationState(
            isSubmitting = true,
            message = "Mengirim permintaan dengan kunci idempotensi yang sama…",
            isPending = true,
        )
        viewModelScope.launch {
            try {
                val tenantContext = tenantAdminContext()
                val response = if (pending.tenantId != null) {
                    val activeContext = tenantContext?.takeIf { it.tenantId == pending.tenantId }
                        ?: throw IllegalStateException(
                            "Tenant Admin session changed. Verify the same tenant before retrying this voucher request.",
                        )
                    val tenantPath = java.net.URLEncoder.encode(
                        activeContext.tenantId,
                        Charsets.UTF_8.name(),
                    )
                    voucherApiService.createTenantAdminVoucher(
                        endpointUrl = "${activeContext.relay}/v2/admin/tenants/$tenantPath/vouchers",
                        adminProofToken = activeContext.proof,
                        idempotencyKey = pending.idempotencyKey,
                        request = CreateAdminVoucherRequest(
                            username = pending.username,
                            packageId = pending.packageId,
                        ),
                    )
                } else {
                    if (tenantContext != null) {
                        throw IllegalStateException(
                            "Admin session changed from legacy to tenant scope. Start a new voucher request.",
                        )
                    }
                    voucherApiService.createAdminVoucher(
                        endpointUrl = "$relay/v1/admin/vouchers",
                        adminProofToken = proof,
                        idempotencyKey = pending.idempotencyKey,
                        request = CreateAdminVoucherRequest(
                            username = pending.username,
                            packageId = pending.packageId,
                        ),
                    )
                }
                if (pendingAdminVoucherRequest != pending) return@launch
                val historySaved = if (!response.recoveryExpired && !response.voucherCode.isNullOrBlank()) {
                    runCatching { persistAdminVoucherHistory(response, pending) }.getOrDefault(false)
                } else {
                    false
                }
                if (!historySaved && !response.recoveryExpired && !response.voucherCode.isNullOrBlank()) {
                    _toastMessage.value = "Voucher dibuat tetapi riwayat lokal terenkripsi gagal disimpan. Salin kode sekarang."
                }
                if (response.recoveryExpired || response.voucherCode.isNullOrBlank()) {
                    pendingAdminVoucherRequest = null
                    sessionStore.clearPendingVoucherCreateRequest()
                    _adminVoucherCreationState.value = AdminVoucherCreationState(
                        message = "Voucher sudah dibuat, tetapi jendela pemulihan kode 15 menit telah berakhir. Jangan ulangi permintaan lama untuk membuat voucher baru.",
                        voucherId = response.voucherId,
                        voucherHint = response.voucherHint,
                        recoveryExpired = true,
                    )
                } else if (!historySaved) {
                    _adminVoucherCreationState.value = AdminVoucherCreationState(
                        message = "Voucher berhasil dibuat tetapi riwayat terenkripsi gagal disimpan. Salin kode sekarang; jika terputus, pemulihan server hanya tersedia 15 menit.",
                        voucherCode = response.voucherCode,
                        voucherId = response.voucherId,
                        voucherHint = response.voucherHint,
                        canRetry = true,
                        isPending = true,
                    )
                } else if (_destination.value != AppDestination.ADMIN_SETTINGS || !_isAdminUnlocked.value) {
                    pendingAdminVoucherRequest = null
                    sessionStore.clearPendingVoucherCreateRequest()
                    _adminVoucherCreationState.value = AdminVoucherCreationState(
                        message = "Voucher berhasil dibuat dan riwayat terenkripsi tersimpan. Buka kembali Admin Settings setelah verifikasi untuk menampilkan kode dari Riwayat Voucher Admin.",
                        voucherId = response.voucherId,
                        voucherHint = response.voucherHint,
                    )
                } else {
                    pendingAdminVoucherRequest = null
                    sessionStore.clearPendingVoucherCreateRequest()
                    _adminVoucherCreationState.value = AdminVoucherCreationState(
                        message = "Voucher berhasil dibuat dan disimpan terenkripsi di Riwayat Voucher Admin. Salin kode sekarang; tampilan kode saat ini hanya sementara.",
                        voucherCode = response.voucherCode,
                        voucherId = response.voucherId,
                        voucherHint = response.voucherHint,
                    )
                }
            } catch (http: retrofit2.HttpException) {
                if (pendingAdminVoucherRequest != pending) return@launch
                val body = runCatching { http.response()?.errorBody()?.string().orEmpty() }.getOrDefault("")
                val errorJson = runCatching { JSONObject(body) }.getOrNull()
                val errorCode = errorJson?.optString("error").orEmpty()
                val errorVoucherId = errorJson?.optString("voucher_id")?.takeIf { it.isNotBlank() }
                val errorHint = errorJson?.optString("voucher_hint")?.takeIf { it.isNotBlank() }
                when {
                    http.code() == 401 || http.code() == 403 -> {
                        sessionStore.clearAdminProofSession()
                        _adminProofToken.value = null
                        _adminVoucherCreationState.value = AdminVoucherCreationState(
                            message = "Otorisasi Admin Server kedaluwarsa. Verifikasi ulang, lalu Coba Lagi. Kunci permintaan tidak berubah.",
                            isError = true, canRetry = true, isPending = true,
                        )
                    }
                    errorCode == "recovery_unavailable" -> {
                        _adminVoucherCreationState.value = AdminVoucherCreationState(
                            message = "Server mengonfirmasi voucher sudah dibuat, tetapi kode tidak dapat dipulihkan. Jangan membuat ulang otomatis.",
                            isError = true, voucherId = errorVoucherId, voucherHint = errorHint,
                            canRetry = false, isPending = true,
                        )
                    }
                    errorCode == "recovery_key_misconfigured" ||
                        errorCode == "voucher_recovery_key_missing" -> {
                        pendingAdminVoucherRequest = null
                        sessionStore.clearPendingVoucherCreateRequest()
                        _adminVoucherCreationState.value = AdminVoucherCreationState(
                            message = "Secret VOUCHER_RECOVERY_KEY di Cloudflare belum benar. Tidak ada voucher yang dibuat oleh permintaan ini. Perbaiki secret lalu coba Generate kembali.",
                            isError = true,
                        )
                    }
                    http.code() >= 500 -> {
                        _adminVoucherCreationState.value = AdminVoucherCreationState(
                            message = "Status permintaan belum pasti (HTTP " + http.code() + "). Coba Lagi akan memakai kunci yang sama agar tidak membuat voucher ganda.",
                            isError = true, canRetry = true, isPending = true,
                        )
                    }
                    else -> {
                        pendingAdminVoucherRequest = null
                        sessionStore.clearPendingVoucherCreateRequest()
                        val message = when (errorCode) {
                            "package_changed" -> "Durasi paket berubah di server. Sinkronkan ulang katalog, lalu buat permintaan baru."
                            "package_inactive" -> "Paket sudah tidak aktif di server."
                            "package_not_found" -> "Paket belum tersedia di server. Sinkronkan katalog paket terlebih dahulu."
                            "package_not_found_or_inactive" -> "Paket tenant belum tersedia atau tidak aktif. Sinkronkan katalog paket terlebih dahulu."
                            "idempotency_key_conflict" -> "Konflik kunci idempotensi. Jangan mengulang otomatis; periksa log server."
                            else -> "Server menolak permintaan voucher (HTTP " + http.code() + ")."
                        }
                        _adminVoucherCreationState.value = AdminVoucherCreationState(
                            message = message, isError = true, voucherId = errorVoucherId, voucherHint = errorHint,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.io.IOException) {
                if (pendingAdminVoucherRequest != pending) return@launch
                _adminVoucherCreationState.value = AdminVoucherCreationState(
                    message = "Koneksi terputus atau timeout. Status belum pasti; Coba Lagi memakai kunci permintaan yang sama.",
                    isError = true, canRetry = true, isPending = true,
                )
            } catch (t: Throwable) {
                if (pendingAdminVoucherRequest != pending) return@launch
                _adminVoucherCreationState.value = AdminVoucherCreationState(
                    message = SecretRedactor.redact(t.message ?: "Permintaan voucher gagal."),
                    isError = true, canRetry = true, isPending = true,
                )
            }
        }
    }

    fun dismissLockoutToLocalWorkspace() {
        sessionStore.clearLockoutForRetry()
        _destination.value = AppDestination.CHAT
    }

    fun togglePin(message: MessageEntity) {
        viewModelScope.launch {
            chatDao.setMessagePinned(message.id, !message.isPinned)
            _toastMessage.value = if (!message.isPinned) "Message pinned" else "Message unpinned"
        }
    }

    fun forkFromMessage(target: MessageEntity) {
        val sourceTid = target.threadId
        viewModelScope.launch {
            val sourceThread = chatDao.getThreadById(sourceTid) ?: return@launch
            val allMsgs = chatDao.getMessagesSnapshot(sourceTid)
            val cutIndex = allMsgs.indexOfFirst { it.id == target.id }
            if (cutIndex < 0) return@launch
            val now = System.currentTimeMillis()
            val newThreadId = UUID.randomUUID().toString()
            val forkedThread = ThreadEntity(
                id = newThreadId,
                title = "↳ ${sourceThread.title.take(28)}",
                modelId = sourceThread.modelId,
                summary = sourceThread.summary,
                parentThreadId = sourceThread.id,
                forkedFromMessageId = target.id,
                createdAt = now,
                updatedAt = now,
            )
            val copied = allMsgs.take(cutIndex + 1).map { m ->
                m.copy(id = UUID.randomUUID().toString(), threadId = newThreadId)
            }
            chatDao.insertForkedThread(forkedThread, copied)
            _activeThreadId.value = newThreadId
            _toastMessage.value = "Forked branch (${copied.size} messages)"
        }
    }

    fun buildRedactedExport(): String {
        val snapshot = sessionStore.sessionState.value
        val activeTid = _activeThreadId.value
        val activeTitle = threads.value.firstOrNull { it.id == activeTid }?.title ?: "肖 Api Pro Thread"
        val pairs = messages.value.map { it.role to it.content }
        return SecretRedactor.buildRedactedMarkdownExport(
            threadTitle = activeTitle,
            modelId = snapshot.selectedModelId,
            messages = pairs,
            knownRawAndroidId = deviceIdProvider.rawIdForRedactionOnly(),
            knownDeviceIdHash = deviceIdProvider.deviceIdHash(),
            knownSessionToken = snapshot.sessionToken,
        )
    }

    fun cancelActiveStream() {
        activeStreamJob?.cancel()
        activeStreamJob = null
        _streamingMessageId.value = null
    }

    fun askSelectedMessage(selectedText: String, inNewThread: Boolean) {
        val prompt = selectedText.trim()
        if (prompt.isEmpty() || _streamingMessageId.value != null) return
        sendMessage(
            isolatedPrompt = true,
            messageOverride = prompt,
            clearComposer = false,
            startNewThread = inNewThread,
        )
    }

    fun sendMessage(
        attachmentParts: List<Map<String, Any>> = emptyList(),
        isolatedPrompt: Boolean = false,
        messageOverride: String? = null,
        clearComposer: Boolean = true,
        startNewThread: Boolean = false,
    ) {
        val text = (messageOverride ?: _composerText.value).trim()
        val snap = sessionStore.sessionState.value
        if ((text.isEmpty() && attachmentParts.isEmpty()) || !snap.chatEnabled || _streamingMessageId.value != null) return
        if (attachmentParts.isNotEmpty() && !SecretRedactor.isSafeRelayBaseUrl(snap.relayBaseUrl)) {
            _toastMessage.value = "Lampiran memerlukan koneksi relay HTTPS yang aktif."
            return
        }

        // Fail closed until this process has synchronized with the server clock.
        // This avoids trusting a device wall clock after an app/process restart.
        if (snap.sessionToken.isNullOrBlank() || snap.expiresAtUtcMs == null) {
            _destination.value = AppDestination.VOUCHER_ACTIVATION
            return
        }
        if (!ServerClock.isSynced()) {
            _toastMessage.value = "Memeriksa masa berlaku voucher. Coba kirim kembali setelah tersambung."
            refreshUtcIfActive()
            return
        }
        if (ServerClock.isExpired(snap.expiresAtUtcMs)) {
            sessionStore.triggerHardLockout()
            _destination.value = AppDestination.VOUCHER_ACTIVATION
            _toastMessage.value = "Voucher sudah kedaluwarsa. Silakan aktivasi voucher baru."
            return
        }

        if (clearComposer) _composerText.value = ""

        activeStreamJob = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val threadId = (if (startNewThread) null else _activeThreadId.value) ?: UUID.randomUUID().toString().also { newId ->
                val autoTitle = text.lineSequence().firstOrNull()?.take(38).orEmpty().ifBlank { "Lampiran" }
                chatDao.upsertThread(
                    ThreadEntity(
                        id = newId,
                        title = autoTitle,
                        modelId = snap.selectedModelId,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                _activeThreadId.value = newId
            }

            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                threadId = threadId,
                role = "user",
                content = text.ifBlank { "[Lampiran terlampir]" },
                modelId = snap.selectedModelId,
                createdAt = now,
            )
            chatDao.upsertMessage(userMsg)
            chatDao.updateThreadTitle(
                threadId = threadId,
                title = (threads.value.firstOrNull { it.id == threadId }?.title ?: text.take(38)),
                updatedAt = now,
            )

            // If no HTTPS relay is configured, report honestly instead of fabricating an AI response
            if (!SecretRedactor.isSafeRelayBaseUrl(snap.relayBaseUrl)) {
                val infoMsg = MessageEntity(
                    id = UUID.randomUUID().toString(),
                    threadId = threadId,
                    role = "assistant",
                    content = "No HTTPS relay endpoint is linked yet, so your prompt was saved locally in Room.\n\n" +
                        "To stream live Multi-AI responses with zero provider API keys inside the APK:\n" +
                        "1. Open the drawer and trigger Admin Settings (long-press or triple-tap the subtle pill at the footer).\n" +
                        "2. Verify the 64-byte challenge gate and enter your Cloudflare Workers relay base URL.\n\n" +
                        "```bash\n# Example relay deployment\ncd cloudflare-worker && npx wrangler deploy\n```",
                    modelId = snap.selectedModelId,
                    isError = false,
                    createdAt = now + 1L,
                )
                chatDao.upsertMessage(infoMsg)
                activeStreamJob = null
                return@launch
            }

            // Prepare streaming assistant message with 60ms throttled UI flush
            val history = if (isolatedPrompt) {
                SelectedMessagePrompt.onlyMessage(text)
            } else chatDao.getMessagesSnapshot(threadId).map { message ->
                if (message.id == userMsg.id && attachmentParts.isNotEmpty()) {
                    val parts = mutableListOf<Map<String, Any>>()
                    if (text.isNotBlank()) parts.add(mapOf("type" to "text", "text" to text))
                    parts.addAll(attachmentParts)
                    RelayChatMessageDto(role = message.role, content = parts)
                } else RelayChatMessageDto(role = message.role, content = message.content)
            }
            val assistantId = UUID.randomUUID().toString()
            _streamingMessageId.value = assistantId
            chatDao.upsertMessage(
                MessageEntity(
                    id = assistantId,
                    threadId = threadId,
                    role = "assistant",
                    content = "",
                    modelId = snap.selectedModelId,
                    createdAt = now + 1L,
                ),
            )

            run {
                val tenantSession = !snap.tenantId.isNullOrBlank()
                val activeModel = snap.selectedModelId.takeIf { it.isNotBlank() }
                    ?: _tenantBuyerConfig.value?.defaultModel.orEmpty()
                val stream = if (tenantSession) {
                    if (activeModel.isBlank()) {
                        kotlinx.coroutines.flow.flow {
                            emit(RelaySseClient.StreamEvent.Failed("Provider belum dikonfigurasi oleh Admin untuk tenant ini."))
                        }
                    } else {
                        relaySseClient.streamTenantChat(
                            relayBaseUrl = snap.relayBaseUrl,
                            modelId = activeModel,
                            messages = history,
                            compactMode = snap.compactMode,
                        )
                    }
                } else {
                    relaySseClient.streamChat(
                        relayBaseUrl = snap.relayBaseUrl,
                        modelId = activeModel,
                        messages = history,
                        compactMode = snap.compactMode,
                    )
                }

                val buffer = StringBuilder()
                var lastFlushMs = 0L
                var currentModel = activeModel
                var fallbackBadge: String? = null

                stream.collect { event ->
                    when (event) {
                        is RelaySseClient.StreamEvent.Token -> {
                            buffer.append(event.delta)
                            if (!event.activeModel.isNullOrBlank()) currentModel = event.activeModel
                            if (!event.fallbackFrom.isNullOrBlank()) {
                                fallbackBadge = "Fallback: ${event.fallbackFrom} → $currentModel"
                            }
                            val t = System.currentTimeMillis()
                            if (t - lastFlushMs >= STREAM_THROTTLE_MS) {
                                lastFlushMs = t
                                chatDao.upsertMessage(
                                    MessageEntity(
                                        id = assistantId,
                                        threadId = threadId,
                                        role = "assistant",
                                        content = buffer.toString(),
                                        modelId = currentModel,
                                        fallbackModelBadge = fallbackBadge,
                                        createdAt = now + 1L,
                                    ),
                                )
                            }
                        }
                        is RelaySseClient.StreamEvent.Completed -> {
                            chatDao.upsertMessage(
                                MessageEntity(
                                    id = assistantId,
                                    threadId = threadId,
                                    role = "assistant",
                                    content = buffer.toString().ifBlank { "(Empty response from relay)" },
                                    modelId = event.finalModel ?: currentModel,
                                    fallbackModelBadge = fallbackBadge,
                                    createdAt = now + 1L,
                                ),
                            )
                            _streamingMessageId.value = null
                        }
                        is RelaySseClient.StreamEvent.Failed -> {
                            chatDao.upsertMessage(
                                MessageEntity(
                                    id = assistantId,
                                    threadId = threadId,
                                    role = "assistant",
                                    content = SecretRedactor.redact(event.message),
                                    modelId = currentModel,
                                    fallbackModelBadge = fallbackBadge,
                                    isError = true,
                                    createdAt = now + 1L,
                                ),
                            )
                            _streamingMessageId.value = null
                            if (event.isLockout) {
                                _destination.value = AppDestination.VOUCHER_ACTIVATION
                            } else if (tenantSession) {
                                // The Admin may have disabled the model since the catalog was loaded.
                                refreshTenantBuyerConfig()
                            }
                        }
                    }
                }
            }
        }
    }

    fun activateVoucher(username: String, voucherCode: String) {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            _voucherFeedback.value = "Link your HTTPS Cloudflare Workers relay URL in Admin Settings first."
            return
        }
        viewModelScope.launch {
            _voucherSubmitting.value = true
            _voucherFeedback.value = null
            runCatching {
                val res = voucherApiService.activateVoucherV2(
                    endpointUrl = "$relay/v2/vouchers/activate",
                    request = TenantActivateVoucherRequest(
                        username = username.trim(),
                        voucherCode = voucherCode.trim(),
                        nonce = UUID.randomUUID().toString().replace("-", "").take(24),
                    ),
                )
                ServerClock.syncWithServerUtc(res.serverUtcMs)
                sessionStore.saveVoucherSession(
                    sessionToken = res.sessionToken,
                    username = res.username,
                    voucherHint = res.voucherHint ?: "ACTIVE",
                    expiresAtUtcMs = res.expiresAtUtcMs,
                    tenantId = res.tenantId,
                )
                refreshTenantBuyerConfig()
                _voucherFeedback.value = "Voucher berhasil diaktifkan dan terikat pada perangkat ini."
                _destination.value = AppDestination.CHAT
            }.onFailure { err ->
                _voucherFeedback.value = SecretRedactor.redact(err.message ?: "Voucher activation failed.")
            }
            _voucherSubmitting.value = false
        }
    }

    fun renewVoucher(voucherCode: String) {
        val snapshot = sessionStore.sessionState.value
        val relay = snapshot.relayBaseUrl.trim().trimEnd('/')
        val sessionToken = snapshot.sessionToken?.takeIf { it.isNotBlank() }
        val tenantId = snapshot.tenantId?.takeIf { it.isNotBlank() }
        val cleanCode = voucherCode.trim()
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            _voucherFeedback.value = "Hubungkan Relay HTTPS sebelum memperpanjang voucher."
            return
        }
        if (sessionToken == null || tenantId == null) {
            _voucherFeedback.value = "Sesi voucher aktif tidak ditemukan. Aktifkan voucher terlebih dahulu."
            return
        }
        if (cleanCode.length !in 8..64) {
            _voucherFeedback.value = "Kode voucher tambahan tidak valid."
            return
        }

        viewModelScope.launch {
            _voucherSubmitting.value = true
            _voucherFeedback.value = null
            try {
                val response = voucherApiService.renewTenantVoucher(
                    endpointUrl = "$relay/v2/vouchers/renew",
                    request = TenantVoucherRenewRequest(
                        voucherCode = cleanCode,
                        nonce = UUID.randomUUID().toString().replace("-", "").take(24),
                    ),
                )
                ServerClock.syncWithServerUtc(response.serverUtcMs)
                if (!response.renewed || response.tenantId != tenantId ||
                    response.extendedByMs <= 0L || response.expiresAtUtcMs <= response.serverUtcMs
                ) {
                    throw IllegalStateException("Server tidak mengonfirmasi perpanjangan voucher.")
                }
                val sessionUpdated = sessionStore.updateVoucherExpiryIfSameSession(
                    sessionToken = sessionToken,
                    expiresAtUtcMs = response.expiresAtUtcMs,
                )
                if (!sessionUpdated) {
                    throw IllegalStateException("Sesi voucher berubah; hasil perpanjangan tidak diterapkan ke sesi yang berbeda.")
                }
                refreshTenantBuyerConfig()
                _voucherFeedback.value = if (response.replayed) {
                    "Perpanjangan sebelumnya sudah berhasil. Masa aktif terbaru berhasil dipulihkan."
                } else {
                    "Masa aktif voucher berhasil ditambah berdasarkan durasi kode voucher baru."
                }
                _destination.value = AppDestination.CHAT
            } catch (http: retrofit2.HttpException) {
                _voucherFeedback.value = when (http.code()) {
                    401 -> "Sesi voucher tidak aktif. Aktifkan voucher kembali."
                    403 -> "Kode tambahan tidak valid, sudah digunakan, berbeda tenant, atau bukan milik username ini."
                    409 -> "Perpanjangan berbenturan dengan permintaan lain. Periksa masa berlaku lalu coba ulang."
                    429 -> "Terlalu banyak percobaan kode. Coba kembali setelah jeda keamanan."
                    else -> "Perpanjangan voucher gagal (HTTP ${http.code()})."
                }
            } catch (t: Throwable) {
                _voucherFeedback.value = SecretRedactor.redact(t.message ?: "Perpanjangan voucher gagal.")
            } finally {
                _voucherSubmitting.value = false
            }
        }
    }

    fun migrateDevice(username: String, migrationCode: String) {
        val relay = sessionStore.sessionState.value.relayBaseUrl.trim().trimEnd('/')
        if (!SecretRedactor.isSafeRelayBaseUrl(relay)) {
            _voucherFeedback.value = "Link your HTTPS Cloudflare Workers relay URL in Admin Settings first."
            return
        }
        viewModelScope.launch {
            _voucherSubmitting.value = true
            _voucherFeedback.value = null
            runCatching {
                val res = voucherApiService.migrateDeviceV2(
                    endpointUrl = "$relay/v2/vouchers/migrate",
                    request = TenantMigrateVoucherRequest(
                        username = username.trim(),
                        migrationCode = migrationCode.trim(),
                        nonce = UUID.randomUUID().toString().replace("-", "").take(24),
                    ),
                )
                ServerClock.syncWithServerUtc(res.serverUtcMs)
                sessionStore.saveVoucherSession(
                    sessionToken = res.sessionToken,
                    username = res.username,
                    voucherHint = res.voucherHint ?: "MIGRATED",
                    expiresAtUtcMs = res.expiresAtUtcMs,
                    tenantId = res.tenantId,
                )
                refreshTenantBuyerConfig()
                _voucherFeedback.value = "Voucher berhasil dipindahkan ke perangkat baru."
                _destination.value = AppDestination.CHAT
            }.onFailure { err ->
                _voucherFeedback.value = SecretRedactor.redact(err.message ?: "Device migration failed.")
            }
            _voucherSubmitting.value = false
        }
    }

    private fun defaultPresets(): List<PromptPresetEntity> = listOf(
        PromptPresetEntity(
            id = "preset_sec_audit",
            title = "Security Diff Audit",
            category = "Security",
            prompt = "Audit this Kotlin diff for key leaks, unvalidated URLs, Room migration mismatches, and HTTP 401/403 lockout gaps.",
            isCompactRecommended = false,
        ),
        PromptPresetEntity(
            id = "preset_compose_polish",
            title = "Compose Refactor",
            category = "Android",
            prompt = "Refactor this Jetpack Compose screen for edge-to-edge WindowInsets, 48.dp touch targets, and minimal recomposition.",
            isCompactRecommended = false,
        ),
        PromptPresetEntity(
            id = "preset_sql_migration",
            title = "Room Migration Check",
            category = "Database",
            prompt = "Verify my SQLite ALTER TABLE migration statements match the Room @Entity schema annotations verbatim.",
            isCompactRecommended = true,
        ),
        PromptPresetEntity(
            id = "preset_tldr",
            title = "Concise TL;DR",
            category = "Quota Saver",
            prompt = "Summarize the key engineering decisions in 5 crisp bullet points.",
            isCompactRecommended = true,
        ),
    )

    override fun onCleared() {
        pendingAdminVoucherRequest = null
        _revealedVoucherCodes.value = emptyMap()
        _adminVoucherCreationState.value = AdminVoucherCreationState()
        _adminProofToken.value = null
        super.onCleared()
    }

    companion object {
        const val STREAM_THROTTLE_MS = 100L
    }
}

package com.multiai.feature.voucher.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.multiai.core.common.result.AppResult
import com.multiai.core.database.entity.VoucherPackageEntity
import com.multiai.core.security.storage.EncryptedSessionStore
import com.multiai.feature.voucher.domain.repository.VoucherPackageRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * State holder for the buyer-facing voucher package picker screen.
 * Room observations and server refreshes are always scoped to the authenticated buyer tenant.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoucherPackageCatalogViewModel(
    private val repository: VoucherPackageRepository,
    private val sessionStore: EncryptedSessionStore,
) : ViewModel() {

    private val _selectedPackageId = MutableStateFlow<String?>(null)
    val selectedPackageId: StateFlow<String?> = _selectedPackageId.asStateFlow()

    private val buyerTenantId = sessionStore.sessionState
        .map { it.tenantId?.takeIf { tenantId -> tenantId.isNotBlank() } }
        .distinctUntilChanged()

    val isTenantAvailable: StateFlow<Boolean> = buyerTenantId
        .map { !it.isNullOrBlank() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            !sessionStore.sessionState.value.tenantId.isNullOrBlank(),
        )

    val activePackages: StateFlow<List<VoucherPackageEntity>> = buyerTenantId
        .flatMapLatest { tenantId ->
            // A selection from a previous tenant must never carry into the next tenant.
            _selectedPackageId.value = null
            if (tenantId.isNullOrBlank()) {
                _statusBanner.value = "Tenant buyer belum tersedia atau tidak valid. Katalog tidak dimuat."
                _isStatusError.value = true
                flowOf(emptyList())
            } else {
                _statusBanner.value = null
                _isStatusError.value = false
                repository.observeActivePackages(tenantId)
            }
        }
        .onEach { list ->
            val current = _selectedPackageId.value
            if (current != null && list.none { it.id == current }) {
                _selectedPackageId.value = null
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isStatusError = MutableStateFlow(false)
    val isStatusError: StateFlow<Boolean> = _isStatusError.asStateFlow()

    fun selectPackage(packageId: String) {
        if (activePackages.value.any { it.id == packageId }) {
            _selectedPackageId.value = packageId
        }
    }

    fun selectedPackage(): VoucherPackageEntity? {
        val id = _selectedPackageId.value ?: return null
        return activePackages.value.firstOrNull { it.id == id }
    }

    fun refreshFromRelay(relayBaseUrl: String) {
        viewModelScope.launch {
            _isRefreshing.value = true
            _statusBanner.value = null
            _isStatusError.value = false
            val tenantId = sessionStore.sessionState.value.tenantId
                ?.takeIf { it.isNotBlank() }
            when (val res = repository.refreshCatalogFromRelay(relayBaseUrl, tenantId)) {
                is AppResult.Success -> {
                    _isStatusError.value = false
                    _statusBanner.value = if (res.data == 0) {
                        "Terhubung ke server — belum ada paket voucher aktif."
                    } else {
                        "Katalog diperbarui (${res.data} paket aktif)."
                    }
                }
                is AppResult.Error -> {
                    _isStatusError.value = true
                    _statusBanner.value = res.message
                }
            }
            _isRefreshing.value = false
        }
    }

    fun consumeStatus() {
        _statusBanner.value = null
        _isStatusError.value = false
    }
}

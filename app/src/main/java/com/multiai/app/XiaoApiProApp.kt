package com.multiai.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.designsystem.theme.MultiAiTheme
import com.multiai.core.designsystem.theme.ThemePresetLoader
import com.multiai.feature.chat.presentation.AppDestination
import com.multiai.feature.chat.presentation.ChatViewModel
import com.multiai.feature.chat.ui.ChatScreen
import com.multiai.feature.settings.ui.NetworkTokenSection
import com.multiai.feature.settings.ui.SettingsLoginGateSheet
import com.multiai.feature.voucher.presentation.VoucherPackageCatalogViewModel
import com.multiai.feature.voucher.ui.ActivationScreen
import com.multiai.feature.voucher.ui.VoucherPackageCatalogScreen

@Composable
fun XiaoApiProApp(container: AppContainer) {
    val context = LocalContext.current
    val factory = remember(container) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return when {
                    modelClass.isAssignableFrom(ChatViewModel::class.java) -> ChatViewModel(
                        chatDao = container.database.chatDao(),
                        sessionStore = container.sessionStore,
                        deviceIdProvider = container.deviceIdProvider,
                        relaySseClient = container.relaySseClient,
                        voucherApiService = container.voucherApiService,
                        voucherPackageRepository = container.voucherPackageRepository,
                        adminVoucherHistoryDao = container.database.adminVoucherHistoryDao(),
                    ) as T
                    modelClass.isAssignableFrom(VoucherPackageCatalogViewModel::class.java) ->
                        VoucherPackageCatalogViewModel(container.voucherPackageRepository, container.sessionStore) as T
                    else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    }
    val vm: ChatViewModel = viewModel(factory = factory)
    val catalogVm: VoucherPackageCatalogViewModel = viewModel(factory = factory)

    val session by vm.sessionState.collectAsStateWithLifecycle()
    val threads by vm.threads.collectAsStateWithLifecycle()
    val activeThreadId by vm.activeThreadId.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val pinnedMessages by vm.pinnedMessages.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val composerText by vm.composerText.collectAsStateWithLifecycle()
    val streamingMessageId by vm.streamingMessageId.collectAsStateWithLifecycle()
    val destination by vm.destination.collectAsStateWithLifecycle()
    val voucherFeedback by vm.voucherFeedback.collectAsStateWithLifecycle()
    val voucherSubmitting by vm.voucherSubmitting.collectAsStateWithLifecycle()
    val toastMessage by vm.toastMessage.collectAsStateWithLifecycle()
    val adminProofToken by vm.adminProofToken.collectAsStateWithLifecycle()
    val isAdminUnlocked by vm.isAdminUnlocked.collectAsStateWithLifecycle()
    val allAdminPackages by vm.allAdminPackages.collectAsStateWithLifecycle()
    val selectedPackageId by vm.selectedPackageId.collectAsStateWithLifecycle()
    val selectedPackageLabel by vm.selectedPackageLabel.collectAsStateWithLifecycle()
    val lastPackageSyncLabel by vm.lastPackageSyncLabel.collectAsStateWithLifecycle()
    val adminVoucherCreationState by vm.adminVoucherCreationState.collectAsStateWithLifecycle()
    val adminVoucherHistory by vm.adminVoucherHistory.collectAsStateWithLifecycle()
    val revealedVoucherCodes by vm.revealedVoucherCodes.collectAsStateWithLifecycle()
    val tenantProviderAdminState by vm.tenantProviderAdminState.collectAsStateWithLifecycle()
    val tenantBuyerConfig by vm.tenantBuyerConfig.collectAsStateWithLifecycle()
    val adminManualPaymentConfig by vm.adminManualPaymentConfig.collectAsStateWithLifecycle()
    val buyerManualPaymentConfig by vm.buyerManualPaymentConfig.collectAsStateWithLifecycle()

    val catalogPackages by catalogVm.activePackages.collectAsStateWithLifecycle()
    val catalogSelectedId by catalogVm.selectedPackageId.collectAsStateWithLifecycle()
    val catalogRefreshing by catalogVm.isRefreshing.collectAsStateWithLifecycle()
    val catalogStatus by catalogVm.statusBanner.collectAsStateWithLifecycle()
    val catalogStatusError by catalogVm.isStatusError.collectAsStateWithLifecycle()
    val catalogTenantAvailable by catalogVm.isTenantAvailable.collectAsStateWithLifecycle()

    val shortFingerprint = remember(container) { container.deviceIdProvider.shortFingerprint() }
    var showAdminGateSheet by remember { mutableStateOf(false) }
    var pendingVoucherActivation by remember { mutableStateOf(false) }

    LaunchedEffect(session.adminTenantId, adminProofToken, destination) {
        if (destination == AppDestination.ADMIN_SETTINGS &&
            !session.adminTenantId.isNullOrBlank() && !adminProofToken.isNullOrBlank()
        ) {
            vm.refreshTenantProviderAdminSettings()
        }
    }

    // Listen for authenticated buyer-session rejection events
    LaunchedEffect(container.hardLockoutInterceptor) {
        container.hardLockoutInterceptor.lockoutEvents.collect {
            if (vm.destination.value == AppDestination.ADMIN_SETTINGS) {
                // Preserve the independent admin screen and any open HMAC challenge sheet.
                pendingVoucherActivation = true
            } else {
                vm.navigateTo(AppDestination.VOUCHER_ACTIVATION)
            }
        }
    }

    // Defer buyer activation navigation until Admin Settings is left. The buyer session
    // has already been invalidated; admin server-proof authorization remains independent.
    LaunchedEffect(destination, pendingVoucherActivation) {
        if (pendingVoucherActivation && destination != AppDestination.ADMIN_SETTINGS) {
            pendingVoucherActivation = false
            if (destination != AppDestination.VOUCHER_ACTIVATION) {
                vm.navigateTo(AppDestination.VOUCHER_ACTIVATION)
            }
        }
    }

    val activePreset = remember(session.selectedThemePresetId, context) {
        ThemePresetLoader.loadById(context, session.selectedThemePresetId)
    }

    MultiAiTheme(preset = activePreset) {
        when (destination) {
            AppDestination.CHAT -> {
                ChatScreen(
                    session = session,
                    shortFingerprint = shortFingerprint,
                    threads = threads,
                    activeThreadId = activeThreadId,
                    messages = messages,
                    pinnedMessages = pinnedMessages,
                    searchQuery = searchQuery,
                    composerText = composerText,
                    streamingMessageId = streamingMessageId,
                    toastMessage = toastMessage,
                    onToastConsumed = vm::clearToast,
                    onSearchChange = vm::onSearchQueryChange,
                    onComposerChange = vm::onComposerChange,
                    onSelectThread = vm::selectThread,
                    onNewThread = vm::startNewThread,
                    onDeleteThread = vm::deleteThread,
                    onSendMessage = { vm.sendMessage() },
                    onSendMessageWithAttachments = { parts -> vm.sendMessage(parts) },
                    onCancelStream = vm::cancelActiveStream,
                    onSelectModel = vm::selectModel,
                    onToggleCompactMode = vm::toggleCompactMode,
                    onTogglePin = vm::togglePin,
                    onForkFromMessage = vm::forkFromMessage,
                    onAskSelectedMessage = vm::askSelectedMessage,
                    onSelectThemePreset = vm::setThemePreset,
                    onBuildRedactedExport = vm::buildRedactedExport,
                    onOpenPackageCatalog = { vm.navigateTo(AppDestination.VOUCHER_CATALOG) },
                    onOpenVoucher = { vm.navigateTo(AppDestination.VOUCHER_ACTIVATION) },
                    onOpenAdminGate = {
                        if (isAdminUnlocked) {
                            vm.navigateTo(AppDestination.ADMIN_SETTINGS)
                        } else {
                            showAdminGateSheet = true
                        }
                    },
                    tenantModels = tenantBuyerConfig?.models.orEmpty(),
                )
            }

            AppDestination.VOUCHER_CATALOG -> {
                VoucherPackageCatalogScreen(
                    packages = catalogPackages,
                    selectedPackageId = catalogSelectedId,
                    isRefreshing = catalogRefreshing,
                    statusMessage = catalogStatus,
                    isStatusError = catalogStatusError,
                    relayLive = SecretRedactor.isSafeRelayBaseUrl(session.relayBaseUrl),
                    tenantAvailable = catalogTenantAvailable,
                    manualPaymentConfig = buyerManualPaymentConfig,
                    onSelectPackage = { catalogVm.selectPackage(it.id) },
                    onRefreshCatalog = { catalogVm.refreshFromRelay(session.relayBaseUrl) },
                    onPrepareWhatsAppOrder = vm::prepareWhatsAppOrder,
                    onContinueToActivation = vm::selectPackageAndContinueToActivation,
                    onOpenActivationDirect = vm::openActivationDirect,
                    onBack = { vm.navigateTo(AppDestination.CHAT) },
                )
            }

            AppDestination.VOUCHER_ACTIVATION -> {
                ActivationScreen(
                    session = session,
                    shortFingerprint = shortFingerprint,
                    isSubmitting = voucherSubmitting,
                    feedbackMessage = voucherFeedback,
                    selectedPackageId = selectedPackageId,
                    selectedPackageLabel = selectedPackageLabel,
                    onClearSelectedPackage = vm::clearSelectedPackage,
                    onActivate = vm::activateVoucher,
                    onRenew = vm::renewVoucher,
                    onMigrate = vm::migrateDevice,
                    onDismissLockoutRetry = vm::dismissLockoutToLocalWorkspace,
                    onBack = { vm.navigateTo(AppDestination.CHAT) },
                )
            }

            AppDestination.ADMIN_SETTINGS -> {
                NetworkTokenSection(
                    currentRelayBaseUrl = session.relayBaseUrl,
                    currentSellerWhatsApp = session.sellerWhatsAppNumber,
                    currentSellerStoreLabel = session.sellerStoreLabel,
                    shortDeviceFingerprint = shortFingerprint,
                    hasAdminProof = !adminProofToken.isNullOrBlank(),
                    lastPackageSyncLabel = lastPackageSyncLabel,
                    packages = allAdminPackages,
                    adminGateVerifier = container.adminGateVerifier,
                    onRequestServerChallenge = vm::requestAdminChallengeFromServer,
                    onVerifyWithServer = vm::verifyAdminGateOnServer,
                    onSaveRelayUrl = vm::saveRelayBaseUrl,
                    onSaveSellerWhatsApp = vm::saveSellerWhatsAppConfig,
                    currentManualPaymentConfig = adminManualPaymentConfig,
                    onSaveManualPayment = vm::saveManualPaymentConfig,
                    onClearManualPayment = vm::clearManualPaymentConfig,
                    onSavePackage = vm::saveAdminPackage,
                    onTogglePackageActive = vm::toggleAdminPackageActive,
                    onDeletePackage = vm::deleteAdminPackage,
                    onSyncPackagesToServer = vm::syncAdminPackagesToServer,
                    onConfirmLogout = vm::onAdminLogout,
                    onBack = { vm.navigateTo(AppDestination.CHAT) },
                    adminVoucherState = adminVoucherCreationState,
                    onCreateAdminVoucher = vm::createAdminVoucher,
                    onRetryAdminVoucher = vm::retryAdminVoucherCreation,
                    onResetAdminVoucher = vm::resetPendingAdminVoucherCreation,
                    adminVoucherHistory = adminVoucherHistory,
                    revealedVoucherCodes = revealedVoucherCodes,
                    onRevealVoucherCode = vm::revealAdminVoucherCode,
                    onHideVoucherCode = vm::hideAdminVoucherCode,
                    onDeleteVoucherHistoryEntry = vm::deleteAdminVoucherHistoryEntry,
                    tenantAdminTenantId = session.adminTenantId,
                    tenantAdminProofToken = adminProofToken,
                    tenantProviderAdminState = tenantProviderAdminState,
                    onRequestTenantAdminChallenge = vm::requestTenantAdminChallenge,
                    onVerifyTenantAdminChallenge = vm::verifyTenantAdminOnServer,
                    onRefreshTenantProviderSettings = vm::refreshTenantProviderAdminSettings,
                    onCreateTenantProvider = vm::createTenantProvider,
                    onUpdateTenantProvider = vm::updateTenantProvider,
                    onDeleteTenantProvider = vm::deleteTenantProvider,
                    onTestTenantProvider = vm::testTenantProvider,
                    onDiscoverTenantModels = vm::discoverTenantProviderModels,
                    onSaveTenantModel = vm::saveDiscoveredTenantModel,
                    onSetTenantProviderEnabled = vm::setTenantProviderEnabled,
                    onEditTenantModel = vm::saveTenantModel,
                    onDeleteTenantModel = vm::deleteTenantModel,
                )
            }
        }

        if (showAdminGateSheet) {
            SettingsLoginGateSheet(
                adminGateVerifier = container.adminGateVerifier,
                onSubmitPassword = { password ->
                    vm.unlockAdminWithPassword(password, container.adminGateVerifier)
                },
                onDismiss = { showAdminGateSheet = false },
                onUnlocked = { showAdminGateSheet = false },
            )
        }
    }
}

package com.multiai.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.multiai.core.common.security.SecretRedactor
import com.multiai.core.common.time.ServerClock
import com.multiai.core.database.entity.MessageEntity
import com.multiai.core.database.entity.ThreadEntity
import com.multiai.core.designsystem.components.CapsuleComposer
import com.multiai.core.designsystem.components.HairlineDivider
import com.multiai.core.designsystem.components.SoftSquareBackdrop
import com.multiai.core.designsystem.components.rainbowShimmerBorder
import com.multiai.core.designsystem.theme.ThemePresetLoader
import com.multiai.core.network.model.TenantPublicModelDto
import com.multiai.core.security.storage.EncryptedSessionStore
import com.multiai.feature.chat.attachments.ChatAttachment
import com.multiai.feature.chat.attachments.ChatAttachmentControls
import com.multiai.feature.settings.ui.PeanutAdminTrigger
import com.multiai.feature.voucher.ui.VoucherUtcWarningBanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    session: EncryptedSessionStore.SessionSnapshot,
    shortFingerprint: String,
    threads: List<ThreadEntity>,
    activeThreadId: String?,
    messages: List<MessageEntity>,
    pinnedMessages: List<MessageEntity>,
    searchQuery: String,
    composerText: String,
    streamingMessageId: String?,
    toastMessage: String?,
    onToastConsumed: () -> Unit,
    onSearchChange: (String) -> Unit,
    onComposerChange: (String) -> Unit,
    onSelectThread: (String?) -> Unit,
    onNewThread: () -> Unit,
    onDeleteThread: (String) -> Unit,
    onSendMessage: () -> Unit,
    onSendMessageWithAttachments: (List<Map<String, Any>>) -> Unit,
    onCancelStream: () -> Unit,
    onSelectModel: (String) -> Unit,
    onToggleCompactMode: () -> Unit,
    onTogglePin: (MessageEntity) -> Unit,
    onForkFromMessage: (MessageEntity) -> Unit,
    onAskSelectedMessage: (String, Boolean) -> Unit,
    onSelectThemePreset: (String) -> Unit,
    onBuildRedactedExport: () -> String,
    onOpenPackageCatalog: () -> Unit,
    onOpenVoucher: () -> Unit,
    onOpenAdminGate: () -> Unit,
    tenantModels: List<TenantPublicModelDto> = emptyList(),
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var followLatestMessage by remember(activeThreadId) { mutableStateOf(true) }
    var autoScrollInProgress by remember(listState) { mutableStateOf(false) }
    var pendingAttachments by remember { mutableStateOf<List<ChatAttachment>>(emptyList()) }
    var attachmentClearSignal by remember { mutableStateOf(0) }

    val themePresets = remember(context) { ThemePresetLoader.loadAll(context) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showMathEditor by remember { mutableStateOf(false) }
    var editingFormulaIndex by remember { mutableStateOf<Int?>(null) }
    var editingFormulaNode by remember { mutableStateOf<MathFormulaNode?>(null) }
    val relayLive = SecretRedactor.isSafeRelayBaseUrl(session.relayBaseUrl)

    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            snackbarHostState.showSnackbar(it)
            onToastConsumed()
        }
    }

    // Track when the user is at the end of the conversation. A user who scrolls
    // upward to read history temporarily disables automatic following.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (!scrolling && !autoScrollInProgress) {
                    val layout = listState.layoutInfo
                    val lastVisible = layout.visibleItemsInfo.lastOrNull()
                    val atBottom = layout.totalItemsCount == 0 ||
                        (
                            lastVisible != null &&
                                lastVisible.index == layout.totalItemsCount - 1 &&
                                lastVisible.offset + lastVisible.size <= layout.viewportEndOffset + 24
                            )
                    followLatestMessage = atBottom
                }
            }
    }

    // A newly selected conversation starts in follow mode.
    LaunchedEffect(activeThreadId) {
        followLatestMessage = true
    }

    // The streaming message keeps the same ID and list size while its text grows.
    // Key on its content length so each real content expansion can keep the bottom visible.
    LaunchedEffect(
        activeThreadId,
        messages.size,
        messages.lastOrNull()?.id,
        messages.lastOrNull()?.content?.length,
        streamingMessageId,
        followLatestMessage,
    ) {
        if (followLatestMessage && messages.isNotEmpty() && !listState.isScrollInProgress) {
            autoScrollInProgress = true
            try {
                // A large positive offset places the viewport at the end of the final item.
                // Immediate scrolling avoids overlapping animations during rapid stream updates.
                listState.scrollToItem(messages.lastIndex, scrollOffset = Int.MAX_VALUE)
            } finally {
                autoScrollInProgress = false
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(304.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    // Drawer header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Device $shortFingerprint",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                onNewThread()
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.testTag("drawer_new_chat_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.cd_new_chat),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    // Local Room search
                    val searchShape = RoundedCornerShape(14.dp)
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = { Text("Search local history…", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        singleLine = true,
                        shape = searchShape,
                        textStyle = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .rainbowShimmerBorder(
                                shape = searchShape,
                                width = 1.dp,
                                alpha = 0.65f,
                                smokeEnabled = false,
                            )
                            .testTag("drawer_search_input"),
                    )

                    Text(
                        text = "Conversations",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 6.dp),
                    )

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (threads.isEmpty()) {
                            item {
                                Text(
                                    text = if (searchQuery.isBlank()) "No threads yet." else "No matches found.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                                )
                            }
                        } else {
                            items(threads, key = { it.id }) { thread ->
                                val isSelected = thread.id == activeThreadId
                                val threadShape = RoundedCornerShape(12.dp)
                                Surface(
                                    onClick = {
                                        onSelectThread(thread.id)
                                        scope.launch { drawerState.close() }
                                    },
                                    shape = threadShape,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    } else {
                                        Color.Transparent
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isSelected) {
                                                Modifier.rainbowShimmerBorder(
                                                    shape = threadShape,
                                                    width = 1.dp,
                                                    alpha = 0.7f,
                                                    smokeEnabled = false,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .testTag("thread_item_${thread.id}"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (thread.parentThreadId != null) {
                                            Icon(
                                                imageVector = Icons.Rounded.AccountTree,
                                                contentDescription = "Forked branch",
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .padding(end = 4.dp),
                                            )
                                        }
                                        Text(
                                            text = thread.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = { onDeleteThread(thread.id) },
                                            modifier = Modifier.testTag("delete_thread_${thread.id}"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete thread",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HairlineDivider(modifier = Modifier.padding(vertical = 8.dp))

                    // Dark Theme Preset Swatches directly in drawer (zero heavy reload)
                    Text(
                        text = "Dark Theme Presets",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        themePresets.forEach { preset ->
                            val selected = preset.id == session.selectedThemePresetId
                            Surface(
                                onClick = { onSelectThemePreset(preset.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = preset.surfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .border(
                                        width = if (selected) 1.5.dp else 0.75.dp,
                                        color = if (selected) preset.primary else preset.outline,
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    .testTag("theme_swatch_${preset.id}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(preset.primary)
                                            .border(1.dp, preset.background, CircleShape),
                                    )
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = preset.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Buyer voucher package picker shortcut
                    val packageButtonShape = RoundedCornerShape(12.dp)
                    Surface(
                        onClick = {
                            scope.launch { drawerState.close() }
                            onOpenPackageCatalog()
                        },
                        shape = packageButtonShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .rainbowShimmerBorder(
                                shape = packageButtonShape,
                                width = 1.dp,
                                alpha = 0.65f,
                                smokeEnabled = false,
                            )
                            .testTag("drawer_package_catalog_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ConfirmationNumber,
                                contentDescription = "Pilih Paket Voucher",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Pilih Paket Voucher",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    // Footer: Voucher & Device button + discreet peanut-sized admin trigger
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Surface(
                            onClick = {
                                scope.launch { drawerState.close() }
                                onOpenVoucher()
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("drawer_voucher_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fingerprint,
                                    contentDescription = stringResource(R.string.cd_voucher_status),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Voucher & Device",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }

                        // Discreet peanut-sized admin gate trigger (48dp touch target, long-press / triple-tap)
                        PeanutAdminTrigger(
                            onTriggerAdminGate = {
                                scope.launch { drawerState.close() }
                                onOpenAdminGate()
                            },
                        )
                    }
                }
            }
        },
    ) {
        SoftSquareBackdrop {
            Scaffold(
                containerColor = Color.Transparent,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("open_drawer_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Menu,
                                    contentDescription = stringResource(R.string.cd_open_drawer),
                                )
                            }
                        },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { showModelSheet = true }
                                    .padding(horizontal = 6.dp, vertical = 8.dp)
                                    .testTag("model_selector_button"),
                            ) {
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = stringResource(R.string.app_name),
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.ExpandMore,
                                            contentDescription = stringResource(R.string.cd_model_selector),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Text(
                                        text = tenantModels.firstOrNull { it.publicModelId == session.selectedModelId }?.displayName
                                            ?: session.selectedModelId.ifBlank { "Provider belum dikonfigurasi" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        actions = {
                            Surface(
                                onClick = onOpenVoucher,
                                shape = RoundedCornerShape(10.dp),
                                color = if (relayLive) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                                },
                                modifier = Modifier
                                    .padding(end = 2.dp)
                                    .testTag("relay_status_pill"),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (relayLive) R.string.relay_active_badge else R.string.relay_offline_badge,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (relayLive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            if (messages.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        val md = onBuildRedactedExport()
                                        clipboard.setText(AnnotatedString(md))
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Auto-redacted Markdown copied")
                                        }
                                    },
                                    modifier = Modifier.testTag("export_redacted_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.IosShare,
                                        contentDescription = stringResource(R.string.cd_export_thread),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            IconButton(
                                onClick = onNewThread,
                                modifier = Modifier.testTag("top_new_chat_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.cd_new_chat),
                                )
                            }
                        },
                    )
                },
                bottomBar = {
                    VoucherGatedComposer(
                        session = session,
                        value = composerText,
                        onValueChange = onComposerChange,
                        isStreaming = streamingMessageId != null,
                        hasAttachments = pendingAttachments.isNotEmpty(),
                        onToggleCompactMode = onToggleCompactMode,
                        attachmentControls = {
                            ChatAttachmentControls(
                                enabled = session.chatEnabled && streamingMessageId == null,
                                clearSignal = attachmentClearSignal,
                                onAttachmentsChanged = { pendingAttachments = it },
                                onError = { scope.launch { snackbarHostState.showSnackbar(it) } },
                            )
                        },
                        onSend = {
                            if (pendingAttachments.isEmpty()) onSendMessage()
                            else {
                                onSendMessageWithAttachments(pendingAttachments.map { it.apiPart })
                                pendingAttachments = emptyList()
                                attachmentClearSignal++
                            }
                        },
                        onCancelStream = onCancelStream,
                        onOpenMathEditor = {
                            editingFormulaIndex = null
                            editingFormulaNode = null
                            showMathEditor = true
                        },
                        onEditFormula = { index, node ->
                            editingFormulaIndex = index
                            editingFormulaNode = node
                            showMathEditor = true
                        },
                    )
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    VoucherUtcWarningBanner(
                        expiresAtUtcMs = session.expiresAtUtcMs,
                        shortFingerprint = shortFingerprint,
                        onOpenVoucher = onOpenVoucher,
                    )

                    if (pinnedMessages.isNotEmpty()) {
                        val pinnedShape = RoundedCornerShape(12.dp)
                        Surface(
                            shape = pinnedShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .rainbowShimmerBorder(
                                    shape = pinnedShape,
                                    width = 1.dp,
                                    alpha = 0.65f,
                                    smokeEnabled = false,
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "${pinnedMessages.size} pinned • ${pinnedMessages.last().content.take(46)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (messages.isEmpty()) {
                        WelcomeScreen(
                            selectedModel = session.selectedModelId,
                            relayLive = relayLive,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                MessageBubble(
                                    message = msg,
                                    isStreaming = msg.id == streamingMessageId,
                                    onTogglePin = onTogglePin,
                                    onForkFromHere = onForkFromMessage,
                                    onAskSelectedMessage = onAskSelectedMessage,
                                    onPasteMessageToComposer = { pasted ->
                                        onComposerChange(if (composerText.isBlank()) pasted else composerText.trimEnd() + "\n" + pasted)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMathEditor) {
        Dialog(
            onDismissRequest = {
                showMathEditor = false
                editingFormulaIndex = null
                editingFormulaNode = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
                modifier = Modifier.fillMaxWidth(0.94f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 640.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            text = "Tutup",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { showMathEditor = false }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    MathEditor(
                        initialNode = editingFormulaNode,
                        onInsertFormula = { latex ->
                            val formulaIndex = editingFormulaIndex
                            if (formulaIndex == null) {
                                onComposerChange(appendFormulaToComposerText(composerText, latex))
                            } else {
                                val updatedSegments = parseMathDraftSegments(composerText).mapIndexed { index, segment ->
                                    if (index == formulaIndex) {
                                        MathDraftSegment.Formula(MathLatexParser.parse(latex).asNode())
                                    } else {
                                        segment
                                    }
                                }
                                onComposerChange(serializeMathDraftSegments(updatedSegments))
                            }
                            showMathEditor = false
                            editingFormulaIndex = null
                            editingFormulaNode = null
                        },
                    )
                }
            }
        }
    }

    if (showModelSheet) {
        ModelSelectorSheet(
            selectedModelId = session.selectedModelId,
            models = tenantModels,
            onSelectModel = onSelectModel,
            onDismiss = { showModelSheet = false },
        )
    }
}

@Composable
private fun VoucherGatedComposer(
    session: EncryptedSessionStore.SessionSnapshot,
    value: String,
    onValueChange: (String) -> Unit,
    isStreaming: Boolean,
    onToggleCompactMode: () -> Unit,
    attachmentControls: @Composable () -> Unit,
    onSend: () -> Unit,
    onCancelStream: () -> Unit,
    onOpenMathEditor: () -> Unit,
    onEditFormula: (Int, MathFormulaNode) -> Unit,
    hasAttachments: Boolean,
) {
    var countdownTick by remember(session.sessionToken, session.expiresAtUtcMs) {
        mutableStateOf(0L)
    }

    // Local-only UI timer. It does not poll Cloudflare or create network requests.
    LaunchedEffect(session.sessionToken, session.expiresAtUtcMs) {
        while (true) {
            countdownTick += 1L
            delay(1_000L)
        }
    }

    val voucherAccessValid = countdownTick >= 0L &&
        !session.sessionToken.isNullOrBlank() &&
        session.expiresAtUtcMs != null &&
        ServerClock.isSynced() &&
        !ServerClock.isExpired(session.expiresAtUtcMs)

    CapsuleComposer(
        value = value,
        onValueChange = onValueChange,
        isStreaming = isStreaming,
        chatEnabled = session.chatEnabled && voucherAccessValid,
        hasAttachments = hasAttachments,
        compactMode = session.compactMode,
        onToggleCompactMode = onToggleCompactMode,
        attachmentControls = attachmentControls,
        onSend = onSend,
        onCancelStream = onCancelStream,
        onOpenMathEditor = onOpenMathEditor,
        draftPreview = {
            MathDraftPreview(
                value = value,
                onEditFormula = onEditFormula,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

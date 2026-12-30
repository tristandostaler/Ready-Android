package com.example.ui.screens

import com.example.ui.components.rememberFilePicker
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.RecognizerIntent
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.local.ReadyPhotos
import com.example.data.local.ServerAuthMode
import com.example.data.local.ServerConfig
import com.example.data.model.AiChatEntity
import com.example.data.model.AiImageAttachment
import com.example.data.model.AiMessageEntity
import com.example.data.model.AiToolChip
import com.example.data.model.HubAiStatus
import com.example.data.model.LiveAssistantTurn
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import com.example.ui.components.rememberTakePhoto
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.ReadyAiGradientEnd
import com.example.ui.theme.ReadyAiGradientStart
import com.example.ui.theme.ReadyAiInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private val StarterPrompts = listOf(
    "Review my preparedness plan and tell me the 5 most important things to do next. Be specific to my household.",
    "Which supplies are running low or expiring soon, and what should I prioritize buying?",
    "Check my water and food reserves against my target days and suggest practical additions.",
    "Audit my contacts, radio channels, medications, and power stations — add anything missing."
)

private const val MAX_ATTACHMENTS = 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantScreen(
    aiConfig: AiConfig,
    serverConfig: ServerConfig,
    hubAiStatus: HubAiStatus,
    syncStatus: SyncStatusSnapshot,
    chats: List<AiChatEntity>,
    activeChatId: Long?,
    messages: List<AiMessageEntity>,
    liveTurn: LiveAssistantTurn?,
    liveTurnsByChat: Map<Long, LiveAssistantTurn>,
    /** Chats whose answer finished while another chat was open. */
    unreadChats: Set<Long> = emptySet(),
    initialPrompt: String?,
    onConsumeInitialPrompt: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConflicts: () -> Unit,
    onSendMessage: (String, List<AiImageAttachment>) -> Unit,
    /** Sends a message in place of the user message with this id: that one and everything after it are dropped. */
    onReplaceMessage: (Long, String, List<AiImageAttachment>) -> Unit,
    onStopStream: (Long?) -> Unit,
    onNewChat: () -> Unit,
    onSelectChat: (Long) -> Unit,
    onDeleteChat: (Long) -> Unit,
    onUndoBatch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val statusColors = LocalFieldsteadStatusColors.current
    val listState = rememberLazyListState()

    var inputText by rememberSaveable { mutableStateOf("") }
    var isInputFocused by remember { mutableStateOf(false) }
    var pendingAttachments by remember { mutableStateOf<List<AiImageAttachment>>(emptyList()) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    // Follows the answer until the user scrolls up, and again once they are back at the bottom. One state for every
    // chat: keyed to the chat, the scroll listener below would keep changing the state of the first one.
    var autoScrollPinned by remember { mutableStateOf(true) }

    // While a message is replaced, it and what followed are hidden until the new one is saved
    val visibleMessages = remember(messages, liveTurn?.replacesFromId) {
        messages.takeWhile { it.id != liveTurn?.replacesFromId }
    }

    // Editing a sent message happens in the composer; what was being typed comes back afterwards
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var draftBeforeEdit by remember { mutableStateOf("" to emptyList<AiImageAttachment>()) }
    val editingMessage = visibleMessages.firstOrNull { it.id == editingId }
    var confirmRetryId by remember { mutableStateOf<Long?>(null) }
    val inputFocus = remember { FocusRequester() }

    fun startEditing(msg: AiMessageEntity) {
        if (editingMessage == null) draftBeforeEdit = inputText to pendingAttachments
        editingId = msg.id
        inputText = msg.content
        pendingAttachments = msg.parsedAttachments()
        runCatching { inputFocus.requestFocus() }
    }

    fun finishEditing() {
        editingId = null
        inputText = draftBeforeEdit.first
        pendingAttachments = draftBeforeEdit.second
        draftBeforeEdit = "" to emptyList()
    }

    fun resend(msg: AiMessageEntity) {
        if (editingMessage != null) finishEditing()
        autoScrollPinned = true
        onReplaceMessage(msg.id, msg.content, msg.parsedAttachments())
    }

    /** Asks again for the answer to a user message; confirms first when that drops later messages or changed the plan. */
    fun retry(msg: AiMessageEntity) {
        val after = visibleMessages.dropWhile { it.id != msg.id }.drop(1)
        if (after.size > 1 || after.any { it.parsedTools().isNotEmpty() }) confirmRetryId = msg.id else resend(msg)
    }

    val isAtBottom by remember {
        derivedStateOf { !listState.canScrollForward }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            // Only the user's own scrolling gets here, never scrollToItem
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y > 0f) autoScrollPinned = false // moved toward older messages
                else if (available.y < 0f) autoScrollPinned = true // pushed against the bottom
                return Offset.Zero
            }
        }
    }

    // Each chat keeps the text and photos being typed in it (0 = the new chat)
    var draftChat by rememberSaveable { mutableStateOf(activeChatId ?: 0L) }
    val draftTexts = rememberSaveable { HashMap<Long, String>() }
    val draftAttachments = remember { HashMap<Long, List<AiImageAttachment>>() }
    LaunchedEffect(activeChatId) {
        autoScrollPinned = true
        val opened = activeChatId ?: 0L
        if (opened == draftChat) return@LaunchedEffect
        if (editingId != null) finishEditing()
        // The new chat just got its id because its first message was sent: what is typed since then stays
        val justCreated = draftChat == 0L && opened !in draftTexts && liveTurnsByChat[opened]?.isStreaming == true && messages.size <= 1
        if (!justCreated) {
            draftTexts[draftChat] = inputText
            draftAttachments[draftChat] = pendingAttachments
            inputText = draftTexts[opened].orEmpty()
            pendingAttachments = draftAttachments[opened].orEmpty()
        }
        draftChat = opened
    }

    // Camera capture (returns a thumbnail Bitmap directly)
    val takePhoto = rememberTakePhoto(
        onMessage = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    ) { bitmap ->
        if (pendingAttachments.size < MAX_ATTACHMENTS) {
            scope.launch {
                val attachment = withContext(Dispatchers.Default) {
                    encodeBitmapToAttachment(bitmap, label = "Camera photo")
                }
                if (attachment != null) {
                    pendingAttachments = (pendingAttachments + attachment).take(MAX_ATTACHMENTS)
                }
            }
        }
    }

    // Zero-permission Android Photo Picker
    val photoPickerLauncher = rememberFilePicker(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null && pendingAttachments.size < MAX_ATTACHMENTS) {
            scope.launch {
                val attachment = withContext(Dispatchers.IO) {
                    encodeUriToAttachment(context, uri)
                }
                if (attachment != null) {
                    pendingAttachments = (pendingAttachments + attachment).take(MAX_ATTACHMENTS)
                } else {
                    Toast.makeText(context, "This phone can't open that picture. Try a JPG or PNG.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Zero-permission hands-free voice dictation via Android's system speech recognizer
    val voiceInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                inputText = if (inputText.isBlank()) spoken else "${inputText.trimEnd()} $spoken"
            }
        }
    }

    fun startVoiceDictation() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Ready Assistant")
        }
        runCatching {
            voiceInputLauncher.launch(intent)
        }.onFailure {
            Toast.makeText(context, "Voice dictation isn't available on this device.", Toast.LENGTH_SHORT).show()
        }
    }

    val hubConnected = serverConfig.isConfigured && syncStatus.isNetworkAvailable
    val activeChat = remember(chats, activeChatId) { chats.firstOrNull { it.id == activeChatId } }
    val activeChatUsesHubWorking = activeChat?.source == "hub" && (
        liveTurn?.isStreaming == true ||
            messages.any { it.role == "assistant" }
        )
    val hubAvailable = hubConnected && (
        hubAiStatus.active ||
            activeChatUsesHubWorking ||
            (serverConfig.authMode == ServerAuthMode.HOME_ASSISTANT && !hubAiStatus.explicitlyNeedsConfig)
        )
    val hubStatusPending = hubConnected && !hubAvailable && (hubAiStatus.isChecking || !hubAiStatus.hasChecked)
    val localAvailable = aiConfig.isLocalConfigured
    val canSend = when (aiConfig.mode) {
        AiMode.HUB -> hubAvailable
        AiMode.LOCAL -> localAvailable
        AiMode.AUTO -> hubAvailable || localAvailable
    }
    val showSetupBanner = !canSend && !hubStatusPending

    val activeStreamingCount = remember(liveTurnsByChat) {
        liveTurnsByChat.values.count { it.isStreaming }
    }

    val engineSubtitle = when {
        activeStreamingCount > 1 -> "$activeStreamingCount chats answering at once"
        aiConfig.mode == AiMode.HUB && hubAvailable -> {
            if (hubAiStatus.active) "Ready Hub · ${aiConfig.hubModel.ifBlank { "DeepSeek" }}"
            else if (serverConfig.authMode == ServerAuthMode.HOME_ASSISTANT) "Ready Hub · Home Assistant"
            else "Ready Hub"
        }
        aiConfig.mode == AiMode.LOCAL && localAvailable -> "Local AI · ${aiConfig.localModel.ifBlank { aiConfig.localPreset.defaultModel }}"
        aiConfig.mode == AiMode.AUTO && hubAvailable -> {
            if (hubAiStatus.active) "Auto · Ready Hub AI"
            else if (serverConfig.authMode == ServerAuthMode.HOME_ASSISTANT) "Auto · Home Assistant Hub"
            else "Auto · Ready Hub"
        }
        aiConfig.mode == AiMode.AUTO && localAvailable -> "Auto · Local (${aiConfig.localModel.ifBlank { aiConfig.localPreset.defaultModel }})"
        hubStatusPending -> "Checking Ready Hub AI…"
        hubConnected && hubAiStatus.explicitlyNeedsConfig -> "Hub connected — sign in or add AI key"
        else -> "Not configured — set up Local AI or Ready Hub"
    }

    // Auto-send incoming quick prompt (e.g. "What should I do next?")
    LaunchedEffect(initialPrompt) {
        val prompt = initialPrompt
        if (!prompt.isNullOrBlank()) {
            onConsumeInitialPrompt()
            if (canSend) {
                onNewChat()
                onSendMessage(prompt, emptyList())
            } else {
                inputText = prompt
            }
        }
    }

    // A finished answer stays up until its saved copy is loaded, so the list never shrinks or shows it twice
    val shownTurn = liveTurn?.takeUnless { t -> t.savedMessageId != null && messages.any { it.id == t.savedMessageId } }

    // Avoid showing duplicate user bubble once Room emits the persisted user message
    val showLiveUserBubble = remember(visibleMessages, shownTurn) {
        if (shownTurn == null) {
            false
        } else {
            val last = visibleMessages.lastOrNull { it.id != shownTurn.partialMessageId }
            !(last != null && last.role == "user" && last.content == shownTurn.userText)
        }
    }

    // Scroll to bottom ONLY while pinned — never fights user scrolling up
    val streamScrollTrigger = (liveTurn?.text?.length ?: 0) + (liveTurn?.reasoning?.length ?: 0) + (liveTurn?.tools?.size ?: 0)
    LaunchedEffect(activeChatId, messages.size, streamScrollTrigger, liveTurn?.isStreaming, autoScrollPinned, isImeVisible) {
        if (autoScrollPinned) {
            val totalItems = listState.layoutInfo.totalItemsCount
            if (totalItems > 0) {
                listState.scrollToItem(totalItems - 1, scrollOffset = Int.MAX_VALUE / 2)
            }
        }
    }

    fun submitCurrentMessage() {
        val trimmed = inputText.trim()
        if ((trimmed.isNotEmpty() || pendingAttachments.isNotEmpty()) && liveTurn?.isStreaming != true) {
            val imgs = pendingAttachments
            val edited = editingMessage
            autoScrollPinned = true
            if (edited != null) {
                finishEditing()
                onReplaceMessage(edited.id, trimmed, imgs)
            } else {
                inputText = ""
                pendingAttachments = emptyList()
                onSendMessage(trimmed, imgs)
            }
        }
    }

    val hasContentToSend = inputText.isNotBlank() || pendingAttachments.isNotEmpty()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("assistant_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(listOf(ReadyAiGradientStart, ReadyAiGradientEnd))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = ReadyAiInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ready Assistant",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = engineSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { showHistoryDialog = true },
                            modifier = Modifier.testTag("assistant_history_button")
                        ) {
                            Icon(Icons.Filled.History, contentDescription = "Chat history")
                        }
                        IconButton(
                            onClick = onNewChat,
                            modifier = Modifier.testTag("assistant_new_chat_button")
                        ) {
                            Icon(Icons.Filled.AddComment, contentDescription = "New conversation")
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("assistant_settings_button")
                        ) {
                            Icon(Icons.Filled.Settings, contentDescription = "AI settings")
                        }
                    }

                    // Chat switcher (hidden while typing to leave room for reading, unless a chat is answering)
                    AnimatedVisibility(visible = activeStreamingCount > 0 || (!isImeVisible && chats.isNotEmpty())) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item(key = "chat_strip_new") {
                                val selected = activeChatId == null
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(99.dp))
                                        .clickable(onClick = onNewChat)
                                        .testTag("assistant_strip_new_chat")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Add,
                                            contentDescription = null,
                                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "New",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            items(chats.take(12), key = { "strip_${it.id}" }) { c ->
                                val selected = c.id == activeChatId
                                val streaming = liveTurnsByChat[c.id]?.isStreaming == true
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            streaming -> MaterialTheme.colorScheme.primary
                                            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                            else -> MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(99.dp))
                                        .clickable { onSelectChat(c.id) }
                                        .testTag("assistant_strip_chat_${c.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .widthIn(max = 170.dp)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (streaming) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(11.dp),
                                                strokeWidth = 1.8.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        } else if (c.id in unreadChats) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                                    .semantics { contentDescription = "New answer" }
                                            )
                                        }
                                        Text(
                                            text = c.title.ifBlank { "Chat #${c.id}" },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (editingMessage != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Editing: sending replaces this message and everything after it. Changes already made to your plan stay.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = ::finishEditing, modifier = Modifier.testTag("assistant_cancel_edit")) {
                                Text("Cancel")
                            }
                        }
                    }

                    if (pendingAttachments.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(pendingAttachments, key = { it.id }) { att ->
                                AttachmentPreviewChip(
                                    attachment = att,
                                    onRemove = {
                                        pendingAttachments = pendingAttachments.filterNot { it.id == att.id }
                                    }
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isInputFocused) MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 2.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (inputText.isEmpty()) {
                                    Text(
                                        text = when {
                                            canSend && pendingAttachments.isNotEmpty() -> "Describe what to do with this photo…"
                                            canSend -> "Ask Ready anything…"
                                            hubStatusPending -> "Checking Ready Hub AI…"
                                            hubConnected && hubAiStatus.explicitlyNeedsConfig -> "Sign in or add AI key on Hub…"
                                            else -> "Set up Local or Hub AI in Settings…"
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = inputText,
                                    onValueChange = { inputText = it },
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    maxLines = 4,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { submitCurrentMessage() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(inputFocus)
                                        .onFocusChanged { isInputFocused = it.isFocused }
                                        .testTag("assistant_input")
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 2.dp, end = 4.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = takePhoto,
                                    enabled = pendingAttachments.size < MAX_ATTACHMENTS,
                                    modifier = Modifier.testTag("assistant_camera_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CameraAlt,
                                        contentDescription = "Take a photo",
                                        tint = if (pendingAttachments.size < MAX_ATTACHMENTS) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    enabled = pendingAttachments.size < MAX_ATTACHMENTS,
                                    modifier = Modifier.testTag("assistant_photo_picker_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PhotoLibrary,
                                        contentDescription = "Attach photo from gallery",
                                        tint = if (pendingAttachments.size < MAX_ATTACHMENTS) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(
                                    onClick = ::startVoiceDictation,
                                    modifier = Modifier.testTag("assistant_voice_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Mic,
                                        contentDescription = "Voice dictation",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.weight(1f))

                                if (liveTurn?.isStreaming == true) {
                                    IconButton(
                                        onClick = { onStopStream(activeChatId) },
                                        modifier = Modifier.testTag("assistant_stop_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(statusColors.criticalContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Stop,
                                                contentDescription = "Stop streaming",
                                                tint = statusColors.critical,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                } else {
                                    IconButton(
                                        onClick = ::submitCurrentMessage,
                                        enabled = hasContentToSend,
                                        modifier = Modifier.testTag("assistant_send_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (hasContentToSend) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.surfaceContainerHigh
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Send,
                                                contentDescription = "Send",
                                                tint = if (hasContentToSend) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(nestedScrollConnection),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 800.dp)
                    .testTag("assistant_messages"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (syncStatus.conflictCount > 0) {
                    item(key = "conflicts_banner") {
                        ReadyCard(
                            borderColor = statusColors.critical.copy(alpha = 0.6f),
                            containerColor = statusColors.criticalContainer.copy(alpha = 0.35f),
                            cornerRadius = 12.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Filled.MergeType,
                                    contentDescription = null,
                                    tint = statusColors.critical,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${syncStatus.conflictCount} sync conflict(s) pending",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Tell the assistant how to merge them, or open the diff resolver.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = onOpenConflicts,
                                    modifier = Modifier.testTag("assistant_open_conflicts_button")
                                ) {
                                    Text("Resolve")
                                }
                            }
                        }
                    }
                }

                if (showSetupBanner) {
                    item(key = "setup_banner") {
                        ReadyCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ReadyIconTile(Icons.Filled.AutoAwesome, ReadyTone.ACCENT)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (hubConnected && hubAiStatus.explicitlyNeedsConfig) {
                                                "Hub AI Needs Sign-In"
                                            } else {
                                                "Configure Ready AI"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (hubConnected && hubAiStatus.explicitlyNeedsConfig) {
                                                "Your Ready Hub is connected, but no DeepSeek account or API key is configured on it yet. Sign in on your Hub web UI, add a key in Settings, or configure a Local AI endpoint."
                                            } else {
                                                "Use your Ready Hub server's DeepSeek assistant, or point directly to a local Ollama / LM Studio / OpenAI-compatible endpoint."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Button(
                                    onClick = onOpenSettings,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("assistant_configure_button")
                                ) {
                                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Settings & AI")
                                }
                            }
                        }
                    }
                }

                if (messages.isEmpty() && liveTurn == null) {
                    item(key = "empty_prompts") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Ask about or edit anything in Ready",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Snap a photo of supplies, run multiple chats at once, edit any module offline-first, or ask the assistant to merge sync conflicts.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            StarterPrompts.forEach { prompt ->
                                ReadyCard(
                                    elevatedSurface = true,
                                    cornerRadius = 12.dp,
                                    onClick = {
                                        if (canSend) {
                                            autoScrollPinned = true
                                            onSendMessage(prompt, emptyList())
                                        } else {
                                            inputText = prompt
                                        }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = prompt,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val idle = liveTurn?.isStreaming != true
                // Keyed by position: a live answer and its saved copy are the same item, so the list stays where it is
                itemsIndexed(visibleMessages, key = { i, _ -> "chat${activeChatId}_$i" }) { _, msg ->
                    if (msg.role == "user") {
                        UserMessageBubble(
                            text = msg.content,
                            attachments = msg.parsedAttachments(),
                            onEdit = if (idle) ({ startEditing(msg) }) else null,
                            onRetry = if (idle && canSend) ({ retry(msg) }) else null
                        )
                    } else {
                        val question = visibleMessages.takeWhile { it.id != msg.id }.lastOrNull { it.role == "user" }
                        AssistantMessageBlock(
                            text = msg.content,
                            reasoning = msg.reasoning,
                            tools = msg.parsedTools(),
                            batchId = msg.batchId,
                            isStreaming = false,
                            onRetry = if (idle && canSend && question != null) ({ retry(question) }) else null,
                            onUndoBatch = onUndoBatch
                        )
                    }
                }

                if (shownTurn != null) {
                    if (showLiveUserBubble) {
                        item(key = "chat${activeChatId}_${visibleMessages.size}") {
                            UserMessageBubble(
                                text = shownTurn.userText,
                                attachments = shownTurn.attachments
                            )
                        }
                    }
                    item(key = "chat${activeChatId}_${visibleMessages.size + if (showLiveUserBubble) 1 else 0}") {
                        if (shownTurn.error != null) {
                            ReadyCard(
                                borderColor = statusColors.critical,
                                containerColor = statusColors.criticalContainer,
                                cornerRadius = 12.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = null, tint = statusColors.critical)
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = shownTurn.error,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            autoScrollPinned = true
                                            // The failed message may be saved already, or still waiting to replace an older one
                                            val saved = if (showLiveUserBubble) null else visibleMessages.lastOrNull { it.id != shownTurn.partialMessageId }?.id
                                            val target = saved ?: shownTurn.replacesFromId?.takeIf { id -> messages.any { it.id == id } }
                                            if (target != null) onReplaceMessage(target, shownTurn.userText, shownTurn.attachments)
                                            else onSendMessage(shownTurn.userText, shownTurn.attachments)
                                        },
                                        modifier = Modifier.testTag("assistant_retry_failed")
                                    ) { Text("Retry") }
                                }
                            }
                        } else {
                            AssistantMessageBlock(
                                text = shownTurn.text,
                                reasoning = shownTurn.reasoning,
                                tools = shownTurn.tools,
                                batchId = null,
                                isStreaming = shownTurn.isStreaming,
                                sourceLabel = shownTurn.sourceLabel,
                                onUndoBatch = onUndoBatch
                            )
                        }
                    }
                }
            }

            // Floating "Jump to latest" button whenever user scrolled up to read earlier messages
            AnimatedVisibility(
                visible = !autoScrollPinned && !isAtBottom,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(99.dp))
                        .clickable {
                            autoScrollPinned = true
                            scope.launch {
                                val total = listState.layoutInfo.totalItemsCount
                                if (total > 0) {
                                    listState.animateScrollToItem(total - 1)
                                }
                            }
                        }
                        .testTag("assistant_jump_to_latest")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = "Jump to latest",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (liveTurn?.isStreaming == true) "New output" else "Jump to latest",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    confirmRetryId?.let { id ->
        val msg = visibleMessages.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { confirmRetryId = null },
            title = { Text("Retry this message?") },
            text = {
                Text("Its answer and everything after it are replaced. Changes the assistant already made to your plan stay: use Undo changes first if you don't want them made twice.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRetryId = null
                        msg?.let(::resend)
                    },
                    modifier = Modifier.testTag("assistant_confirm_retry")
                ) { Text("Retry") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRetryId = null }) { Text("Cancel") }
            }
        )
    }

    if (showHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            title = { Text("Saved Conversations") },
            text = {
                if (chats.isEmpty()) {
                    Text("No saved conversations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(chats, key = { it.id }) { c ->
                            val isRunning = liveTurnsByChat[c.id]?.isStreaming == true
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (c.id == activeChatId) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectChat(c.id)
                                        showHistoryDialog = false
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isRunning) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = c.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(if (c.source == "hub") "Ready Hub" else "Local AI")
                                                if (isRunning) append(" · Answering…") else if (c.id in unreadChats) append(" · New answer")
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isRunning || c.id in unreadChats) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onDeleteChat(c.id) }) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "Delete chat",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onNewChat()
                    showHistoryDialog = false
                }) { Text("New Chat") }
            },
            dismissButton = {
                TextButton(onClick = { showHistoryDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun AttachmentPreviewChip(
    attachment: AiImageAttachment,
    onRemove: () -> Unit
) {
    val bmp = remember(attachment.id) { decodeAttachmentBitmap(attachment) }
    Box(modifier = Modifier.size(64.dp)) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxSize()
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = attachment.name.ifBlank { "Attached photo" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Remove photo",
                tint = Color.White,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun UserMessageBubble(
    text: String,
    attachments: List<AiImageAttachment> = emptyList(),
    onEdit: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null
) {
    val sc = LocalFieldsteadStatusColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            color = sc.accentSoft,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (attachments.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(attachments, key = { it.id }) { att ->
                            val bmp = remember(att.id) { decodeAttachmentBitmap(att) }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = att.name.ifBlank { "Attached photo" },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                        }
                    }
                }
                if (text.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
        Row {
            val clipboard = LocalClipboardManager.current
            MessageAction(Icons.Filled.ContentCopy, "Copy message") { clipboard.setText(AnnotatedString(text)) }
            if (onEdit != null) MessageAction(Icons.Filled.Edit, "Edit message", onEdit)
            if (onRetry != null) MessageAction(Icons.Filled.Refresh, "Retry message", onRetry)
        }
    }
}

@Composable
private fun MessageAction(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/** Finished text can be selected; while it is still being written the selection would keep moving. */
@Composable
private fun SelectableWhen(enabled: Boolean, content: @Composable () -> Unit) {
    if (enabled) SelectionContainer { content() } else content()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantMessageBlock(
    text: String,
    reasoning: String,
    tools: List<AiToolChip>,
    batchId: String?,
    isStreaming: Boolean,
    sourceLabel: String = "",
    onRetry: (() -> Unit)? = null,
    onUndoBatch: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var showReasoning by remember { mutableStateOf(isStreaming && reasoning.isNotBlank()) }
    var undone by remember(batchId) { mutableStateOf(false) }
    var copied by remember(text) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (sourceLabel.isNotBlank() && isStreaming) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = sourceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (reasoning.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showReasoning = !showReasoning }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Psychology,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isStreaming && text.isBlank()) "Thinking…" else "Thought process",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showReasoning) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    AnimatedVisibility(visible = showReasoning) {
                        Column {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SelectableWhen(!isStreaming) {
                                Text(
                                    text = reasoning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (tools.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tools.forEach { t ->
                    val tone = when (t.status) {
                        "error" -> ReadyTone.RED
                        "running" -> ReadyTone.ACCENT
                        else -> ReadyTone.GREEN
                    }
                    val label = if (t.summary.isNotBlank()) "${t.label} · ${t.summary}" else t.label
                    ReadyBadge(
                        text = label,
                        tone = tone,
                        icon = if (t.status == "error") Icons.Filled.Warning else Icons.Filled.Check
                    )
                }
            }
        }

        if (text.isNotBlank()) {
            ReadyCard(cornerRadius = 14.dp) {
                SelectableWhen(!isStreaming) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else if (isStreaming && reasoning.isBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = "Ready is thinking…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!isStreaming && (text.isNotBlank() || !batchId.isNullOrBlank() || onRetry != null)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (text.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(text))
                            copied = true
                        },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (onRetry != null) {
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Retry", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!batchId.isNullOrBlank()) {
                    if (undone) {
                        ReadyBadge(text = "Changes undone", tone = ReadyTone.NEUTRAL)
                    } else {
                        OutlinedButton(
                            onClick = {
                                undone = true
                                onUndoBatch(batchId)
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Undo changes", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private const val ATTACHMENT_MAX_DIM = 1024

private fun encodeBitmapToAttachment(bitmap: Bitmap, label: String): AiImageAttachment? {
    return runCatching {
        AiImageAttachment(
            id = UUID.randomUUID().toString(),
            name = label,
            mimeType = "image/jpeg",
            base64Data = Base64.encodeToString(ReadyPhotos.toJpeg(bitmap, ATTACHMENT_MAX_DIM), Base64.NO_WRAP)
        )
    }.getOrNull()
}

private fun encodeUriToAttachment(context: Context, uri: Uri): AiImageAttachment? =
    ReadyPhotos.load(context.contentResolver, uri, ATTACHMENT_MAX_DIM)?.let { encodeBitmapToAttachment(it, label = "Photo") }

private fun decodeAttachmentBitmap(attachment: AiImageAttachment): Bitmap? {
    return runCatching {
        val bytes = Base64.decode(attachment.base64Data, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.ConduitApp
import app.conduit.android.data.Attachment
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.GroupMemberStatus
import app.conduit.android.data.GroupMentions
import app.conduit.android.data.GroupPause
import app.conduit.android.data.GroupRoomSession
import app.conduit.android.data.GroupRow
import app.conduit.android.data.GroupsApi
import app.conduit.android.data.RoomFiles
import app.conduit.android.data.RoomFilesClient
import app.conduit.android.data.RoomInvite
import app.conduit.android.data.RoomInviteRows
import app.conduit.android.data.RoomInvitesApi
import app.conduit.android.data.RoomPluginRequest
import app.conduit.android.data.adopting
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.net.SocketState
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.proto.BotProfile
import app.conduit.android.proto.GroupCapabilities
import app.conduit.android.proto.GroupMember
import app.conduit.android.proto.GroupPendingApproval
import app.conduit.android.proto.GroupRoom
import app.conduit.android.proto.GroupRoomLimits
import app.conduit.android.proto.GroupRouting
import app.conduit.android.push.VisibleChat
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitAddButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitChatCard
import app.conduit.android.ui.theme.ConduitCircleButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.conduitMenuItemColors
import app.conduit.android.voice.SpokenText
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitLiveDot
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSourceCircle
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/** What the rooms list shows. */
internal class RoomsController(
    private val api: GroupsApi?,
    private val invitesApi: RoomInvitesApi? = null,
    private val socketState: StateFlow<SocketState>? = null,
) {
    var invites by mutableStateOf<List<RoomInvite>>(emptyList())
    var dismissedInvites by mutableStateOf<Set<String>>(emptySet())
    val inviteRows: List<RoomInvite>
        get() = RoomInviteRows.rows(invites, dismissedInvites)

    suspend fun loadInvites() {
        val invitesApi = invitesApi ?: return
        try {
            invites = invitesApi.invites()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Older plugin or no Links: no invites, no error row.
        }
    }

    var capabilities by mutableStateOf<GroupCapabilities?>(null)
    var rooms by mutableStateOf<List<GroupRoom>>(emptyList())
    var loading by mutableStateOf(true)
    var unsupported by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    /**
     * Suspends until the socket is open (the Sessions list's idiom,
     * `SessionsViewModel.reloadInternal`: a listing while the saved
     * sign-in's socket is still opening would throw "socket is not
     * open"). No flow (tests, no connection) means nothing to wait for.
     * Cancellation (the screen goes away) ends the wait.
     */
    private suspend fun awaitSocketOpen() {
        val state = socketState ?: return
        if (state.value == SocketState.Open) return
        state.filter { it == SocketState.Open }.first()
    }

    private suspend fun loadOnce(api: GroupsApi) {
        val caps = api.capabilities()
        capabilities = caps
        if (caps == null || !caps.foundationSupported) {
            unsupported = true
        } else {
            rooms = api.list().sortedByDescending { it.updatedAt }
            unsupported = false
            error = null
            loadInvites()
        }
    }

    suspend fun load() {
        val api = api ?: run { loading = false; error = tr("Connect to Hermes to use group chats."); return }
        try {
            awaitSocketOpen()
            try {
                loadOnce(api)
            } catch (e: RpcSocketClosedException) {
                // The socket died between the open check and the frame, or
                // while the gateway was answering (capabilities/list are
                // reads, so asking again after the reconnect is safe).
                // Retry once; a second closed socket reaches the banner.
                awaitSocketOpen()
                loadOnce(api)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Never surface the raw exception ("socket is not open" and
            // friends) in the localized banner.
            error = tr("Couldn't load your group chats.")
        } finally {
            loading = false
        }
    }
}

/**
 * Group Chats list and live hosted room view using `ConduitTopBar`,
 * `GroupRoomStatusStrip` (lead crown + live status indicators), `ConduitSettingsCard` room rows,
 * `GroupApprovalCard` with `ConduitAccentButton`, and `ComposerBar`-matched room composer while
 * preserving both `BackHandler`s, live `@mention` autocomplete, file attachment upload, retry
 * banner, and `GroupRoomSettingsSheet`.
 */
@Composable
fun GroupChatsScreen(
    connection: ConduitConnection,
    onBack: () -> Unit,
    initialRoomId: String? = null,
) {
    val api = remember(connection) { connection.groupsApi() }
    val pluginRequest = remember(connection) { connection.roomPluginRequest() }
    val invitesApi = remember(pluginRequest) { pluginRequest?.let { RoomInvitesApi(it) } }
    val controller = remember(api) { RoomsController(api, invitesApi, connection.state) }
    var open by remember { mutableStateOf<GroupRoom?>(null) }
    var openRoomId by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedInitialRoomId by rememberSaveable(initialRoomId) { mutableStateOf(false) }
    var openInvite by remember { mutableStateOf<RoomInvite?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pushNotifier = (LocalContext.current.applicationContext as? ConduitApp)?.pushNotifier

    LaunchedEffect(controller) { controller.load() }
    LaunchedEffect(controller.rooms, controller.loading, initialRoomId, consumedInitialRoomId, openRoomId) {
        if (controller.loading) return@LaunchedEffect
        val restoredId = openRoomId
        if (open == null && restoredId != null) {
            open = controller.rooms.firstOrNull { it.id == restoredId }
            if (open != null) return@LaunchedEffect
            if (controller.error == null) openRoomId = null
        }
        val wanted = initialRoomId?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        if (consumedInitialRoomId) return@LaunchedEffect
        val matched = controller.rooms.firstOrNull { it.id == wanted }
        if (matched != null) {
            open = matched
            openRoomId = matched.roomId
            consumedInitialRoomId = true
        }
    }

    val room = open
    if (room != null && api != null) {
        GroupRoomScreen(
            api = api,
            room = room,
            connection = connection,
            pluginRequest = pluginRequest,
            capabilities = controller.capabilities,
            onBack = { open = null; openRoomId = null; scope.launch { controller.load() } },
        )
        return
    }

    BackHandler(onBack = onBack)

    ConduitBackdrop {
        Column(Modifier.fillMaxSize()) {
            ConduitTopBar(
                title = tr("Group Chats"),
                subtitle = if (controller.rooms.isNotEmpty()) trf("%s rooms", controller.rooms.size) else null,
                onBack = onBack,
                actions = {
                    if (!controller.unsupported && controller.capabilities != null) {
                        ConduitAddButton(
                            contentDescription = tr("New Group Chat"),
                            onClick = { creating = true },
                        )
                    }
                },
            )
            controller.error?.let { err ->
                SettingsNoticeBanner(
                    message = err,
                    isError = true,
                    modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                    trailing = {
                        TextButton(onClick = { scope.launch { controller.load() } }) {
                            Text(tr("Try Again"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    controller.loading -> CircularProgressIndicator(
                        color = ConduitColors.Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    controller.unsupported -> ConduitEmptyState(
                        icon = Icons.Rounded.Groups,
                        title = tr("Group Chat unavailable"),
                        description = tr("This Hermes has no Group Chat yet."),
                    )
                    controller.rooms.isEmpty() && controller.inviteRows.isEmpty() -> ConduitEmptyState(
                        icon = Icons.Rounded.Groups,
                        title = tr("No group chats yet"),
                        description = tr("Start one with two or more bots."),
                        actionLabel = if (controller.capabilities != null) tr("New Group Chat") else null,
                        actionIcon = Icons.Rounded.Add,
                        onAction = if (controller.capabilities != null) {
                            { creating = true }
                        } else {
                            null
                        },
                    )
                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .conduitSoftEdgeFade(top = 10.dp, bottom = 16.dp)
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(
                            start = ConduitSpacing.ScreenHorizontal,
                            end = ConduitSpacing.ScreenHorizontal,
                            top = 8.dp,
                            bottom = 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (controller.inviteRows.isNotEmpty()) {
                            item(key = "header_invites") {
                                ConduitSectionHeader(
                                    title = tr("Room Invites"),
                                    count = controller.inviteRows.size,
                                    horizontalPadding = 2.dp,
                                )
                            }
                            items(controller.inviteRows, key = { "invite:" + it.id }) { invite ->
                                ConduitSettingsCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    cornerRadius = ConduitRadius.SettingsCard,
                                ) {
                                    RoomInviteRow(invite) { openInvite = invite }
                                }
                            }
                        }
                        if (controller.rooms.isNotEmpty()) {
                            if (controller.inviteRows.isNotEmpty()) {
                                item(key = "header_rooms") {
                                    ConduitSectionHeader(
                                        title = tr("Hosted Rooms"),
                                        count = controller.rooms.size,
                                        horizontalPadding = 2.dp,
                                    )
                                }
                            }
                            items(controller.rooms, key = { it.roomId }) { itemRoom ->
                                RoomRow(itemRoom) { open = itemRoom; openRoomId = itemRoom.roomId }
                            }
                        }
                    }
                }
            }
        }
    }

    openInvite?.let { invite ->
        if (invitesApi != null) {
            RoomInviteSheet(
                invite = invite,
                api = invitesApi,
                roster = { connection.botRoster()?.bots.orEmpty() },
                onChanged = { answered ->
                    controller.invites = controller.invites.adopting(answered)
                    pushNotifier?.clearForRoom(invite.roomId, invitesOnly = true)
                },
                onRemoved = { removed ->
                    controller.invites = controller.invites.adopting(removed)
                    controller.dismissedInvites = controller.dismissedInvites + removed.id
                    pushNotifier?.clearForRoom(invite.roomId, invitesOnly = true)
                },
                onDismiss = { openInvite = null },
            )
        }
    }

    if (creating && api != null) {
        NewGroupSheet(
            connection = connection,
            api = api,
            onDismiss = { creating = false },
            onCreated = { created ->
                creating = false
                scope.launch { controller.load() }
                open = created
                openRoomId = created.roomId
            },
        )
    }
}

@Composable
private fun RoomRow(room: GroupRoom, onClick: () -> Unit) {
    ConduitSettingsCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = ConduitRadius.SettingsCard,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ConduitSourceCircle(
                icon = Icons.Rounded.Groups,
                tint = ConduitColors.Accent,
                size = 44.dp,
                iconSize = 22.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = room.name,
                    color = ConduitColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = room.members.joinToString(", ") { it.label },
                    color = ConduitColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ConduitColors.TextTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewGroupSheet(
    connection: ConduitConnection,
    api: GroupsApi,
    onDismiss: () -> Unit,
    onCreated: (GroupRoom) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var bots by remember { mutableStateOf<List<BotProfile>?>(null) }
    var picked by rememberSaveable(stateSaver = jsonSaver()) { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val roomId = remember { "conduit-${UUID.randomUUID().toString().lowercase()}" }
    val scope = rememberCoroutineScope()
    val pictures = rememberBotPictures(
        { botName -> connection.botAvatar(botName) },
        (LocalContext.current.applicationContext as? app.conduit.android.ConduitApp)?.botPictureStore,
    )

    LaunchedEffect(connection) {
        bots = try {
            connection.botRoster()?.bots.orEmpty().filter { !it.isHiddenByMeta }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ConduitColors.Background,
    ) {
        val isDark = AppearanceSettings.isDark
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            ConduitSheetHeader(
                title = tr("New Group Chat"),
                subtitle = tr("Pick 2 to 6 bots for a group chat."),
                onDismiss = onDismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(tr("Group name")) },
                    singleLine = true,
                    colors = editorFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                val roster = bots
                if (roster == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = ConduitColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .height(280.dp)
                            .conduitSoftEdgeFade(top = 6.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(roster, key = { it.name }) { bot ->
                            val on = bot.name in picked
                            val rowInteraction = remember { MutableInteractionSource() }
                            val rowShape = RoundedCornerShape(ConduitRadius.RowHighlight)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .conduitPressable(interactionSource = rowInteraction)
                                    .clip(rowShape)
                                    .background(
                                        if (on) ConduitColors.Accent.copy(alpha = if (isDark) 0.16f else 0.12f) else ConduitColors.CardFill,
                                        rowShape,
                                    )
                                    .border(
                                        width = if (on) 1.dp else 0.5.dp,
                                        color = if (on) ConduitColors.Accent.copy(alpha = 0.45f) else ConduitColors.CardStroke,
                                        shape = rowShape,
                                    )
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = ripple(bounded = true, color = ConduitColors.Accent.copy(alpha = 0.12f)),
                                    ) {
                                        picked = when {
                                            on -> picked - bot.name
                                            picked.size < GroupRoomLimits.MAX_MEMBERS -> picked + bot.name
                                            else -> picked
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BotPictureFace(bot, size = 32.dp, pictures = pictures)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = tr(bot.displayLabel),
                                    color = ConduitColors.TextPrimary,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                if (on) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = tr("Selected"),
                                        tint = ConduitColors.Accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                error?.let { SettingsNoticeBanner(message = it, isError = true) }
                val ready = name.isNotBlank() && GroupMentions.canCreate(picked.size) && !busy
                ConduitAccentButton(
                    label = tr("Create"),
                    icon = Icons.Rounded.Add,
                    style = AccentButtonStyle.PRIMARY,
                    enabled = ready,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                val chosen = picked.mapNotNull { n -> rosterFind(bots, n) }
                                onCreated(api.create(roomId, name.trim(), chosen))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                error = if (e is IllegalArgumentException) e.message
                                else trf("Could not create the group chat: %s", dashboardErrorMessage(e))
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

private fun rosterFind(bots: List<BotProfile>?, name: String): BotProfile? = bots?.firstOrNull { it.name == name }

@Composable
private fun GroupRoomScreen(
    api: GroupsApi,
    room: GroupRoom,
    connection: ConduitConnection,
    pluginRequest: RoomPluginRequest?,
    capabilities: GroupCapabilities?,
    onBack: () -> Unit,
) {
    val session = remember(room.roomId) { GroupRoomSession(api, room, capabilities) }
    val state by session.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val app = LocalContext.current.applicationContext as? ConduitApp
    val pushNotifier = app?.pushNotifier
    val listState = rememberLazyListState()
    var roomStarted by remember { mutableStateOf(false) }
    LifecycleStartEffect(room.roomId) {
        roomStarted = true
        VisibleChat.showRoom(room.roomId, dashboardId = app?.pushService?.signedInDashboardId())
        pushNotifier?.clearForRoom(room.roomId, includeWaiting = false)
        onStopOrDispose {
            roomStarted = false
            VisibleChat.clearRoom(room.roomId)
        }
    }
    LaunchedEffect(roomStarted, state.loading, state.driver, state.pendingApprovals.size) {
        if (!roomStarted || state.loading || state.driver == null) return@LaunchedEffect
        if (state.pendingApprovals.isEmpty()) {
            pushNotifier?.clearApproval(roomId = room.roomId)
        }
    }
    val pictures = rememberBotPictures(
        { botName -> connection.botAvatar(botName) },
        app?.botPictureStore,
    )
    var roster by remember { mutableStateOf<List<BotProfile>>(emptyList()) }
    var draft by rememberSaveable(room.roomId) { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDisband by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var renaming by rememberSaveable(room.roomId) { mutableStateOf<String?>(null) }
    var staged by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    var uploading by remember { mutableStateOf(false) }
    var fileProblem by remember { mutableStateOf<String?>(null) }

    // Each bot's files are read from its own profile, and never from a dashboard switched to since.
    val picker = rememberReplyFiles(room.roomId) { _, _ -> false }
    val filesOf = remember(picker) {
        val origin = connection.savedCredentials()?.baseUrl
        fun sameDashboard() = connection.savedCredentials()?.baseUrl == origin
        { profile: String ->
            ReplyFiles(
                download = { path, destination ->
                    sameDashboard() && connection.downloadGatewayFile(path, destination, profile) && sameDashboard()
                },
                save = picker.save,
            )
        }
    }

    val hasPeers = state.room.members.any { it.isPeer }
    val filePicker = rememberRoomFilePicker(
        capMegabytes = RoomFiles.capMegabytes(hasPeers),
        onStaged = { file -> staged = staged + file },
        onProblem = { fileProblem = it },
    )
    val filesClient = remember(pluginRequest) {
        pluginRequest?.let { request ->
            RoomFilesClient(
                request = { path, body, _ -> request.call("POST", path, body) },
                readBytes = { AttachmentStaging.readBytes(it, RoomFiles.MAXIMUM_MEGABYTES) },
            )
        }
    }

    LaunchedEffect(connection) {
        roster = try {
            connection.botRoster()?.bots.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }
    LaunchedEffect(session) {
        session.open()
        while (true) {
            delay(GroupRoomSession.POLL_INTERVAL_MS)
            session.poll()
        }
    }
    LaunchedEffect(state.gone) {
        if (state.gone) {
            pushNotifier?.clearForRoom(room.roomId, includeWaiting = true)
            onBack()
        }
    }
    LaunchedEffect(state.rows.size) {
        if (state.rows.isNotEmpty()) listState.animateScrollToItem(state.rows.lastIndex)
    }

    val roomContext = state.driver?.roomContext
    val leadMemberId = roomContext?.takeIf { it.routing == GroupRouting.Lead }?.leadMemberId?.takeIf { it.isNotBlank() }
    val subtitle = buildString {
        append(trf("%s members", state.room.members.size))
        if (state.room.isDisbanded) {
            append(" · ")
            append(tr("Disbanded"))
        }
    }

    ConduitBackdrop {
        Column(Modifier.fillMaxSize().imePadding()) {
            ConduitTopBar(
                title = state.room.name,
                subtitle = subtitle,
                onBack = onBack,
                actions = {
                    ConduitControlCapsule {
                        if (state.working && session.canStop) {
                            ConduitCapsuleIconButton(
                                icon = Icons.Rounded.Stop,
                                contentDescription = tr("Stop"),
                                tint = ConduitColors.Error,
                                onClick = {
                                    Haptics.tap(view)
                                    scope.launch { session.stop() }
                                },
                            )
                        }
                        if (session.canEditSettings) {
                            ConduitCapsuleIconButton(
                                icon = Icons.Rounded.Tune,
                                contentDescription = tr("Group Settings"),
                                onClick = {
                                    Haptics.tap(view)
                                    showSettings = true
                                },
                            )
                        }
                        Box {
                            ConduitCapsuleIconButton(
                                icon = Icons.Rounded.MoreVert,
                                contentDescription = tr("More"),
                                onClick = {
                                    Haptics.tap(view)
                                    menuOpen = true
                                },
                            )
                            ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                if (session.canEditSettings) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        text = { Text(tr("Group Settings")) },
                                        onClick = { menuOpen = false; showSettings = true },
                                    )
                                }
                                if (session.canRename) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        text = { Text(tr("Rename")) },
                                        onClick = { menuOpen = false; renaming = state.room.name },
                                    )
                                }
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            tint = ConduitColors.Destructive,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = { Text(tr("Disband group chat"), color = ConduitColors.Destructive) },
                                    onClick = { menuOpen = false; confirmDisband = true },
                                )
                            }
                        }
                    }
                },
            )

            // Room status strip with lead crown & live status indicators
            GroupRoomStatusStrip(
                members = state.room.members,
                statuses = state.statuses,
                leadMemberId = leadMemberId,
                roster = roster,
                pictures = pictures,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
            )

            roomContext?.purpose?.takeIf { it.isNotBlank() }?.let { purpose ->
                ConduitSettingsCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                    cornerRadius = ConduitRadius.RowHighlight,
                ) {
                    Text(
                        text = purpose,
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            state.error?.let {
                SettingsNoticeBanner(
                    message = it,
                    isError = true,
                    modifier = Modifier
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)
                        .clickable { session.clearError() },
                )
            }
            fileProblem?.let {
                SettingsNoticeBanner(
                    message = it,
                    modifier = Modifier
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp)
                        .clickable { fileProblem = null },
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading -> CircularProgressIndicator(
                        color = ConduitColors.Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    state.rows.isEmpty() -> ConduitEmptyState(
                        icon = Icons.Rounded.Forum,
                        title = state.room.name,
                        description = tr("Say something. Use @ to address one bot, or @all."),
                    )
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .conduitSoftEdgeFade(top = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        items(state.rows, key = { it.key }) { row ->
                            RoomMessage(
                                row = row,
                                roomKey = state.room.roomId,
                                members = state.room.members,
                                leadMemberId = leadMemberId,
                                roster = roster,
                                pictures = pictures,
                                filesOf = filesOf,
                                pause = state.pauses[row.key],
                                continuing = state.pauses[row.key]?.let { it.discussionEventId in state.continuing } == true,
                                onContinue = { id -> scope.launch { session.continueDiscussion(id) } },
                            )
                        }
                    }
                }
            }

            state.pendingApprovals.forEach { approval ->
                GroupApprovalCard(
                    approval = approval,
                    who = state.room.members.firstOrNull {
                        it.memberId.equals(approval.memberId, true) || it.profile.equals(approval.memberId, true)
                    }?.label ?: approval.memberId,
                    enabled = session.canApprove,
                    onAnswer = { choice ->
                        scope.launch {
                            if (session.approve(approval, choice)) {
                                pushNotifier?.clearApproval(roomId = room.roomId, requestId = approval.requestId)
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                )
            }

            // Live @mention autocomplete strip
            val suggestions = GroupMentions.suggestions(draft, state.room.members)
            if (suggestions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.take(6).forEach { tag ->
                        val chipInteraction = remember { MutableInteractionSource() }
                        val chipShape = CircleShape
                        Text(
                            text = "@$tag",
                            color = ConduitColors.Accent,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .conduitPressable(interactionSource = chipInteraction)
                                .clip(chipShape)
                                .background(ConduitColors.Accent.copy(alpha = 0.14f), chipShape)
                                .border(0.5.dp, ConduitColors.Accent.copy(alpha = 0.35f), chipShape)
                                .clickable(
                                    interactionSource = chipInteraction,
                                    indication = ripple(bounded = true, color = ConduitColors.Accent.copy(alpha = 0.14f)),
                                ) { draft = GroupMentions.completing(draft, tag) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            if (state.pendingText != null && !state.sending && state.error != null) {
                SettingsNoticeBanner(
                    message = trf("Retry sending: %s", state.pendingText.orEmpty()),
                    modifier = Modifier.padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                    trailing = {
                        ConduitAccentButton(
                            label = tr("Retry"),
                            icon = Icons.Rounded.Refresh,
                            style = AccentButtonStyle.TONAL,
                            onClick = { scope.launch { session.retry() } },
                        )
                    },
                )
            }

            StagedRoomFiles(staged) { file -> staged = staged - file }

            // Grounded room composer bar
            val canSend = (draft.isNotBlank() || staged.isNotEmpty()) && !state.sending && !uploading && !state.room.isDisbanded
            val composerShape = RoundedCornerShape(ConduitRadius.Composer)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(composerShape)
                    .background(ConduitColors.ComposerSurface, composerShape)
                    .border(1.dp, ConduitColors.ComposerStroke, composerShape)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (filesClient != null && !state.room.isDisbanded) {
                    ConduitCircleButton(
                        icon = Icons.Rounded.AttachFile,
                        contentDescription = tr("Attach a file"),
                        tint = ConduitColors.TextSecondary,
                        size = 40.dp,
                        iconSize = 20.dp,
                        enabled = !uploading,
                        onClick = { filePicker.open() },
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 6.dp, vertical = 9.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            text = tr("Message the room"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        maxLines = 6,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
                        cursorBrush = SolidColor(ConduitColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val sendInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .conduitPressable(interactionSource = sendInteraction, enabled = canSend)
                        .clip(CircleShape)
                        .background(
                            if (canSend) ConduitColors.Accent else ConduitColors.TextPrimary.copy(alpha = 0.08f),
                            CircleShape,
                        )
                        .clickable(
                            interactionSource = sendInteraction,
                            indication = ripple(bounded = true, color = ConduitColors.OnAccent.copy(alpha = 0.16f)),
                            enabled = canSend,
                            role = Role.Button,
                        ) {
                            Haptics.tap(view)
                            scope.launch {
                                var text = draft
                                val files = staged
                                if (files.isNotEmpty() && filesClient != null) {
                                    uploading = true
                                    try {
                                        text = filesClient.messageText(draft, files)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        fileProblem = dashboardErrorMessage(e)
                                        uploading = false
                                        return@launch
                                    }
                                    uploading = false
                                }
                                if (session.send(text)) {
                                    draft = ""
                                    staged = emptyList()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = tr("Send"),
                        tint = if (canSend) ConduitColors.OnAccent else ConduitColors.TextTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    if (showSettings) {
        val context = state.driver?.roomContext
        if (context != null) {
            GroupRoomSettingsSheet(
                session = session,
                initial = context,
                hostModes = state.driver?.routingModes,
                members = state.room.members,
                onDismiss = { showSettings = false },
            )
        }
    }

    renaming?.let { text ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(tr("Rename"), style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { renaming = it },
                    singleLine = true,
                    colors = editorFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank() && text.trim() != state.room.name,
                    onClick = { renaming = null; scope.launch { session.rename(text) } },
                ) {
                    Text(
                        text = tr("Save"),
                        color = if (text.isNotBlank() && text.trim() != state.room.name) ConduitColors.Accent else ConduitColors.TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) {
                    Text(tr("Cancel"), color = ConduitColors.TextSecondary)
                }
            },
        )
    }

    if (confirmDisband) {
        ConfirmationDialog(
            title = tr("Delete this group chat?"),
            message = tr("It stops the room's work and can't be reopened."),
            confirmLabel = tr("Delete"),
            isDestructive = true,
            onConfirm = {
                confirmDisband = false
                scope.launch {
                    if (session.disband()) {
                        pushNotifier?.clearForRoom(room.roomId, includeWaiting = true)
                    }
                }
            },
            onDismiss = { confirmDisband = false },
        )
    }
}

@Composable
private fun GroupRoomStatusStrip(
    members: List<GroupMember>,
    statuses: Map<String, GroupMemberStatus>,
    leadMemberId: String?,
    roster: List<BotProfile>,
    pictures: BotPictureCache,
    modifier: Modifier = Modifier,
) {
    if (members.isEmpty()) return
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        members.forEach { member ->
            val key = member.identityKey
            val status = statuses[key]
            val crown = !leadMemberId.isNullOrBlank() &&
                !member.memberId.isNullOrBlank() &&
                member.memberId.equals(leadMemberId, ignoreCase = true)
            val bot = rosterBot(member, roster)
            GroupMemberStatusPill(
                member = member,
                bot = bot,
                pictures = pictures,
                status = status,
                crown = crown,
            )
        }
    }
}

@Composable
private fun GroupMemberStatusPill(
    member: GroupMember,
    bot: BotProfile?,
    pictures: BotPictureCache,
    status: GroupMemberStatus?,
    crown: Boolean,
) {
    val (tint, statusIcon, spoken) = when (status) {
        GroupMemberStatus.NeedsApproval -> Triple(ConduitColors.Attention, Icons.Rounded.Shield, tr("Needs approval"))
        GroupMemberStatus.Responding -> Triple(ConduitColors.Accent, Icons.Rounded.Sync, tr("Responding"))
        GroupMemberStatus.Waiting -> Triple(ConduitColors.AuraText, Icons.Rounded.HourglassTop, tr("Waiting"))
        GroupMemberStatus.Replied -> Triple(ConduitColors.Success, Icons.Rounded.Check, tr("Replied"))
        GroupMemberStatus.Passed -> Triple(ConduitColors.TextSecondary, Icons.Rounded.RemoveCircleOutline, tr("Passed"))
        GroupMemberStatus.Failed -> Triple(ConduitColors.Error, Icons.Rounded.ErrorOutline, tr("Failed"))
        GroupMemberStatus.Stopped -> Triple(ConduitColors.TextSecondary, Icons.Rounded.StopCircle, tr("Stopped"))
        GroupMemberStatus.Unavailable -> Triple(ConduitColors.TextTertiary, Icons.Rounded.Block, tr("Unavailable"))
        null -> Triple(ConduitColors.TextSecondary, null, "")
    }

    val shape = CircleShape
    val fill = when (status) {
        GroupMemberStatus.NeedsApproval, GroupMemberStatus.Responding, GroupMemberStatus.Failed ->
            tint.copy(alpha = 0.14f)
        null -> ConduitColors.CardFill
        else -> tint.copy(alpha = 0.09f)
    }
    val border = when (status) {
        GroupMemberStatus.NeedsApproval, GroupMemberStatus.Responding, GroupMemberStatus.Failed ->
            tint.copy(alpha = 0.45f)
        null -> ConduitColors.CardStroke
        else -> tint.copy(alpha = 0.25f)
    }

    Row(
        modifier = Modifier
            .clip(shape)
            .background(fill, shape)
            .border(0.5.dp, border, shape)
            .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) {
                val stateText = buildList {
                    if (crown) add(tr("Lead"))
                    if (spoken.isNotEmpty()) add(spoken)
                }.joinToString(", ")
                if (stateText.isNotEmpty()) stateDescription = stateText
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (bot != null) {
            BotPictureFace(bot, size = 20.dp, pictures = pictures)
        } else {
            InitialFace(member.label, 20.dp)
        }
        if (crown) {
            Icon(
                imageVector = Icons.Rounded.WorkspacePremium,
                contentDescription = tr("Lead bot"),
                tint = ConduitColors.Attention,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = member.label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = ConduitColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (status == GroupMemberStatus.Responding) {
            ConduitLiveDot(color = ConduitColors.Accent, size = 7.dp, pulsing = true, bordered = false)
        } else if (statusIcon != null) {
            Icon(
                imageVector = statusIcon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
        if (spoken.isNotEmpty()) {
            Text(
                text = spoken,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun rosterBot(member: GroupMember?, roster: List<BotProfile>): BotProfile? {
    if (member == null || member.isPeer) return null
    val profile = member.profile?.trim().orEmpty()
    if (profile.isNotEmpty()) roster.firstOrNull { it.name == profile }?.let { return it }
    val label = member.label.trim()
    if (label.isEmpty()) return null
    return roster.firstOrNull { it.name == label }
        ?: roster.firstOrNull { it.displayLabel == label && !it.displayLabel.equals(it.name, true) }
        ?: roster.firstOrNull { it.displayLabel == label }
}

@Composable
private fun RoomMessage(
    row: GroupRow,
    roomKey: String,
    members: List<GroupMember>,
    leadMemberId: String?,
    pictures: BotPictureCache,
    filesOf: (profile: String) -> ReplyFiles,
    roster: List<BotProfile> = emptyList(),
    pause: GroupPause? = null,
    continuing: Boolean = false,
    onContinue: (String) -> Unit = {},
) {
    val bubbleShape = RoundedCornerShape(ConduitRadius.UserBubble)
    when (row) {
        is GroupRow.User -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            val userBubbleMod = if (row.scheduled) {
                Modifier
                    .clip(bubbleShape)
                    .background(ConduitColors.CardFill, bubbleShape)
                    .border(0.5.dp, ConduitColors.CardStroke, bubbleShape)
            } else {
                Modifier
                    .clip(bubbleShape)
                    .background(
                        Brush.linearGradient(listOf(ConduitColors.UserBubble, ConduitColors.UserBubbleShade)),
                        bubbleShape,
                    )
            }
            Column(userBubbleMod.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (row.scheduled) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(bottom = 3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = ConduitColors.Scheduled,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(tr("Scheduled job"), color = ConduitColors.Scheduled, style = MaterialTheme.typography.labelSmall)
                    }
                }
                MarkdownContent(
                    content = row.text,
                    mentionMembers = members,
                    mentionColor = if (row.scheduled) ConduitColors.Accent else ConduitColors.OnUserBubble,
                    usesAccentSurface = true,
                    textColor = if (row.scheduled) ConduitColors.TextPrimary else ConduitColors.OnUserBubble,
                    messageKey = "$roomKey:${row.key}",
                )
            }
            RoomMessageActionTrigger(rowKey = row.key, text = row.text)
        }
        is GroupRow.Member -> {
            val member = row.event.actor.memberIn(members)
            val bot = rosterBot(member, roster)
            // Another gateway's bot names files on its own host, so its tags stay text (iOS `GroupRoomTurns.localProfile`).
            // Only an id proves the sender: a peer that left may be named like one of our profiles.
            val profile = member?.takeIf { !it.isPeer && it.memberId.equals(row.event.actor.id.trim(), true) }
                ?.profile?.trim()?.takeIf { it.isNotEmpty() }
            val files = remember(filesOf, profile) { profile?.let(filesOf) }
            val isLead = !leadMemberId.isNullOrBlank() &&
                member != null &&
                !member.memberId.isNullOrBlank() &&
                member.memberId.equals(leadMemberId, ignoreCase = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (bot != null) BotPictureFace(bot, size = 30.dp, pictures = pictures) else InitialFace(row.author, 30.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = row.author,
                            color = ConduitColors.TextSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (isLead) {
                            Icon(
                                imageVector = Icons.Rounded.WorkspacePremium,
                                contentDescription = tr("Lead bot"),
                                tint = ConduitColors.Attention,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        RoomMessageActionTrigger(rowKey = row.key, text = row.text)
                    }
                    ConduitSettingsCard(cornerRadius = ConduitRadius.GlassSurface) {
                        CompositionLocalProvider(LocalReplyFiles provides files) {
                            MarkdownContent(
                                content = row.text,
                                mentionMembers = members,
                                mentionColor = ConduitColors.Accent,
                                textColor = ConduitColors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                messageKey = "$roomKey:${row.key}",
                                // Only this user's own bots may offer apps; a peer's bot is someone else's
                                // agent, and an author missing from the roster can't be shown to be ours.
                                allowMiniApps = member != null && !member.isPeer,
                                miniAppProfile = bot?.name ?: member?.profile,
                                allowFileCards = true,
                            )
                        }
                    }
                }
            }
        }
        is GroupRow.Caption -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = row.text,
                color = ConduitColors.TextTertiary,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
            )
            if (row.turnLimit && pause != null) {
                Spacer(Modifier.height(6.dp))
                ConduitAccentButton(
                    label = tr("Continue"),
                    icon = Icons.Rounded.PlayArrow,
                    style = AccentButtonStyle.TONAL,
                    enabled = !continuing,
                    onClick = { onContinue(pause.discussionEventId) },
                )
            }
        }
        is GroupRow.Notice -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = row.text,
                color = ConduitColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ConduitColors.CardFill, CircleShape)
                    .border(0.5.dp, ConduitColors.CardStroke, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun RoomMessageActionTrigger(rowKey: String, text: String) {
    val view = LocalView.current
    val context = LocalContext.current
    var menuOpen by remember(rowKey) { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    menuOpen = true
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = tr("More"),
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        ConduitDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(tr("Copy")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = conduitMenuItemColors(),
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Message", SpokenText.copyMarkdown(text)))
                    Haptics.success(view)
                    menuOpen = false
                },
            )
        }
    }
}

@Composable
private fun GroupApprovalCard(
    approval: GroupPendingApproval,
    who: String,
    enabled: Boolean,
    onAnswer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ConduitChatCard(
        cornerRadius = ConduitRadius.ChatCard,
        tint = ConduitColors.Attention.copy(alpha = 0.08f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = ConduitColors.Attention,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = trf("%s needs approval", who),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp,
                    ),
                    color = ConduitColors.Attention,
                )
            }
            if (approval.description.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = tr(approval.description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextPrimary,
                    )
                }
            }
            if (approval.command.isNotBlank()) {
                SelectionContainer {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ConduitColors.TextPrimary.copy(alpha = 0.06f))
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    ) {
                        Text(
                            text = approval.command,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = ConduitColors.TextPrimary,
                        )
                    }
                }
            }
            if (enabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (approval.allows("once")) {
                        ConduitAccentButton(
                            label = tr("Allow once"),
                            icon = Icons.Rounded.PlayArrow,
                            style = AccentButtonStyle.PRIMARY,
                            onClick = { onAnswer("once") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (approval.allows("deny")) {
                        ConduitAccentButton(
                            label = tr("Deny"),
                            icon = Icons.Rounded.Close,
                            style = AccentButtonStyle.DESTRUCTIVE,
                            onClick = { onAnswer("deny") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

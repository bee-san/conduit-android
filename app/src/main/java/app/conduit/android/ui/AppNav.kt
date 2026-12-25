package app.conduit.android.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.conduit.android.ConduitApp
import app.conduit.android.calls.AnsweredCall
import app.conduit.android.calls.ConduitCallManager
import app.conduit.android.computer.ComputerLink
import app.conduit.android.computer.ComputerLinkBus
import app.conduit.android.computer.ComputerMailbox
import app.conduit.android.computer.ComputerPairing
import app.conduit.android.computer.DesktopOffer
import app.conduit.android.launch.BotLinkBus
import app.conduit.android.launch.AgentWidgetOpenBus
import app.conduit.android.launch.CallBotAction
import app.conduit.android.launch.CallBotBus
import app.conduit.android.launch.CallBotLaunchResult
import app.conduit.android.launch.CallBotPlan
import app.conduit.android.launch.CallBotPrepareResult
import app.conduit.android.launch.ActiveChatSnapshot
import app.conduit.android.launch.ChatIndex
import app.conduit.android.launch.ConduitBotLink
import app.conduit.android.launch.ConduitSessionLink
import app.conduit.android.launch.NewChatLinkBus
import app.conduit.android.launch.ScreenQuestionChatHandoff
import app.conduit.android.launch.ScreenQuestionPolicy
import app.conduit.android.launch.ScreenQuestionRequest
import app.conduit.android.data.ConnectionSetupHandoff
import app.conduit.android.launch.SessionLinkBus
import app.conduit.android.launch.VoiceSettingsLinkBus
import app.conduit.android.launch.ShareDraftBus
import app.conduit.android.launch.SharedPictureKind
import app.conduit.android.launch.ThingLookupBus
import app.conduit.android.launch.WidgetLaunchBus
import app.conduit.android.launch.WidgetLaunchLink
import app.conduit.android.proto.Parse
import app.conduit.android.data.AttachmentStaging
import app.conduit.android.data.BotCategoryOps
import app.conduit.android.data.BotChatGateway
import app.conduit.android.data.BotChatOpener
import app.conduit.android.data.BotOrderSync
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.ChatMutesApi
import app.conduit.android.data.Credentials
import app.conduit.android.data.DiagLog
import app.conduit.android.data.HiddenChatSources
import app.conduit.android.data.InstallationId
import app.conduit.android.data.ModelPickerPrefs
import app.conduit.android.data.ProviderInfo
import app.conduit.android.data.SessionManagement
import app.conduit.android.data.tr
import app.conduit.android.net.AuthError
import app.conduit.android.net.SocketState
import app.conduit.android.proto.BotProfile
import app.conduit.android.push.ChatAlternateIds
import app.conduit.android.push.ChatReplyHandoff
import app.conduit.android.push.NotificationActions
import app.conduit.android.push.PushTap
import app.conduit.android.push.PushTapBus
import app.conduit.android.push.VisibleChat
import app.conduit.android.push.WaitingApprovalHandoff
import app.conduit.android.push.WaitingChatOpen
import app.conduit.android.ui.work.BotWorkSettingsController
import app.conduit.android.ui.work.BotWorkSettingsScreen
import app.conduit.android.voice.ChatViewModelOwner
import app.conduit.android.voice.VOICE_LOG_TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Navigation host. All ViewModels created via `viewModel(factory=…)`, scoped to their nav entry. */
@Composable
fun AppNav(
    app: ConduitApp,
    startSignedIn: Boolean = false,
) {
    val connection = app.conduitConnection
    val nav = rememberNavController()
    val navScope = rememberCoroutineScope()
    val pluginCaps by connection.pluginCapabilities.collectAsStateWithLifecycle()
    // Backing out of a workstream chat on a wide screen (or tapping a session-less workstream
    // notification) re-opens the coordinating Bot Chat with its Work panel expanded (15s TTL).
    var botChatOpensWithWork by remember { mutableStateOf<BotChatOpensWithWork?>(null) }

    var openBotChatJob by remember { mutableStateOf<Job?>(null) }

    val openBotChat: (profile: String, openWorkPanel: Boolean) -> Unit = openBotChat@{ targetProfile, openWorkPanel ->
        if (openBotChatJob?.isActive == true) return@openBotChat
        val trimmed = targetProfile.trim()
        botChatOpensWithWork = if (openWorkPanel && trimmed.isNotEmpty()) {
            BotChatOpensWithWork(profile = trimmed, atMs = System.currentTimeMillis())
        } else {
            null
        }
        if (trimmed.isNotEmpty()) {
            val originEntryId = nav.currentBackStackEntry?.id
            openBotChatJob = navScope.launch {
                val botChatId = resolveBotChatForWorkstream(connection, trimmed)
                if (originEntryId != null && nav.currentBackStackEntry?.id != originEntryId) {
                    return@launch
                }
                val previous = nav.previousBackStackEntry
                val prevRoute = previous?.destination?.route
                val prevStored = previous?.arguments?.getString(ARG_STORED)
                val prevProfile = ChatStoredRoute.profile(previous?.arguments?.getString(ARG_PROFILE))
                when (
                    val action = resolveWorkstreamBackAction(
                        targetProfile = trimmed,
                        botChatId = botChatId,
                        previousRoute = prevRoute,
                        previousStored = prevStored,
                        previousProfile = prevProfile,
                    )
                ) {
                    WorkstreamBackAction.Pop -> nav.popBackStack()
                    is WorkstreamBackAction.ReplaceWithBotChat -> {
                        if (nav.popBackStack()) {
                            nav.navigate(action.route)
                        } else {
                            nav.navigate(action.route) {
                                popUpTo(0) { inclusive = true }
                            }
                        }
                    }
                }
            }
        } else {
            nav.popBackStack()
        }
    }

    val currentRoute by nav.currentBackStackEntryAsState()
    val pendingLink by ConnectLinkBus.pending.collectAsStateWithLifecycle()
    // Asked again on each screen, for a link that came while a computer's dashboards had the sign-in screen.
    LaunchedEffect(pendingLink, currentRoute?.destination?.route) {
        if (pendingLink != null && nav.currentDestination?.route != ROUTE_SIGNIN) {
            nav.navigate(ROUTE_SIGNIN) { launchSingleTop = true }
        }
    }

    // A notification's tap opens the chat it names, once the app is signed in
    // (iOS routes a push's target to its conversation).
    val pendingTap by PushTapBus.pending.collectAsStateWithLifecycle()

    // Conduit for desktop's codes. Sign In from Your Computer is part of sign-in; Pair a Computer
    // names the saved dashboards, so its code waits until the app is signed in, as on iOS.
    val pendingComputerLink by ComputerLinkBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingComputerLink, currentRoute?.destination?.route) {
        val link = pendingComputerLink ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        nav.navigate(if (link.kind == ComputerLink.Kind.Pair) ROUTE_PAIR_COMPUTER else ROUTE_SIGNIN) { launchSingleTop = true }
    }

    val answeredCall by ConduitCallManager.answeredCall.collectAsStateWithLifecycle()
    var callEntryId by remember(answeredCall) { mutableStateOf<String?>(null) }
    LaunchedEffect(answeredCall, currentRoute != null) {
        val call = answeredCall ?: return@LaunchedEffect
        val session = call.sessionId ?: return@LaunchedEffect
        if (!call.isLive || currentRoute?.destination?.route == ROUTE_SIGNIN) {
            ConduitCallManager.closeVoice(call)
            return@LaunchedEffect
        }
        if (currentRoute == null) return@LaunchedEffect
        // Already talking: a rotated screen stays where it is.
        if (app.liveCalls.current?.answered === call) return@LaunchedEffect
        val defaultProfile = connection.savedCredentials()?.profile
        val targetProfile = ChatStoredRoute.profile(call.ring.profile) ?: defaultProfile
        fun matchesCall(entry: NavBackStackEntry?): Boolean =
            entry?.destination?.route == ROUTE_CHAT_STORED &&
                entry.arguments?.getString(ARG_STORED) == session &&
                (ChatStoredRoute.profile(entry.arguments?.getString(ARG_PROFILE)) ?: defaultProfile) == targetProfile
        try {
            if (!matchesCall(nav.currentBackStackEntry)) {
                nav.navigate(ChatStoredRoute.build(Uri.encode(session), call.ring.profile)) { launchSingleTop = true }
            }
            callEntryId = nav.currentBackStackEntry?.takeIf(::matchesCall)?.id
            if (callEntryId == null) ConduitCallManager.closeVoice(call)
        } catch (_: IllegalArgumentException) {
            ConduitCallManager.closeVoice(call)
        }
    }
    LaunchedEffect(currentRoute?.id, callEntryId) {
        if (callEntryId != null && nav.currentBackStackEntry?.id != callEntryId) {
            // A live call goes on in its bar when its chat is left; any other ends here.
            val goesOn = app.liveCalls.current?.let { it.answered === answeredCall && it.canMinimise } == true
            if (!goesOn) answeredCall?.let(ConduitCallManager::closeVoice)
        }
    }
    // The running call's sheet is in its chat: back there, with the call's own view model.
    val returnToCall: () -> Unit = {
        app.liveCalls.current?.let { call ->
            app.liveCalls.restore()
            // Always a new entry: one on top for the same chat may have a view model from before the call.
            if (app.liveCalls.chatOnScreen !== call.viewModel) nav.navigate(ChatStoredRoute.build(call.chatId, call.profile))
        }
    }
    val returnRequested by app.liveCalls.returnRequested.collectAsStateWithLifecycle()
    LaunchedEffect(returnRequested, currentRoute != null) {
        if (!returnRequested || currentRoute == null) return@LaunchedEffect
        app.liveCalls.returnRequested.value = false
        // Its sheet is still up when nobody put it away.
        if (app.liveCalls.current?.isMinimised == true) returnToCall()
    }
    val hasActiveCall = { ConduitCallManager.hasActiveCall(app) || VoiceLaunch.active }
    // Leaves the outgoing dashboard without marking it signed out (matches SessionsViewModel.switchDashboard).
    fun openSavedDashboard(id: String, credentials: Credentials) {
        app.dashboardRegistry.setActive(null)
        app.connection.signOut()
        app.dashboardRegistry.setActive(id)
        app.connection.resumeSaved(credentials)
    }
    var tapHeldByCall by remember { mutableStateOf<PushTap?>(null) }
    LaunchedEffect(pendingTap, currentRoute?.destination?.route) {
        val tap = pendingTap ?: return@LaunchedEffect
        if (currentRoute?.destination?.route == null || currentRoute?.destination?.route == ROUTE_SIGNIN) return@LaunchedEffect
        DiagLog.record("push", "tap surface=${pushTapSurface(tap)}")
        // A Reply's words outlive the tap: the chat's screen takes them once,
        // after it opens (iOS hands them to the chat its route opened).
        tap.reply?.let { ChatReplyHandoff.put(tap.sessionId, it) }
        // Phone change notification tap: run a sync pass immediately so the confirmation card appears.
        if (tap.type == "phone.changes") {
            app.phoneSyncController.onPhoneChangesPush()
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // Direct Pulse tap or Pulse quiet-retry tap opens the Pulse screen directly.
        if (NotificationActions.isPulseType(tap.type)) {
            nav.navigate(pulseRoute(showSettings = false)) { launchSingleTop = true }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // An Inbox feed report opens itself, on the dashboard it came from.
        if (tap.type == "feed.report") {
            if (hasActiveCall()) {
                if (tapHeldByCall != tap) Toast.makeText(app, tr("This report opens when the call ends."), Toast.LENGTH_LONG).show()
                tapHeldByCall = tap
                while (hasActiveCall()) delay(1_000)
            }
            val outcome = resolveFeedTap(
                tap = tap,
                signedInDashboardId = app.pushService.signedInDashboardId(),
                savedDashboards = app.dashboardRegistry.dashboards(),
                idOf = { app.pushService.dashboardIdOf(it.baseUrl) },
                needsUnlock = app.appLock::needsUnlock,
                requestUnlock = { app.appLock.lockIfNeeded(it) },
                switchDashboard = { entry, credentials -> openSavedDashboard(entry.id, credentials) },
            )
            when (outcome) {
                FeedTapOutcome.AwaitingUnlock -> return@LaunchedEffect
                is FeedTapOutcome.CannotOpen -> Toast.makeText(app, outcome.message, Toast.LENGTH_LONG).show()
                is FeedTapOutcome.Open -> nav.openFeedTap(outcome)
            }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // Linked Room invite opens the home surface.
        if (tap.type == "room.invite") {
            nav.navigate(ROUTE_SESSIONS) { launchSingleTop = true }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // A room's notification opens the room itself, not the member chat the payload also names.
        val roomRoute = roomTapRoute(tap)
        if (roomRoute != null) {
            nav.navigate(roomRoute) { launchSingleTop = true }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // A reply Pulse pushed from its own chat opens the Pulse screen,
        // where it is a card (iOS `opensPulseScreen`); decisions, calls and
        // answered replies still open the chat.
        if (tap.mightOpenPulseScreen) {
            val page = try {
                connection.pulseApi()?.feed(proposals = false, looks = false)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                null
            }
            if (tap.isPulseHomeReply(page?.homeChatId, page?.profile)) {
                nav.navigate(pulseRoute(showSettings = false)) { launchSingleTop = true }
                PushTapBus.consume()
                return@LaunchedEffect
            }
        }
        // Bot-workstream notification/wait routing (matching iOS `AppState+OpenChat` & `NeedsYou`):
        // - When `tap.sessionId` names the workstream's own session, open it directly without
        //   `launchSingleTop` (so Back returns to Bot Chat) and with `revealsCard = false`,
        //   skipping catalog refresh (`shouldSkipCatalogRefreshForOpen`).
        // - When no workstream session ID is present, open the coordinating Bot Chat with
        //   `BotChatOpensWithWork(profile)` so the Work panel opens automatically.
        val workstreamDecision = resolveWorkstreamPushDecision(
            tap = tap,
            botWorkStore = app.botWorkStore,
            resolveBotChat = { prof -> resolveBotChatForWorkstream(connection, prof) },
        )
        if (workstreamDecision != null) {
            when (workstreamDecision) {
                is WorkstreamPushDecision.OpenWorkstreamSession -> {
                    if (tap.alternateSessionIds.isNotEmpty()) {
                        ChatAlternateIds.put(tap.sessionId, tap.alternateSessionIds)
                    }
                    // Keep inline fallback for approval pushes if resume returns not_found,
                    // while keeping `approvalTap = false` (`revealsCard = false`).
                    if (tap.type == "approval.needed" || tap.hasDecision) {
                        val inlineApproval = NotificationActions.waitingApproval(tap, tap.sessionId)
                        if (inlineApproval != null) {
                            WaitingApprovalHandoff.put(
                                tap.sessionId,
                                WaitingChatOpen(approval = inlineApproval, approvalTap = false),
                            )
                        }
                    }
                    nav.navigate(workstreamDecision.route)
                }
                is WorkstreamPushDecision.OpenBotChatWithWorkPanel -> {
                    botChatOpensWithWork = BotChatOpensWithWork(
                        profile = workstreamDecision.profile,
                        atMs = System.currentTimeMillis(),
                    )
                    nav.navigate(workstreamDecision.route) { launchSingleTop = true }
                }
                WorkstreamPushDecision.OpenHomeSurface -> {
                    nav.navigate(ROUTE_SESSIONS) { launchSingleTop = true }
                }
            }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // Room-only surface tap with no chat id opens the home surface.
        if (tap.sessionId == NotificationActions.SURFACE_SESSION_ID) {
            nav.navigate(ROUTE_SESSIONS) { launchSingleTop = true }
            PushTapBus.consume()
            return@LaunchedEffect
        }
        // A wait named by several ids hands its alternates to ChatViewModel so
        // fallback runs once on resume (and across a cold-launch reconnect, issue #145).
        if (tap.alternateSessionIds.isNotEmpty()) {
            ChatAlternateIds.put(tap.sessionId, tap.alternateSessionIds)
        }
        // An approval tap also hands its inline card (when the tap carries a
        // decision/command) so an exhausted resume chain still leaves the
        // approval answerable in the opened chat (#145).
        val approvalTap = tap.type == "approval.needed" || tap.hasDecision
        val inlineApproval = NotificationActions.waitingApproval(tap, tap.sessionId)
        if (approvalTap || inlineApproval != null) {
            WaitingApprovalHandoff.put(
                tap.sessionId,
                WaitingChatOpen(approval = inlineApproval, approvalTap = approvalTap),
            )
        }
        val skipCatalogRefresh = SessionManagement.shouldSkipCatalogRefreshForOpen(tap.sessionId, app.botWorkStore)
        if (skipCatalogRefresh) {
            nav.navigate(ChatStoredRoute.build(tap.sessionId, tap.profile))
        } else {
            nav.navigate(ChatStoredRoute.build(tap.sessionId, tap.profile)) { launchSingleTop = true }
        }
        PushTapBus.consume()
    }
    val profile = app.credentialStore.load()?.profile

    // The home-screen widget, a launcher shortcut or a conduit://widget link
    // (iOS `WidgetLaunchCoordinator`): open, resume a chat, a new chat, or talk,
    // switching to the link's saved workspace when needed. Held until signed in.
    // An agent-built widget's page, opened from its title or a conduit://widget-agent link.
    val agentWidgetId by AgentWidgetOpenBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(agentWidgetId, currentRoute?.destination?.route) {
        val id = agentWidgetId ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        AgentWidgetOpenBus.consume()
        nav.navigate("widget-agent/$id") { launchSingleTop = true }
    }

    val launchLink by WidgetLaunchBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(launchLink, currentRoute?.destination?.route) {
        val link = launchLink ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        when (
            val outcome = resolveWidgetLaunch(
                link = link,
                currentRoute = route,
                activeDashboardId = app.dashboardRegistry.activeId(),
                credentialsForDashboard = { app.dashboardRegistry.entry(it)?.credentials() },
                currentCredentials = { connection.savedCredentials() ?: app.credentialStore.load() },
                needsUnlock = app.appLock::needsUnlock,
                requestUnlock = { app.appLock.lockIfNeeded(it) },
                switchDashboard = ::openSavedDashboard,
                switchProfile = connection::switchProfile,
                saveCredentials = app.credentialStore::save,
                currentChatProfile = when (route) {
                    ROUTE_CHAT_STORED -> ChatStoredRoute.profile(currentRoute?.arguments?.getString(ARG_PROFILE))
                    ROUTE_CHAT_IN_FOLDER -> currentRoute?.arguments?.getString(ARG_PROFILE)?.ifBlank { null }
                    ROUTE_CHAT_NEW_PROFILED -> ChatStoredRoute.profile(currentRoute?.arguments?.getString(ARG_PROFILE))
                    else -> null
                },
            )
        ) {
            WidgetLaunchOutcome.AwaitingUnlock -> return@LaunchedEffect
            WidgetLaunchOutcome.Ignore -> Unit
            is WidgetLaunchOutcome.OpenStoredChat -> nav.navigate(
                ChatStoredRoute.build(outcome.reference.sessionId, outcome.reference.scopeProfile),
            ) { launchSingleTop = true }
            is WidgetLaunchOutcome.OpenNewChat -> {
                if (outcome.requestVoice) VoiceLaunch.request(outcome.voiceProfile, outcome.voiceDashboardId)
                nav.navigate(ROUTE_CHAT_NEW) {
                    if (route == ROUTE_CHAT_NEW) popUpTo(ROUTE_CHAT_NEW) { inclusive = true } else launchSingleTop = true
                }
            }
            WidgetLaunchOutcome.VoiceInCurrentChat -> VoiceLaunch.requests.tryEmit(Unit)
        }
        WidgetLaunchBus.consume()
    }

    // Call a Bot: conduit://widget/v1/call?profile=…, or Assistant CALL_BOT.
    // Consumed once if fresh before suspending, then gated behind explicit confirmation.
    val signedInRoute = currentRoute?.destination?.route.let { it != null && it != ROUTE_SIGNIN }
    var pendingCallBot by remember { mutableStateOf<CallBotPlan?>(null) }
    var startingCallBot by remember { mutableStateOf(false) }
    fun showCallBotError(alreadyInCall: Boolean) {
        val msg = if (alreadyInCall) tr("There's already a call on. End it, then call again.")
        else tr("Conduit couldn't start the call. Try again.")
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(signedInRoute) {
        if (!signedInRoute) {
            pendingCallBot = null
            startingCallBot = false
            return@LaunchedEffect
        }
        CallBotBus.pending.filterNotNull().collectLatest { queued ->
            when (
                val outcome = CallBotAction.prepareQueued(
                    queued = queued,
                    connection = connection,
                    credentialStore = app.credentialStore,
                    fallbackProfiles = app.pushStore.directKnownProfiles,
                    activeCall = hasActiveCall,
                )
            ) {
                null -> Unit
                is CallBotPrepareResult.Ready -> if (!startingCallBot) pendingCallBot = outcome.plan
                CallBotPrepareResult.AlreadyInCall -> showCallBotError(alreadyInCall = true)
                CallBotPrepareResult.Failed -> showCallBotError(alreadyInCall = false)
            }
        }
    }
    pendingCallBot?.let { plan ->
        CallBotConfirmDialog(
            plan = plan,
            starting = startingCallBot,
            onCancel = { pendingCallBot = null },
            onConfirm = {
                if (startingCallBot) return@CallBotConfirmDialog
                startingCallBot = true
                navScope.launch {
                    val outcome = try {
                        CallBotAction.confirm(connection, app.credentialStore, plan, activeCall = hasActiveCall)
                    } finally {
                        startingCallBot = false
                    }
                    if (pendingCallBot == plan) pendingCallBot = null
                    when (outcome) {
                        is CallBotLaunchResult.Started -> {
                            val route = nav.currentDestination?.route
                            if (route == null || route == ROUTE_SIGNIN) return@launch
                            VoiceLaunch.request(outcome.profile, app.dashboardRegistry.activeId())
                            nav.navigate(ROUTE_CHAT_NEW) {
                                if (route == ROUTE_CHAT_NEW) popUpTo(ROUTE_CHAT_NEW) { inclusive = true } else launchSingleTop = true
                            }
                        }
                        CallBotLaunchResult.AlreadyInCall -> showCallBotError(alreadyInCall = true)
                        CallBotLaunchResult.Failed -> showCallBotError(alreadyInCall = false)
                    }
                }
            },
        )
    }

    // A conduit://session link (#167): another app's intent or an "Open Wn"
    // tap in a chat opens that chat in its own profile, as a notification tap
    // does, but without the tap's approval or alternate-id handoffs. Held
    // until the app is signed in. Workstream sessions skip catalog refresh
    // (`SessionManagement.shouldSkipCatalogRefreshForOpen`) and resume directly.
    val sessionLink by SessionLinkBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(sessionLink, currentRoute?.destination?.route) {
        if (sessionLink == null) return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        val onScreen = currentRoute?.takeIf { route == ROUTE_CHAT_STORED }?.arguments?.getString(ARG_STORED)
        // No launchSingleTop here: the Bot Chat and the workstream share
        // chat/{stored}, so singleTop would replace the Bot Chat's entry
        // with the workstream's and Back would no longer return to it.
        openSessionLink(
            onScreenStored = onScreen,
            botWorkStore = app.botWorkStore,
            onAlreadyOnScreen = { link ->
                dispatchAlreadyOnScreenVoiceLaunch(link, app.dashboardRegistry.activeId())
            },
        ) { nav.navigate(it) }
    }

    // A conduit://bot/<profile> link (matching iOS `ConduitAppLink.bot(profile:)`):
    // resolves the bot's canonical Bot Chat and opens it once signed in.
    val botLink by BotLinkBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(botLink, currentRoute?.destination?.route) {
        val link = botLink ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        val resolved = resolveLinkedBotChat(connection, link.profile)
        if (resolved != null) {
            val (botChatId, resolvedProfile) = resolved
            val onScreen = currentRoute?.takeIf { route == ROUTE_CHAT_STORED }?.arguments?.getString(ARG_STORED)
            if (botChatId != onScreen) {
                nav.navigate(ChatStoredRoute.build(botChatId, resolvedProfile))
            }
        }
        BotLinkBus.consume()
    }

    // A conduit://settings/voice link in a chat opens Voice settings over it, so Back returns there.
    val voiceSettingsLink by VoiceSettingsLinkBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(voiceSettingsLink, signedInRoute) {
        if (!voiceSettingsLink || !signedInRoute) return@LaunchedEffect
        nav.navigate(ROUTE_VOICE_SETTINGS) { launchSingleTop = true }
        VoiceSettingsLinkBus.consume()
    }

    // A conduit://new?profile=<name> handoff keeps the requested profile local
    // to the new chat route without switching shared connection credentials.
    val newChatProfile by NewChatLinkBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(newChatProfile, currentRoute?.destination?.route) {
        val targetProfile = newChatProfile ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        nav.navigate(chatNewRoute(targetProfile)) {
            if (route == ROUTE_CHAT_NEW_PROFILED) popUpTo(ROUTE_CHAT_NEW_PROFILED) { inclusive = true }
            else launchSingleTop = true
        }
        NewChatLinkBus.consume()
    }

    // Something shared from another app waits in a new chat's composer; nothing
    // is sent (iOS puts a Chat-about-it share in the composer).
    val shareWaiting by ShareDraftBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shareWaiting, currentRoute?.destination?.route) {
        val share = shareWaiting ?: return@LaunchedEffect
        val route = currentRoute?.destination?.route
        if (route == null || route == ROUTE_SIGNIN) return@LaunchedEffect
        // Words for a dashboard left since reach no other one.
        if (share.dashboard != null && share.dashboard != app.pushService.signedInDashboardId()) {
            ShareDraftBus.take()
            return@LaunchedEffect
        }
        if (share.profile == null) {
            if (route != ROUTE_CHAT_NEW) nav.navigate(ROUTE_CHAT_NEW) { launchSingleTop = true }
        } else if (route != ROUTE_CHAT_NEW_PROFILED || ChatStoredRoute.profile(currentRoute?.arguments?.getString(ARG_PROFILE)) != share.profile) {
            nav.navigate(chatNewRoute(share.profile)) {
                if (route == ROUTE_CHAT_NEW_PROFILED) popUpTo(ROUTE_CHAT_NEW_PROFILED) { inclusive = true }
            }
        }
    }

    // Assistant GET_THING fallback when launched with thingName extra and no shortcut URI.
    val appSocketState by connection.state.collectAsStateWithLifecycle()
    val pendingThing by ThingLookupBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingThing, signedInRoute, appSocketState) {
        val query = pendingThing ?: return@LaunchedEffect
        if (!signedInRoute) return@LaunchedEffect
        val cached = app.chatShortcuts.resolveThingName(query)
        val entry = cached ?: run {
            if (appSocketState != SocketState.Open) return@LaunchedEffect
            ChatIndex.contextFor(
                connection.savedCredentials() ?: app.credentialStore.load(),
                app.dashboardRegistry.active(),
            )?.let { ctx ->
                val bots = try {
                    connection.botRoster()?.bots.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
                val sessions = try {
                    connection.sessions()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
                ChatIndex.matchThingName(query, ChatIndex.build(ctx, sessions = sessions, bots = bots))
            }
        }
        entry?.uri?.let { uri ->
            WidgetLaunchLink.parse(uri)?.let { WidgetLaunchBus.set(it) }
                ?: ConduitSessionLink.parse(uri)?.let { SessionLinkBus.set(it) }
                ?: ConduitBotLink.parse(uri)?.let { BotLinkBus.set(it) }
        }
        ThingLookupBus.consume()
    }

    // Why a parked screenshot is still waiting; gone once it is taken.
    var screenshotNotice by remember { mutableStateOf<String?>(null) }

    // Ask Hermes About Screen: routes an incoming or parked screenshot once signed in and connected.
    suspend fun routeScreenQuestion(request: ScreenQuestionRequest, resumingParked: Boolean) {
        screenshotNotice = null // It was about an earlier screenshot, or about this one's wait.
        fun toast(msg: String) = Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        val activeDashboardId = app.dashboardRegistry.activeId()
        fun isStillValid(): Boolean = app.screenQuestions.canRetainInFlight(
            request = request,
            expectedDashboardId = activeDashboardId,
            currentDashboardId = app.dashboardRegistry.activeId(),
            signedIn = connection.savedCredentials() != null,
        )
        if ((request.dashboardId != null && request.dashboardId != activeDashboardId) || !isStillValid()) {
            AttachmentStaging.delete(request.attachment)
            return
        }
        var switchedProfile = false
        var attached = false
        val currentCreds = connection.savedCredentials() ?: app.credentialStore.load()
        val currentProfile = currentCreds?.profile?.ifBlank { "default" } ?: "default"
        val requestedProfile = request.profile?.trim()?.ifEmpty { null }
        try {
            // Never switch profiles automatically for untrusted external callers.
            if (!request.untrustedExternal && requestedProfile != null && !requestedProfile.equals(currentProfile, ignoreCase = true)) {
                if (hasActiveCall()) {
                    toast(tr("A call is running, so the screenshot is in this profile, not the one the shortcut asked for."))
                } else if (currentCreds != null) {
                    val target = currentCreds.copy(profile = requestedProfile)
                    val ok = try {
                        connection.switchProfile(target)
                        app.credentialStore.save(target)
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                    if (ok) switchedProfile = true
                    else toast(tr("Conduit could not open the profile the shortcut asked for, so the screenshot is in this one."))
                }
            }
            if (!isStillValid()) {
                AttachmentStaging.delete(request.attachment)
                return
            }

            val routeNow = nav.currentDestination?.route.orEmpty()
            // A call in its bar is what the picture is for: it goes to that chat, and the sheet comes back.
            val callInBar = app.liveCalls.current?.takeIf { it.isMinimised }
            val openChat = callInBar?.openChat() ?: app.screenQuestions.activeChat?.takeIf { isChatRoute(routeNow) }
            val voiceActive = VoiceLaunch.active
            val continues = ScreenQuestionPolicy.shouldContinueOpenChat(
                request = request,
                hasOpenChat = openChat != null,
                switchedProfile = switchedProfile,
                resumingParked = resumingParked,
                voiceActive = voiceActive,
                activeSinceMs = app.screenQuestions.activeSinceMs,
                leftForegroundAtMs = app.screenQuestions.leftForegroundAtMs,
            )
            val openChatIsEmpty = openChat != null && !switchedProfile && !openChat.hasMessages && !openChat.busy
            val inCurrentChat = openChat != null && (continues || openChatIsEmpty)
            val targetId: String
            val targetAliases: Collection<String>
            val targetProfile: String
            val chatBusy: Boolean
            if (inCurrentChat) {
                targetId = openChat.sessionId
                targetAliases = openChat.aliases
                targetProfile = openChat.profile
                chatBusy = openChat.busy
            } else {
                val created = try {
                    connection.createSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                if (!isStillValid()) {
                    AttachmentStaging.delete(request.attachment)
                    return
                }
                targetId = created?.stored?.ifBlank { created.live.orEmpty() }.orEmpty()
                if (targetId.isEmpty()) {
                    app.screenQuestions.park(request, profile = requestedProfile, dashboardId = activeDashboardId)
                    screenshotNotice =
                        tr("Hermes could not start a chat for the screenshot. It's kept and will be attached once Hermes is ready.")
                    return
                }
                targetAliases = listOfNotNull(created?.live, created?.stored)
                targetProfile = connection.savedCredentials()?.profile?.ifBlank { "default" } ?: "default"
                chatBusy = false
            }

            if (!isStillValid()) {
                AttachmentStaging.delete(request.attachment)
                return
            }
            app.screenQuestions.setPending(request.attachment, targetId, activeDashboardId, SharedPictureKind.SCREENSHOT, targetAliases)
            attached = true
            val question = request.question?.trim()?.takeIf { it.isNotEmpty() }
            val voiceActiveNow = VoiceLaunch.active
            // Asked again here: Hermes may have taken longer than the launch window to start the chat.
            val waitsInComposer = resumingParked || ScreenQuestionPolicy.isLate(request, System.currentTimeMillis())
            when {
                question != null -> {
                    val autoSend = ScreenQuestionPolicy.shouldAutoSendQuestion(
                        request = request,
                        resumingParked = waitsInComposer,
                        chatBusy = chatBusy,
                        isSlashCommand = Parse.parseSlashCommand(question) != null,
                    )
                    app.screenQuestions.requestHandoff(
                        ScreenQuestionChatHandoff(
                            sessionId = targetId,
                            prefillText = question.takeUnless { autoSend },
                            autoSendQuestion = question.takeIf { autoSend },
                            focusComposer = !autoSend,
                        ),
                    )
                }
                inCurrentChat && voiceActiveNow -> Unit
                ScreenQuestionPolicy.shouldStartVoice(
                    request = request,
                    resumingParked = waitsInComposer,
                    chatBusy = chatBusy,
                    voiceActive = voiceActiveNow,
                    hasActiveCall = hasActiveCall(),
                ) -> {
                    if (inCurrentChat && VoiceLaunch.requests.subscriptionCount.value > 0) {
                        VoiceLaunch.requests.tryEmit(Unit)
                    } else {
                        VoiceLaunch.request(targetProfile, activeDashboardId)
                    }
                }
                else -> app.screenQuestions.requestHandoff(ScreenQuestionChatHandoff(sessionId = targetId, focusComposer = true))
            }
            if (!inCurrentChat) nav.navigate(ChatStoredRoute.build(targetId, targetProfile)) { launchSingleTop = true }
            else if (callInBar != null) returnToCall()
        } catch (e: CancellationException) {
            if (!attached) {
                app.screenQuestions.settleInterruptedRoute(
                    request = request,
                    profile = requestedProfile,
                    expectedDashboardId = activeDashboardId,
                    currentDashboardId = app.dashboardRegistry.activeId(),
                    signedIn = connection.savedCredentials() != null,
                )
            }
            throw e
        }
    }

    // Collect incoming requests without keying on the flow value itself so taking/clearing
    // `_incoming` never cancels an in-flight `createSession` / `switchProfile` suspension.
    LaunchedEffect(signedInRoute) {
        if (!signedInRoute) return@LaunchedEffect
        app.screenQuestions.incoming.filterNotNull().collectLatest { pending ->
            val taken = app.screenQuestions.takeIncoming(expected = pending) ?: return@collectLatest
            if (connection.state.value != SocketState.Open) {
                val activeDash = app.dashboardRegistry.activeId()
                if (taken.dashboardId != null && taken.dashboardId != activeDash) {
                    AttachmentStaging.delete(taken.attachment)
                } else {
                    app.screenQuestions.park(taken, profile = taken.profile, dashboardId = activeDash)
                }
                return@collectLatest
            }
            routeScreenQuestion(taken, resumingParked = ScreenQuestionPolicy.isLate(taken, System.currentTimeMillis()))
        }
    }

    // Follows the socket (not parked itself) so a failed createSession re-parks cleanly and waits
    // for the next reconnect instead of looping. The socket's own state, not the composed one: that
    // stands still off screen, and a reconnect there would leave the screenshot parked.
    LaunchedEffect(signedInRoute) {
        if (!signedInRoute) return@LaunchedEffect
        connection.state.collectLatest { socket ->
            if (socket != SocketState.Open) return@collectLatest
            val taken = app.screenQuestions.takeParked(app.dashboardRegistry.activeId()) ?: return@collectLatest
            val isLate = ScreenQuestionPolicy.isLate(taken.request, System.currentTimeMillis())
            val isOffScreen = !app.screenQuestions.isForeground
            routeScreenQuestion(taken.request, resumingParked = isLate || isOffScreen)
        }
    }

    // Hermes stayed away for the whole launch window: say where the screenshot is (iOS `screenQuestionFailureMessage`).
    LaunchedEffect(Unit) {
        app.screenQuestions.parked.collectLatest { waiting ->
            if (waiting == null) {
                screenshotNotice = null
                return@collectLatest
            }
            delay(ScreenQuestionPolicy.LAUNCH_WINDOW_MS - (System.currentTimeMillis() - waiting.request.enqueuedAtMs))
            if (connection.state.value == SocketState.Open) return@collectLatest
            screenshotNotice =
                tr("Conduit couldn't reach Hermes. Your screenshot is kept and will be attached to a chat when Hermes is back.")
        }
    }

    // A wake phrase opens the voice conversation where [wakeVoiceTarget] says. Detecting it stopped
    // the listener, so a phrase that opens nothing starts it again.
    LaunchedEffect(Unit) {
        app.wake.detections.collect { startsFresh ->
            val route = nav.currentDestination?.route.orEmpty()
            val credentials = connection.savedCredentials()
            val lastChat = app.voicePrefs.lastChat(credentials?.baseUrl)
            Log.i(VOICE_LOG_TAG, "wake detected route=$route fresh=$startsFresh hasLastChat=${lastChat != null}")
            val destination = when (val target = wakeVoiceTarget(route, startsFresh, lastChat)) {
                WakeVoiceTarget.Ignore -> null
                WakeVoiceTarget.OnScreen -> {
                    // A chat still loading has no screen to take the event: it finds the request once shown.
                    if (VoiceLaunch.requests.subscriptionCount.value > 0) VoiceLaunch.requests.tryEmit(Unit) else VoiceLaunch.request()
                    return@collect
                }
                is WakeVoiceTarget.Chat -> ChatStoredRoute.build(target.stored, target.profile)
                WakeVoiceTarget.NewChat -> ROUTE_CHAT_NEW
                WakeVoiceTarget.BotChat -> {
                    val profile = credentials?.profile?.takeIf { it.isNotBlank() } ?: "default"
                    val botChatId = resolveBotChatForWorkstream(connection, profile)
                    // Signing out, switching dashboard or profile, or opening a chat during the lookup cancels it.
                    val routeNow = nav.currentDestination?.route.orEmpty()
                    val now = connection.savedCredentials()
                    val stillWanted = routeNow.isNotEmpty() && routeNow != ROUTE_SIGNIN && !isChatRoute(routeNow) &&
                        now?.baseUrl == credentials?.baseUrl && now?.profile == credentials?.profile
                    if (!stillWanted) null else botChatId?.let { ChatStoredRoute.build(it, profile) } ?: ROUTE_CHAT_NEW
                }
            }
            if (destination == null) {
                app.wake.refresh()
            } else {
                VoiceLaunch.request()
                nav.navigate(destination)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = nav,
            startDestination = signInStartDestination(startSignedIn),
        ) {
        // --- Sign-in ---
        composable(ROUTE_SIGNIN) {
            // An existing session below this screen (Add Dashboard, or a
            // `conduit://connect` link while signed in) makes this attempt
            // cancellable back to it (#149). A restored sign-in entry that
            // is alone in the back stack (process death on the old trapped
            // screen) is cancellable too while saved credentials exist —
            // cancelling there goes to Sessions — except when
            // the sign-in is here because they were refused
            // (BadCredentials), where returning only bounces straight back.
            // At a true root — fresh install, signed out — there is nothing
            // to return to: the form prefills from the remembered dashboard
            // and Back exits the app as before.
            val hasExistingSessionBelow = nav.previousBackStackEntry != null
            val lastError by connection.lastError.collectAsStateWithLifecycle()
            val canReturnToExistingSession = signInCanReturnToExistingSession(
                previousRoute = nav.previousBackStackEntry?.destination?.route,
                hasSavedCredentials = connection.savedCredentials() != null ||
                    app.credentialStore.load() != null,
                isBadCredentials = lastError == AuthError.BadCredentials ||
                    lastError == AuthError.SessionExpired,
            )
            fun openSessions() {
                // A fresh Sessions on the dashboard just signed in to,
                // whether sign-in was the root or sat above the previous
                // session (a cancelled-or-completed Add Dashboard, #149).
                app.chatShortcuts.refresh()
                nav.navigate(ROUTE_SESSIONS) { popUpTo(0); launchSingleTop = true }
            }

            // Sign In from Your Computer: its list stands in for the form, which then opens once per dashboard.
            val computer: ComputerSignInViewModel = viewModel(
                key = "computer-signin",
                factory = viewModelFactory {
                    initializer {
                        ComputerSignInViewModel(ComputerMailbox(app.httpClient), app.dashboardRegistry, app.appScope) { DesktopOffer(app).retire() }
                    }
                },
            )
            val computerState by computer.state.collectAsStateWithLifecycle()
            val computerHost = computerState.signingIn
            LaunchedEffect(pendingComputerLink, computerHost) {
                // Another code waits until the sign-in under way is done or left.
                pendingComputerLink?.takeIf { it.kind == ComputerLink.Kind.SignIn && computerHost == null }?.let {
                    computer.open(it)
                    ComputerLinkBus.consume()
                }
            }
            if (computerState.link != null && computerHost == null) {
                ComputerSignInScreen(
                    state = computerState,
                    onStart = computer::start,
                    onSignIn = computer::signIn,
                    onClose = {
                        computer.close()
                        if (computerState.signedIn.isNotEmpty()) openSessions() else if (hasExistingSessionBelow) nav.popBackStack()
                    },
                )
                return@composable
            }

            val vm: SignInViewModel = viewModel(
                key = if (computerHost == null) "signin" else "signin-${computerState.attempt}",
                factory = viewModelFactory {
                    initializer {
                        SignInViewModel(
                            connection, OkHttpDashboardAuthSource(app.httpClient), app.credentialStore, app.chatCache,
                            biometricsAvailable = BiometricAuth.isAvailable(app),
                            startEmptyForNewDashboard = hasExistingSessionBelow || computerHost != null,
                        ).apply { computerHost?.let { applyConnectLink(ConnectLink.of(it)) } }
                    }
                },
            )
            val pending by ConnectLinkBus.pending.collectAsStateWithLifecycle()
            LaunchedEffect(pending, computerHost) {
                // A link opened meanwhile waits until the computer's dashboard is done with the form.
                pending?.takeIf { computerHost == null }?.let {
                    vm.applyConnectLink(it)
                    ConnectLinkBus.consume()
                }
            }
            // Guided Connection Setup hands its built address to the field
            // once; the operator confirms with Continue as usual.
            LaunchedEffect(Unit) {
                ConnectionSetupHandoff.take()?.let { vm.applySetupAddress(it.serverURL, it.username, it.password) }
            }
            SignInScreen(
                viewModel = vm,
                onSignedIn = { if (computerHost != null) computer.signedIn() else openSessions() },
                onCancelToExistingSession = if (computerHost != null) {
                    {
                        vm.abandon()
                        computer.cancelSignIn()
                    }
                } else if (canReturnToExistingSession) {
                    {
                        if (nav.previousBackStackEntry != null) {
                            nav.popBackStack()
                        } else {
                            nav.navigate(ROUTE_SESSIONS) {
                                popUpTo(ROUTE_SIGNIN) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }

        // --- Sessions ---
        composable(ROUTE_SESSIONS) {
            val vm: SessionsViewModel = viewModel(
                key = "sessions",
                factory = viewModelFactory {
                    initializer {
                        SessionsViewModel(
                            connection = connection,
                            credentialStore = app.credentialStore,
                            cache = app.chatCache,
                            botWorkStore = app.botWorkStore,
                            botWorkCache = app.botWorkCache,
                            onChatCleared = { chatProfile, sessionId, includeWaiting ->
                                val aliases = app.connection.sessionAliases(sessionId)
                                app.pushNotifier.clearForChat(
                                    profile = chatProfile,
                                    sessionIds = aliases,
                                    workRef = chatWorkRef(app, chatProfile, aliases),
                                    includeWaiting = includeWaiting,
                                )
                                if (includeWaiting) {
                                    app.liveTurnController.clearForChat(aliases)
                                } else {
                                    app.liveTurnController.clearFinishedForChat(aliases)
                                }
                            },
                            onChatListChanged = { rows, pinnedIds -> app.chatShortcuts.updateSessions(rows, pinnedIds) },
                            onBiometricLockChanged = { app.chatShortcuts.refresh() },
                            onListed = { listed -> app.appScope.launch { app.voiceCalls.refresh(listed) } },
                            callSaved = app.voiceCalls.rowSaved,
                            mutesApi = ChatMutesApi(
                                request = { method, path, body ->
                                    val profile = connection.savedCredentials()?.profile ?: "default"
                                    app.connection.dashboardPluginRequest(method, path, profile, emptyList(), body)
                                },
                                profile = { connection.savedCredentials()?.profile ?: "default" },
                            ),
                            categoryStore = app.chatCategories,
                            hiddenSources = HiddenChatSources(HiddenChatSources.prefs(app)) { profile ->
                                BotOrderSync(
                                    request = { method, path, body ->
                                        app.connection.dashboardPluginRequest(method, path, profile, emptyList(), body)
                                    },
                                    installationId = { InstallationId.of(app) },
                                    deviceName = Build.MODEL.orEmpty(),
                                    key = HiddenChatSources.SYNC_KEY,
                                )
                            },
                        )
                    }
                },
            )
            val socketState by connection.state.collectAsStateWithLifecycle()
            val lastError by connection.lastError.collectAsStateWithLifecycle()

            // BadCredentials / SessionExpired -> navigate to Sign-in
            LaunchedEffect(lastError) {
                if (lastError is AuthError.BadCredentials || lastError is AuthError.SessionExpired) {
                    nav.navigate(ROUTE_SIGNIN) { popUpTo(0); launchSingleTop = true }
                }
            }

            SessionsScreen(
                viewModel = vm,
                connection = connection,
                socketState = socketState,
                pushClient = app.pushClient,
                appUpdater = app.appUpdater,
                dashboardUrl = connection.savedCredentials()?.baseUrl ?: app.credentialStore.load()?.baseUrl ?: "",
                // chat route carries data as nav args; open existing chat by STORED id
                onOpenChat = { stored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(stored, chatProfile))
                },
                // "chat/new": VM factory calls createSession()
                onNewChat = { nav.navigate(ROUTE_CHAT_NEW) },
                liveCalls = app.liveCalls,
                onReturnToCall = returnToCall,
                onSignOut = {
                    vm.signOut()
                    nav.navigate(ROUTE_SIGNIN) { popUpTo(0) }
                },
                onProjects = { nav.navigate(ROUTE_PROJECTS) },
                onPulse = { nav.navigate(pulseRoute(showSettings = false)) },
                onPulseSettings = { nav.navigate(pulseRoute(showSettings = true)) },
                onOpenInbox = { nav.navigate(ROUTE_INBOX) },
                onOpenInboxPage = { nav.navigate(it) },
                hermesInboxStore = app.hermesInboxStore,
                // A saved dashboard opened: a fresh Chats list loads from its own sign-in.
                onSwitched = { nav.navigate(ROUTE_SESSIONS) { popUpTo(0) } },
                // Add Dashboard (#149): sign-in goes ON TOP of the live
                // session, never replacing it — Back (or cancelling there)
                // returns to the dashboard that is open now, untouched, and
                // a force-stop mid-attempt relaunches onto that session
                // because nothing was signed out or cleared to get here.
                onAddDashboard = { nav.navigate(ROUTE_SIGNIN) { launchSingleTop = true } },
                // Opening a saved dashboard whose sign-in is gone: it fills
                // the sign-in screen as the root, as before — the previous
                // dashboard was already signed out to switch to it.
                onSignInForSavedDashboard = {
                    nav.navigate(ROUTE_SIGNIN) { popUpTo(0); launchSingleTop = true }
                },
                botWorkStore = app.botWorkStore,
                needsYouStore = app.needsYouStore,
                servesBotWorkstreams = pluginCaps.servesBotWorkstreams,
                onOpenWorkstreamSession = { sessionId, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(sessionId, chatProfile))
                },
                onOpenNeedsYouChat = { sessionId, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(sessionId, chatProfile))
                },
                onOpenGroupRoom = { roomId ->
                    nav.navigate(groupChatsRoute(roomId))
                },
                onOpenBotWorkSettings = { botProfile, botName ->
                    nav.navigate(botWorkSettingsRoute(botProfile, botName))
                },
                onPairComputer = { nav.navigate(ROUTE_PAIR_COMPUTER) { launchSingleTop = true } },
            )
        }

        // --- Pair a Computer (Settings > Connection or Conduit for desktop, or a computer's code) ---
        composable(ROUTE_PAIR_COMPUTER) {
            val vm: PairComputerViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        val saved = app.dashboardRegistry
                        PairComputerViewModel(ComputerMailbox(app.httpClient), ComputerPairing.choices(saved.dashboards(), saved.activeId())) {
                            DesktopOffer(app).retire()
                        }
                    }
                },
            )
            LaunchedEffect(pendingComputerLink) {
                pendingComputerLink?.takeIf { it.kind == ComputerLink.Kind.Pair }?.let {
                    vm.open(it)
                    ComputerLinkBus.consume()
                }
            }
            val context = LocalContext.current
            PairComputerScreen(
                viewModel = vm,
                confirmOwner = {
                    val activity = context.findFragmentActivity()
                    !BiometricAuth.isAvailable(app) ||
                        activity != null && BiometricAuth.authenticate(activity, tr("Confirm it's you to send your sign-ins."))
                },
                onSignInCode = {
                    nav.popBackStack()
                    ComputerLinkBus.set(it)
                },
                onBack = { nav.popBackStack() },
            )
        }

        // --- Projects (plan 2, task 2.7 slice B) ---
        composable(ROUTE_PROJECTS) {
            val vm: ProjectsViewModel = viewModel(
                key = "projects",
                factory = viewModelFactory {
                    initializer { ProjectsViewModel(connection, app.credentialStore, app.botWorkStore, app.chatCategories) }
                },
            )
            ProjectsScreen(
                viewModel = vm,
                onBack = { nav.popBackStack() },
                onOpenChat = { stored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(stored, chatProfile))
                },
                // New conversation on a project's page: a chat that starts in its folder.
                onNewChatIn = { cwd, chatProfile -> nav.navigate(projectChatRoute(cwd, chatProfile)) },
                onNewChat = { nav.navigate(ROUTE_CHAT_NEW) },
            )
        }

        // --- Pulse: what Hermes promised, reports and the morning brief (iOS `V2PulsePage`, a tab there) ---
        composable(
            route = ROUTE_PULSE,
            arguments = listOf(
                navArgument(ARG_SETTINGS) { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            val showSettings = entry.arguments?.getBoolean(ARG_SETTINGS) ?: false
            PulseScreen(
                connection = connection,
                onBack = { nav.popBackStack() },
                onOpenChat = { stored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(stored, chatProfile))
                },
                onNewChat = { nav.navigate(ROUTE_CHAT_NEW) },
                initialShowSettings = showSettings,
                onOpenPhoneSettings = { nav.navigate(ROUTE_PHONE_SETTINGS) { launchSingleTop = true } },
            )
        }

        // --- Settings > Calendar & phone (reachable from Pulse suggestion cards) ---
        composable(ROUTE_PHONE_SETTINGS) {
            PhoneSettingsScreen(
                onBack = { nav.popBackStack() },
                pluginCapabilities = pluginCaps,
            )
        }

        // --- Settings > Voice (from a conduit://settings/voice link in a chat) ---
        composable(ROUTE_VOICE_SETTINGS) {
            VoiceSettingsScreen(onBack = { nav.popBackStack() })
        }

        // --- One agent-built widget's page (#365): preview, edit in chat, permissions, delete ---
        composable(
            route = ROUTE_AGENT_WIDGET,
            arguments = listOf(navArgument(ARG_WIDGET) { type = NavType.StringType }),
        ) { entry ->
            AgentWidgetScreen(
                widgetId = entry.arguments?.getString(ARG_WIDGET).orEmpty(),
                onBack = { nav.popBackStack() },
            )
        }

        // --- Inbox: scheduled-job runs and feeds (iOS `V2InboxFeedsGate`) ---
        feedDestinations(app, nav)
        composable(ROUTE_INBOX) {
            val socketState by connection.state.collectAsStateWithLifecycle()
            InboxHome(
                scheduled = app.hermesInboxStore,
                feeds = app.feedsStore,
                connected = socketState == SocketState.Open,
                onOpenChat = { stored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(stored, chatProfile))
                },
                onNavigate = { nav.navigate(it) },
                onBack = { nav.popBackStack() },
            )
        }

        // --- Chat started in a project's folder (iOS `createNewSession(cwd:inProfile:)`) ---
        composable(
            route = ROUTE_CHAT_IN_FOLDER,
            arguments = listOf(
                navArgument(ARG_CWD) { type = NavType.StringType },
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val cwd = entry.arguments?.getString(ARG_CWD).orEmpty()
            val folderProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty().ifBlank { null }
            val holder = rememberChatOwner(app)
            val vm: ChatViewModel = viewModel(
                viewModelStoreOwner = holder.owner,
                key = "$ROUTE_CHAT_IN_FOLDER:$cwd:$folderProfile",
                factory = chatViewModelFactory {
                    ChatViewModel.forNew(
                        connection = connection,
                        cwd = cwd,
                        profile = folderProfile,
                        cache = app.chatCache,
                        onNotificationEvent = { handleChatNotification(app, it) },
                        screenQuestions = app.screenQuestions,
                        dashboardIdProvider = { app.dashboardRegistry.activeId() },
                        hermesInboxStore = app.hermesInboxStore,
                        categoryStore = app.chatCategories,
                    )
                },
            )
            ChatRoute(
                viewModel = vm,
                owner = holder.owner,
                onReturnToCall = returnToCall,
                connection = connection,
                nav = nav,
                app = app,
                servesBotWorkstreams = pluginCaps.servesBotWorkstreams,
                botChatOpensWithWork = botChatOpensWithWork,
                onConsumeBotChatOpensWithWork = { botChatOpensWithWork = null },
                onOpenBotChat = openBotChat,
            )
        }

        // --- Chat: new chat scoped to an explicit profile "chat/new?profile={profile}" ---
        composable(
            route = ROUTE_CHAT_NEW_PROFILED,
            arguments = listOf(
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val newProfile = ChatStoredRoute.profile(entry.arguments?.getString(ARG_PROFILE))
            val holder = rememberChatOwner(app)
            val vm: ChatViewModel = viewModel(
                viewModelStoreOwner = holder.owner,
                key = "$ROUTE_CHAT_NEW:${newProfile.orEmpty()}",
                factory = chatViewModelFactory {
                    ChatViewModel.forNew(
                        connection = connection,
                        profile = newProfile,
                        cache = app.chatCache,
                        onNotificationEvent = { handleChatNotification(app, it) },
                        screenQuestions = app.screenQuestions,
                        dashboardIdProvider = { app.dashboardRegistry.activeId() },
                        hermesInboxStore = app.hermesInboxStore,
                        categoryStore = app.chatCategories,
                    )
                },
            )
            ChatRoute(
                viewModel = vm,
                owner = holder.owner,
                onReturnToCall = returnToCall,
                connection = connection,
                nav = nav,
                app = app,
                servesBotWorkstreams = pluginCaps.servesBotWorkstreams,
                botChatOpensWithWork = botChatOpensWithWork,
                onConsumeBotChatOpensWithWork = { botChatOpensWithWork = null },
                onOpenBotChat = openBotChat,
                takesShare = true,
            )
        }

        // --- Chat: new chat "chat/new"; VM factory calls createSession() ---
        composable(ROUTE_CHAT_NEW) {
            val holder = rememberChatOwner(app)
            val vm: ChatViewModel = viewModel(
                viewModelStoreOwner = holder.owner,
                key = ROUTE_CHAT_NEW,
                factory = chatViewModelFactory {
                    ChatViewModel.forNew(
                        connection = connection,
                        cache = app.chatCache,
                        onNotificationEvent = { handleChatNotification(app, it) },
                        screenQuestions = app.screenQuestions,
                        dashboardIdProvider = { app.dashboardRegistry.activeId() },
                        hermesInboxStore = app.hermesInboxStore,
                        categoryStore = app.chatCategories,
                    )
                },
            )
            ChatRoute(
                viewModel = vm,
                owner = holder.owner,
                onReturnToCall = returnToCall,
                connection = connection,
                nav = nav,
                app = app,
                servesBotWorkstreams = pluginCaps.servesBotWorkstreams,
                botChatOpensWithWork = botChatOpensWithWork,
                onConsumeBotChatOpensWithWork = { botChatOpensWithWork = null },
                onOpenBotChat = openBotChat,
                takesShare = true,
            )
        }

        // --- Chat: existing chat "chat/{stored}?profile={profile}" ---
        composable(
            route = ROUTE_CHAT_STORED,
            arguments = listOf(
                navArgument(ARG_STORED) { type = NavType.StringType },
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val stored = entry.arguments?.getString(ARG_STORED).orEmpty()
            // The chat's own profile (a bot's chat lives in the bot profile's
            // state.db); null opens it on the dashboard's.
            val chatProfile = ChatStoredRoute.profile(entry.arguments?.getString(ARG_PROFILE))
            val holder = rememberChatOwner(app, stored, chatProfile)
            val vm: ChatViewModel = holder.onCall ?: viewModel(
                viewModelStoreOwner = holder.owner,
                key = "chat-$stored:$chatProfile",
                factory = chatViewModelFactory {
                    ChatViewModel.forStored(
                        connection,
                        stored,
                        app.chatCache,
                        profile = chatProfile,
                        alternateSessionIds = ChatAlternateIds.take(stored),
                        onNotificationEvent = { handleChatNotification(app, it) },
                        screenQuestions = app.screenQuestions,
                        dashboardIdProvider = { app.dashboardRegistry.activeId() },
                        hermesInboxStore = app.hermesInboxStore,
                        categoryStore = app.chatCategories,
                    )
                },
            )
            ChatRoute(
                viewModel = vm,
                owner = holder.owner,
                onReturnToCall = returnToCall,
                connection = connection,
                nav = nav,
                app = app,
                servesBotWorkstreams = pluginCaps.servesBotWorkstreams,
                botChatOpensWithWork = botChatOpensWithWork,
                onConsumeBotChatOpensWithWork = { botChatOpensWithWork = null },
                onOpenBotChat = openBotChat,
                stored = stored,
                answeredCall = answeredCall?.takeIf { callEntryId == entry.id },
            )
        }

        // --- Folder: the chat's (or a project's) host files (iOS ⋯ › Artifacts › Folder) ---
        composable(
            route = ROUTE_WORKSPACE,
            arguments = listOf(
                navArgument(ARG_PATH) { type = NavType.StringType; defaultValue = "" },
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val path = entry.arguments?.getString(ARG_PATH).orEmpty().ifBlank { null }
            val folderProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty().ifBlank { null }
            WorkspaceScreen(
                connection = connection,
                profile = folderProfile ?: profile.orEmpty(),
                initialPath = path,
                onBack = { nav.popBackStack() },
                onOpenArtifacts = { nav.navigate(artifactsRoute(emptyList(), path, folderProfile ?: profile.orEmpty())) },
            )
        }

        // --- Artifacts: what the open chat (or the profile's chats) produced ---
        composable(
            route = ROUTE_ARTIFACTS,
            arguments = listOf(
                navArgument(ARG_SESSIONS) { type = NavType.StringType; defaultValue = "" },
                navArgument(ARG_FOLDER) { type = NavType.StringType; defaultValue = "" },
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val ids = entry.arguments?.getString(ARG_SESSIONS).orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val folder = entry.arguments?.getString(ARG_FOLDER).orEmpty().ifBlank { null }
            val artifactsProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty().ifBlank { null }
                ?: profile.orEmpty()
            ArtifactsScreen(
                connection = connection,
                profile = artifactsProfile,
                sessionIds = ids,
                chatFolder = folder,
                onBack = { nav.popBackStack() },
                onOpenFolder = { path -> nav.navigate(workspaceRoute(path, artifactsProfile)) },
            )
        }

        // --- Browse Apps, from a chat's apps card ---
        composable(
            route = ROUTE_HOSTED_APPS,
            arguments = listOf(
                navArgument(ARG_SUGGESTED) { type = NavType.StringType; defaultValue = "" },
                navArgument(ARG_PROFILE) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val apps = rememberHostedApps(connection, entry.arguments?.getString(ARG_PROFILE))
            val socket by connection.state.collectAsStateWithLifecycle()
            if (apps != null) {
                HostedAppsScreen(
                    apps, connected = socket == SocketState.Open, onBack = { nav.popBackStack() },
                    suggested = entry.arguments?.getString(ARG_SUGGESTED).orEmpty().split(',').filter { it.isNotEmpty() },
                )
            }
        }

        // --- Bot Editor (from Bot Chat's ⋯ > Edit Bot) ---
        composable(
            route = ROUTE_BOT_EDITOR,
            arguments = listOf(
                navArgument(ARG_PROFILE) { type = NavType.StringType },
            ),
        ) { entry ->
            val botProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty()
            val ctx = LocalContext.current
            val botsVm: BotsViewModel = viewModel(
                key = "bot-editor-$botProfile",
                factory = viewModelFactory {
                    initializer {
                        BotsViewModel(
                            connection = connection,
                            orderStore = DeviceBotOrderStore(ctx),
                            orderSync = BotOrderSync(
                                request = { method, path, body ->
                                    val p = connection.savedCredentials()?.profile ?: "default"
                                    app.connection.dashboardPluginRequest(method, path, p, emptyList(), body)
                                },
                                installationId = { InstallationId.of(ctx) },
                                deviceName = Build.MODEL.orEmpty(),
                            ),
                            orderLedger = DeviceBotOrderLedger(ctx),
                            categoryStore = DeviceBotCategoryStore(ctx),
                            categorySync = BotOrderSync(
                                request = { method, path, body ->
                                    val p = connection.savedCredentials()?.profile ?: "default"
                                    app.connection.dashboardPluginRequest(method, path, p, emptyList(), body)
                                },
                                installationId = { InstallationId.of(ctx) },
                                deviceName = Build.MODEL.orEmpty(),
                                key = BotCategoryOps.SYNC_KEY,
                            ),
                            categoryLedger = DeviceBotCategoryLedger(ctx),
                            pictureStore = app.botPictureStore,
                            botWorkStore = app.botWorkStore,
                            needsYouStore = app.needsYouStore,
                            dashboardIdProvider = { app.activeWorkDashboardScope() },
                            servesBotWorkstreamsProvider = { connection.servesBotWorkstreams },
                            onBotsIndexed = { bots -> app.chatShortcuts.updateBots(bots) },
                            onBotDeleted = app.chatCategories::forgetProfile,
                        )
                    }
                },
            )
            val botsState by botsVm.state.collectAsStateWithLifecycle()
            val botDisplayName = remember(botsState.roster, botProfile) {
                botsState.roster.firstOrNull { it.name.equals(botProfile, ignoreCase = true) }
                    ?.botTitle?.takeIf { it.isNotBlank() } ?: botProfile
            }
            BotEditorScreen(
                viewModel = botsVm,
                connection = connection,
                target = BotEditorTarget.Edit(botProfile),
                onClose = { nav.popBackStack() },
                onOpenChat = { stored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(stored, chatProfile))
                },
                servesBotWorkSettings = pluginCaps.servesBotWorkSettings,
                onOpenWorkSettings = {
                    nav.navigate(botWorkSettingsRoute(botProfile, botDisplayName))
                },
            )
        }

        // --- Edit Bot > Work settings (iOS `BotWorkSettingsView`) ---
        composable(
            route = ROUTE_BOT_WORK_SETTINGS,
            arguments = listOf(
                navArgument(ARG_PROFILE) { type = NavType.StringType },
                navArgument(ARG_NAME) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val botProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty()
            val botDisplayName = entry.arguments?.getString(ARG_NAME).orEmpty().ifBlank { botProfile }
            val scope = rememberCoroutineScope()
            val isConnected = remember(connection, scope) {
                connection.connectedStateIn(scope)
            }
            val controller = remember(connection, botProfile, scope, isConnected) {
                BotWorkSettingsController(
                    scope = scope,
                    fetchSettings = {
                        val api = connection.botWorkApi()
                            ?: throw IllegalStateException("Not connected to a dashboard")
                        api.fetchSettings(botProfile)
                    },
                    saveSettings = { body ->
                        val api = connection.botWorkApi()
                            ?: throw IllegalStateException("Not connected to a dashboard")
                        api.saveSettings(botProfile, body).also {
                            app.appScope.launch {
                                app.botWorkStore.refresh(botProfile, afterAction = true)
                            }
                        }
                    },
                    isConnected = isConnected,
                    fetchWatchSlot = {
                        connection.helperModelsForProfile(botProfile)
                            .firstOrNull { it.id == BotWorkSettingsController.WORK_WATCH_TASK }
                    },
                )
            }
            LaunchedEffect(controller) {
                controller.start()
            }
            // Refresh the `conduit_work_watch` summary when returning from the Watch Model picker.
            LifecycleStartEffect(controller) {
                controller.refreshWatchSlot()
                onStopOrDispose {}
            }
            DisposableEffect(controller) {
                onDispose { controller.stop() }
            }
            var availableModels by remember(connection) { mutableStateOf<List<ProviderInfo>>(emptyList()) }
            val connectedNow by isConnected.collectAsStateWithLifecycle()
            LaunchedEffect(connection, connectedNow) {
                if (availableModels.isEmpty()) {
                    val fetched = try {
                        connection.modelDefaults()?.providers.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (fetched.isNotEmpty()) {
                        availableModels = fetched
                    }
                }
            }
            BotWorkSettingsScreen(
                botName = botDisplayName,
                controller = controller,
                onBack = { nav.popBackStack() },
                availableModels = availableModels,
                hasWatchSlotLoader = true,
                onOpenWatchModel = { nav.navigate(workWatchModelRoute(botProfile)) },
            )
        }

        // --- Edit Bot > Work > Watch Model (`conduit_work_watch` helper model picker) ---
        composable(
            route = ROUTE_WORK_WATCH_MODEL,
            arguments = listOf(
                navArgument(ARG_PROFILE) { type = NavType.StringType },
            ),
        ) { entry ->
            val botProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty()
            HelperModelSlotScreen(
                connection = connection,
                profile = botProfile,
                taskId = BotWorkSettingsController.WORK_WATCH_TASK,
                title = tr("Watch Model"),
                onBack = { nav.popBackStack() },
            )
        }

        // --- Bot's Screen (from Work panel / workstream screen box) ---
        composable(
            route = ROUTE_BOT_SCREEN,
            arguments = listOf(
                navArgument(ARG_PROFILE) { type = NavType.StringType },
            ),
        ) { entry ->
            val botProfile = entry.arguments?.getString(ARG_PROFILE).orEmpty()
            var resolvedBot by remember(botProfile) { mutableStateOf(BotProfile(name = botProfile)) }
            LaunchedEffect(connection, botProfile) {
                val found = try {
                    connection.botRoster()?.bots?.firstOrNull { it.name.equals(botProfile, ignoreCase = true) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                if (found != null) resolvedBot = found
            }
            BotScreenScreen(
                connection = connection,
                bot = resolvedBot,
                onBack = { nav.popBackStack() },
                botWorkStore = app.botWorkStore,
            )
        }

        // --- Group Chats (direct room open from a workstream card) ---
        composable(
            route = ROUTE_GROUP_CHATS,
            arguments = listOf(
                navArgument(ARG_ROOM) { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val roomId = entry.arguments?.getString(ARG_ROOM).orEmpty().ifBlank { null }
            GroupChatsScreen(
                connection = connection,
                onBack = { nav.popBackStack() },
                initialRoomId = roomId,
            )
        }

        }
        if (signedInRoute) {
            Column(modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()) {
                PhoneChangeOverlay(controller = app.phoneSyncController)
                AgentSettingsOverlay(app.agentSettings)
                screenshotNotice?.let { ScreenshotWaitingBanner(it, onDismiss = { screenshotNotice = null }) }
            }
        }
    }
}

@Composable
private fun ChatRoute(
    viewModel: ChatViewModel,
    owner: ChatViewModelOwner,
    onReturnToCall: () -> Unit,
    connection: ConduitConnection,
    nav: NavHostController,
    app: ConduitApp,
    servesBotWorkstreams: Boolean,
    botChatOpensWithWork: BotChatOpensWithWork?,
    onConsumeBotChatOpensWithWork: () -> Unit,
    onOpenBotChat: (profile: String, openWorkPanel: Boolean) -> Unit,
    answeredCall: AnsweredCall? = null,
    stored: String? = null,
    takesShare: Boolean = false,
) {
    // The chat on screen, so a push about it never interrupts it (iOS keeps
    // every remote push quiet while the app is in front).
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val resolvedIds by viewModel.resolvedIds.collectAsStateWithLifecycle()
    val chatState by viewModel.state.collectAsStateWithLifecycle()
    val botRoster by viewModel.botRoster.collectAsStateWithLifecycle()
    val workState by app.botWorkStore.state.collectAsStateWithLifecycle()
    val visibleIds = remember(resolvedIds, stored, botRoster, viewModel.activeProfile) {
        viewModel.trackedSessionIds(stored).toList()
    }
    val activeWorkRef = remember(workState, visibleIds, viewModel.activeProfile) {
        ChatWorkstreamsLogic.resolveActiveWorkstream(workState, visibleIds.toSet(), viewModel.activeProfile)?.second?.ref
    }
    val activeSid = resolvedIds.stored.ifBlank { resolvedIds.live ?: stored.orEmpty() }
    var chatStarted by remember { mutableStateOf(false) }
    LifecycleStartEffect(viewModel) {
        chatStarted = true
        owner.visible++
        viewModel.setOnScreen(true)
        onStopOrDispose {
            chatStarted = false
            if (--owner.visible == 0) {
                viewModel.setOnScreen(false)
                VisibleChat.clear(owner = viewModel)
                app.chatOnScreenSync.clear()
            }
        }
    }
    LaunchedEffect(chatStarted, loading, activeSid, visibleIds, chatState.messages.isNotEmpty(), chatState.busy) {
        if (chatStarted && !loading && activeSid.isNotBlank()) {
            app.screenQuestions.setActiveChat(
                ActiveChatSnapshot(
                    sessionId = activeSid,
                    aliases = visibleIds.toSet() + activeSid,
                    profile = viewModel.activeProfile,
                    hasMessages = chatState.messages.isNotEmpty(),
                    busy = chatState.busy,
                ),
            )
        }
    }
    // Disposed only on leaving this chat: drop any pending voice request if still loading,
    // clear activeChat (kept across onStop so the 5-minute recent-chat window sees it), and refresh wake.
    DisposableEffect(viewModel) {
        owner.composed++
        onDispose {
            if (--owner.composed > 0) return@onDispose
            val latestSid = viewModel.resolvedIds.value.let { it.stored.ifBlank { it.live ?: stored.orEmpty() } }
            if (latestSid.isNotBlank()) app.screenQuestions.clearActiveChat(latestSid)
            if (viewModel.loading.value) VoiceLaunch.take(sessionId = latestSid.ifBlank { null })
            app.wake.refresh()
        }
    }
    LaunchedEffect(chatStarted, viewModel, loading, visibleIds, activeWorkRef) {
        if (!chatStarted) return@LaunchedEffect
        VisibleChat.show(
            live = resolvedIds.live,
            stored = resolvedIds.stored,
            profile = viewModel.activeProfile,
            extraSessionIds = visibleIds,
            workRef = activeWorkRef,
            dashboardId = app.pushService.signedInDashboardId(),
            owner = viewModel,
        )
        if (!loading) app.voicePrefs.setLastChat(connection.savedCredentials()?.baseUrl, resolvedIds.stored, viewModel.activeProfile)
        // Clear delivered non-waiting notifications for this chat/workstream and tell the host it is on screen.
        app.pushNotifier.clearForChat(viewModel.activeProfile, visibleIds, workRef = activeWorkRef)
        app.liveTurnController.clearFinishedForChat(visibleIds)
        app.chatOnScreenSync.show(viewModel.activeProfile, visibleIds)
    }
    // A Reply's words for THIS chat, taken once (iOS issue 3607): the effect
    // survives recomposition, and a chat another push named never sees them.
    val waitingReplies by ChatReplyHandoff.pending.collectAsStateWithLifecycle()
    LaunchedEffect(waitingReplies, viewModel, stored) {
        if (stored == null) return@LaunchedEffect
        val reply = ChatReplyHandoff.take(stored) ?: return@LaunchedEffect
        viewModel.sendNotificationReply(reply)
    }
    // Pulse Do it / Ask words for THIS chat's composer, taken once, never sent.
    // Held/failed drafts are restored in the VM's init (restoreHeldRows), so the
    // merge sees them; !loading only waits for a chat with no offline copy.
    val waitingComposer by ChatComposerHandoff.pending.collectAsStateWithLifecycle()
    LaunchedEffect(waitingComposer, loading, viewModel, stored) {
        if (stored == null || loading || waitingComposer == null) return@LaunchedEffect
        val text = ChatComposerHandoff.take(app.dashboardRegistry.activeId(), stored) ?: return@LaunchedEffect
        viewModel.onComposerChange(mergeComposerDraft(viewModel.composer.value, text))
    }
    // A share's words and files go into this new chat's composer, once.
    val shared by ShareDraftBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared, loading, takesShare) {
        if (!takesShare || loading) return@LaunchedEffect
        if (shared?.isFor(viewModel.activeProfile, app.pushService.signedInDashboardId()) != true) return@LaunchedEffect
        val draft = ShareDraftBus.take() ?: return@LaunchedEffect
        if (draft.text.isNotEmpty()) viewModel.onComposerChange(mergeComposerDraft(viewModel.composer.value, draft.text))
        draft.attachments.forEach { viewModel.addAttachment(it) }
        draft.problems.firstOrNull()?.let { viewModel.attachmentFailed(draft.problems.joinToString("\n")) }
        if (draft.profile == null) ShareActionsBus.show()
    }
    // A Bot Chat's calls are kept in its bot's profile, which the chat list never read.
    LaunchedEffect(viewModel, loading) {
        if (!loading) withContext(Dispatchers.IO) { app.voiceCalls.refreshOnce(viewModel.activeProfile) }
    }
    var readyCall by remember(answeredCall) { mutableStateOf<AnsweredCall?>(null) }
    LaunchedEffect(answeredCall, viewModel) {
        val call = answeredCall ?: return@LaunchedEffect
        val session = call.sessionId ?: return@LaunchedEffect
        val opened = viewModel.awaitCallDestination(session)
        val sameDashboard = call.belongsTo(app.pushService.signedInDashboardId())
        if (opened && call.isLive && sameDashboard) {
            readyCall = call
        } else {
            ConduitCallManager.closeVoice(call)
        }
    }
    val initialOpenWorkPanel = botChatOpensWithWork?.matches(
        targetProfile = viewModel.activeProfile,
        nowMs = System.currentTimeMillis(),
    ) == true
    LaunchedEffect(botChatOpensWithWork) {
        if (botChatOpensWithWork != null && !botChatOpensWithWork.isFresh(System.currentTimeMillis())) {
            onConsumeBotChatOpensWithWork()
        }
    }
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
        // A chat left open over a dashboard switch must not fetch from, or open for, the new one.
        val replyFiles = rememberReplyFiles(viewModel) { path, destination ->
            fun sameDashboard() = connection.savedCredentials()?.baseUrl == viewModel.pictureOrigin()
            sameDashboard() && viewModel.downloadGatewayFile(path, destination) && sameDashboard()
        }
        CompositionLocalProvider(LocalReplyFiles provides replyFiles, LocalViewModelStoreOwner provides owner) {
            ChatScreen(
                viewModel = viewModel,
                connection = connection,
                onBack = { nav.popBackStack() },
                onOpenChat = { targetStored, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(targetStored, chatProfile))
                },
                answeredCall = readyCall,
                onReturnToCall = onReturnToCall,
                onOpenArtifacts = { ids, folder ->
                    nav.navigate(artifactsRoute(ids, folder, viewModel.activeProfile))
                },
                onBrowseApps = { nav.navigate(hostedAppsRoute(it, viewModel.activeProfile)) },
                botWorkStore = app.botWorkStore,
                needsYouStore = app.needsYouStore,
                initialOpenWorkPanel = initialOpenWorkPanel,
                onConsumeInitialOpenWorkPanel = onConsumeBotChatOpensWithWork,
                onOpenBotChat = onOpenBotChat,
                onOpenWorkstreamSession = { sessionId, chatProfile ->
                    nav.navigate(ChatStoredRoute.build(sessionId, chatProfile))
                },
                onOpenBotScreen = { botProfile ->
                    nav.navigate(botScreenRoute(botProfile))
                },
                onOpenGroupRoom = { roomId ->
                    nav.navigate(groupChatsRoute(roomId))
                },
                onEditBot = { botProfile ->
                    nav.navigate(botEditorRoute(botProfile))
                },
                servesBotWorkstreams = servesBotWorkstreams,
            )
        }
    }
}

/**
 * Navigation decision when backing out of a workstream chat to its coordinating Bot Chat.
 *
 * When the Bot Chat is already directly below the workstream on the back stack, popping returns
 * to it directly. Otherwise (e.g., opened from BotOverviewSheet, Needs You, or a push), replacing
 * the current workstream entry prevents a `[workstream, botChat]` back-stack loop.
 */
internal sealed interface WorkstreamBackAction {
    data object Pop : WorkstreamBackAction
    data class ReplaceWithBotChat(val route: String) : WorkstreamBackAction
}

internal fun resolveWorkstreamBackAction(
    targetProfile: String,
    botChatId: String?,
    previousRoute: String?,
    previousStored: String?,
    previousProfile: String?,
): WorkstreamBackAction {
    val trimmed = targetProfile.trim()
    if (trimmed.isEmpty() || botChatId.isNullOrBlank()) return WorkstreamBackAction.Pop
    val previousIsBotChat = previousRoute == ROUTE_CHAT_STORED &&
        previousStored == botChatId &&
        (previousProfile == null || previousProfile.equals(trimmed, ignoreCase = true))
    return if (previousIsBotChat) {
        WorkstreamBackAction.Pop
    } else {
        WorkstreamBackAction.ReplaceWithBotChat(ChatStoredRoute.build(botChatId, trimmed))
    }
}

/**
 * Records that backing out of a workstream chat on a wide screen (or tapping a session-less
 * workstream notification) wants the coordinating Bot Chat to open with its Work panel expanded
 * (matching iOS `BotChatOpensWithWork`, 15-second TTL).
 */
internal data class BotChatOpensWithWork(
    val profile: String,
    val atMs: Long,
) {
    /** True while within [TTL_MS] of [atMs] (and not in the future). */
    fun isFresh(nowMs: Long): Boolean = (nowMs - atMs) in 0L until TTL_MS

    /** True when this pending request is fresh and targets [targetProfile] (case-insensitive). */
    fun matches(targetProfile: String?, nowMs: Long): Boolean =
        !targetProfile.isNullOrBlank() &&
            profile.equals(targetProfile.trim(), ignoreCase = true) &&
            isFresh(nowMs)

    companion object {
        const val TTL_MS: Long = 15_000L

        /**
         * Evaluates [pending] when a Bot Chat for [targetProfile] opens at [nowMs].
         * Returns `(shouldOpenWorkPanel, nextPendingState)` so expired entries are always cleared,
         * matching entries are consumed, and fresh entries for another profile are preserved.
         */
        fun consumeIfMatching(
            pending: BotChatOpensWithWork?,
            targetProfile: String?,
            nowMs: Long,
        ): Pair<Boolean, BotChatOpensWithWork?> {
            if (pending == null) return false to null
            if (!pending.isFresh(nowMs)) return false to null
            return if (pending.matches(targetProfile, nowMs)) {
                true to null
            } else {
                false to pending
            }
        }
    }
}

/** Routing decision for a bot-workstream notification tap (iOS `AppState+OpenChat` & `NeedsYou`). */
internal sealed interface WorkstreamPushDecision {
    /** Open the workstream session directly (`launchSingleTop = false`, `revealsCard = false`). */
    data class OpenWorkstreamSession(
        val route: String,
        val launchSingleTop: Boolean = false,
        val revealsCard: Boolean = false,
        val skipCatalogRefresh: Boolean = true,
    ) : WorkstreamPushDecision

    /** No workstream session id: open the owning Bot Chat with its Work panel expanded. */
    data class OpenBotChatWithWorkPanel(
        val route: String,
        val profile: String,
    ) : WorkstreamPushDecision

    /** Neither session id nor resolvable Bot Chat: land on Sessions home. */
    data object OpenHomeSurface : WorkstreamPushDecision
}

/**
 * Resolves where a [PushTap] with `workRef != null` (or a known workstream session) should route.
 * Returns `null` for non-workstream pushes so normal push routing runs.
 */
internal suspend fun resolveWorkstreamPushDecision(
    tap: PushTap,
    botWorkStore: BotWorkStore? = null,
    resolveBotChat: suspend (profile: String?) -> String?,
): WorkstreamPushDecision? {
    val hasSessionId = tap.sessionId.isNotBlank() && tap.sessionId != NotificationActions.SURFACE_SESSION_ID
    val isKnownWorkstream = hasSessionId && SessionManagement.shouldSkipCatalogRefreshForOpen(tap.sessionId, botWorkStore)
    if (tap.workRef == null && !isKnownWorkstream) return null
    if (hasSessionId) {
        return WorkstreamPushDecision.OpenWorkstreamSession(
            route = ChatStoredRoute.build(tap.sessionId, tap.profile),
            launchSingleTop = false,
            revealsCard = false,
            skipCatalogRefresh = true,
        )
    }
    val botProfile = tap.profile?.trim()?.takeIf { it.isNotEmpty() }
    val botChatId = if (botProfile != null) resolveBotChat(botProfile) else null
    return if (botChatId != null && botProfile != null) {
        WorkstreamPushDecision.OpenBotChatWithWorkPanel(
            route = ChatStoredRoute.build(botChatId, botProfile),
            profile = botProfile,
        )
    } else {
        WorkstreamPushDecision.OpenHomeSurface
    }
}

/**
 * Matches a bot profile name from a `conduit://bot/<profile>` link against [roster]
 * (exact name first, then case-insensitive, then unique `previousNames`, matching iOS
 * `AppState+AppLinks.linkedBot`).
 */
internal fun matchLinkedBot(profile: String, roster: List<BotProfile>): BotProfile? {
    val wanted = profile.trim()
    if (wanted.isEmpty()) return null
    roster.firstOrNull { it.name.trim() == wanted }?.let { return it }
    roster.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) }?.let { return it }
    val renamed = roster.filter { bot ->
        bot.previousNames.any { it.trim().equals(wanted, ignoreCase = true) }
    }
    return renamed.singleOrNull()
}

/**
 * Resolves a `conduit://bot/<profile>` link to `(botChatStoredId, canonicalProfileName)`, or null
 * when no matching bot exists or its Bot Chat could not be opened.
 */
internal suspend fun resolveLinkedBotChat(
    connection: ConduitConnection,
    profile: String,
): Pair<String, String>? {
    val roster = try {
        connection.botRoster()?.bots.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }
    val bot = matchLinkedBot(profile, roster) ?: return null
    val gateway = object : BotChatGateway {
        override suspend fun find(profile: String) = connection.findBotChatSession(profile)
        override suspend fun create(profile: String) = connection.createBotChat(profile)
    }
    val storedId = try {
        BotChatOpener(gateway).open(bot).getOrNull()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } ?: return null
    return storedId to bot.name
}

/**
 * The stored id of the Bot Chat owning [profile]'s workstreams, opened the
 * way Bots Home opens it (`BotChatOpener` over this connection), or null
 * when no such bot/chat can be confirmed — a workstream tap then falls
 * back to the workstream's own chat and its resume chain (#145).
 */
internal suspend fun resolveBotChatForWorkstream(connection: ConduitConnection, profile: String?): String? {
    val name = profile?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val bot = try {
        connection.botRoster()?.bots?.firstOrNull { it.name == name }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } ?: return null
    val gateway = object : BotChatGateway {
        override suspend fun find(profile: String) = connection.findBotChatSession(profile)
        override suspend fun create(profile: String) = connection.createBotChat(profile)
    }
    return try {
        BotChatOpener(gateway).open(bot).getOrNull()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

private fun isChatRoute(route: String) = route.startsWith("chat") || route.startsWith("project-chat")

/** Where a wake phrase opens the voice conversation. */
internal sealed interface WakeVoiceTarget {
    data object Ignore : WakeVoiceTarget
    data object OnScreen : WakeVoiceTarget
    data class Chat(val stored: String, val profile: String?) : WakeVoiceTarget
    data object BotChat : WakeVoiceTarget
    data object NewChat : WakeVoiceTarget
}

/** The chat on screen, else the last one, else the Bot Chat, as iOS; [startsFresh] asks for a new chat. */
internal fun wakeVoiceTarget(route: String, startsFresh: Boolean, lastChat: Pair<String, String?>?): WakeVoiceTarget = when {
    route.isEmpty() || route == ROUTE_SIGNIN -> WakeVoiceTarget.Ignore
    // The new-chat route, which stays the same after messages are sent in it.
    route == ROUTE_CHAT_NEW || route == ROUTE_CHAT_NEW_PROFILED -> WakeVoiceTarget.OnScreen
    startsFresh -> WakeVoiceTarget.NewChat
    isChatRoute(route) -> WakeVoiceTarget.OnScreen
    lastChat != null -> WakeVoiceTarget.Chat(lastChat.first, lastChat.second)
    else -> WakeVoiceTarget.BotChat
}

/**
 * Cold-start route (#149): saved credentials land on Sessions, never on a
 * sign-in screen. A restored in-progress sign-in entry (back-stack saved
 * state) can still cover this destination after process death — it stays
 * escapable through [signInCanReturnToExistingSession].
 */
internal fun signInStartDestination(startSignedIn: Boolean): String =
    if (startSignedIn) ROUTE_SESSIONS else ROUTE_SIGNIN

/**
 * Whether the sign-in screen may offer returning to the existing session
 * (#149): a destination sits below it in the back stack (Add Dashboard,
 * a connect link while signed in), or it was restored alone while saved
 * credentials exist. Not when the saved sign-in itself was refused
 * ([isBadCredentials]) — Sessions sends the app straight back here — and
 * not on a first run or after a sign-out, where no credentials exist.
 */
internal fun signInCanReturnToExistingSession(
    previousRoute: String?,
    hasSavedCredentials: Boolean,
    isBadCredentials: Boolean,
): Boolean =
    previousRoute != null || (hasSavedCredentials && !isBadCredentials)

/**
 * The route a `conduit://session` link opens (#167), or null when that chat
 * is already the one on screen ([onScreenStored]), so a second tap or intent
 * does not stack a copy of it.
 */
internal fun sessionLinkRoute(link: ConduitSessionLink, onScreenStored: String?): String? =
    if (link.sessionId == onScreenStored) null else ChatStoredRoute.build(link.sessionId, link.profile)

/**
 * Opens the waiting session link through [navigate], if it needs opening, and consumes it either
 * way. When [botWorkStore] identifies the link as a workstream session,
 * [SessionManagement.shouldSkipCatalogRefreshForOpen] returns true and [onCatalogRefresh] is
 * skipped so the workstream resumes directly by session ID.
 */
internal fun dispatchAlreadyOnScreenVoiceLaunch(link: ConduitSessionLink, dashboardId: String?) {
    if (link.sessionId.isNotBlank()) {
        // Leave the request pending until the destination chat itself subscribes and consumes it.
        if (VoiceLaunch.sessionRequests.subscriptionCount.value > 0 &&
            VoiceLaunch.matchesPending(profile = link.profile, dashboardId = dashboardId, sessionId = link.sessionId)
        ) {
            VoiceLaunch.sessionRequests.tryEmit(link.sessionId)
        }
    } else if (VoiceLaunch.requests.subscriptionCount.value > 0 &&
        VoiceLaunch.take(profile = link.profile, dashboardId = dashboardId)
    ) {
        VoiceLaunch.requests.tryEmit(Unit)
    }
}

internal fun openSessionLink(
    onScreenStored: String?,
    botWorkStore: BotWorkStore? = null,
    onCatalogRefresh: (() -> Unit)? = null,
    onAlreadyOnScreen: ((ConduitSessionLink) -> Unit)? = null,
    navigate: (String) -> Unit,
) {
    val link = SessionLinkBus.pending.value ?: return
    val route = sessionLinkRoute(link, onScreenStored)
    if (route != null) {
        if (!SessionManagement.shouldSkipCatalogRefreshForOpen(link.sessionId, botWorkStore)) {
            onCatalogRefresh?.invoke()
        }
        navigate(route)
    } else {
        onAlreadyOnScreen?.invoke(link)
    }
    SessionLinkBus.consume()
}

private fun pulseRoute(showSettings: Boolean = false): String =
    "pulse?$ARG_SETTINGS=$showSettings"

private fun workspaceRoute(path: String?, profile: String?): String =
    "workspace?$ARG_PATH=${Uri.encode(path.orEmpty())}&$ARG_PROFILE=${Uri.encode(profile.orEmpty())}"

/**
 * The Artifacts screen for a chat: its ids comma-joined (iOS reads a chat by
 * every id it's known by), and its folder for the Folder screen's way in.
 */
private fun artifactsRoute(sessionIds: List<String>, folder: String?, profile: String?): String =
    "artifacts?$ARG_SESSIONS=${Uri.encode(sessionIds.joinToString(","))}" +
        "&$ARG_FOLDER=${Uri.encode(folder.orEmpty())}&$ARG_PROFILE=${Uri.encode(profile.orEmpty())}"

private fun hostedAppsRoute(suggested: List<String>, profile: String?): String =
    "hosted-apps?$ARG_SUGGESTED=${Uri.encode(suggested.joinToString(","))}&$ARG_PROFILE=${Uri.encode(profile.orEmpty())}"

private fun projectChatRoute(cwd: String, profile: String?): String =
    "project-chat?$ARG_CWD=${Uri.encode(cwd)}&$ARG_PROFILE=${Uri.encode(profile.orEmpty())}"

private fun chatNewRoute(profile: String): String =
    "$ROUTE_CHAT_NEW?$ARG_PROFILE=${Uri.encode(profile)}"

private fun botEditorRoute(profile: String): String =
    "bot-editor/${Uri.encode(profile)}"

private fun botWorkSettingsRoute(profile: String, botName: String): String =
    "bot-work-settings/${Uri.encode(profile)}?$ARG_NAME=${Uri.encode(botName)}"

private fun workWatchModelRoute(profile: String): String =
    "bot-work-watch-model/${Uri.encode(profile)}"

private fun botScreenRoute(profile: String): String =
    "bot-screen/${Uri.encode(profile)}"

private fun groupChatsRoute(roomId: String? = null): String =
    "groups?$ARG_ROOM=${Uri.encode(roomId.orEmpty())}"

/**
 * The surface a notification tap opens, for the diagnostics log: a group
 * room, a top-level surface (Pulse, room invite, feed report, no chat), or a
 * chat session.
 */
private fun pushTapSurface(tap: PushTap): String = when {
    tap.type != "room.invite" && !tap.roomId.isNullOrBlank() -> "room"
    NotificationActions.isPulseType(tap.type) || tap.type == "room.invite" || tap.type == "phone.changes" -> "home"
    tap.type == "feed.report" -> "inbox"
    tap.sessionId == NotificationActions.SURFACE_SESSION_ID -> "home"
    else -> "session"
}

/**
 * The group-room route a notification tap should open, or null when it should
 * keep going to a chat. A room invite is excluded: the room is not on this
 * phone until it is joined, so that tap keeps landing on the home surface.
 */
internal fun roomTapRoute(tap: PushTap): String? {
    if (tap.type == "room.invite") return null
    val roomId = tap.roomId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return groupChatsRoute(roomId)
}

private const val ARG_SETTINGS = "settings"
private const val ARG_PATH = "path"
private const val ARG_SESSIONS = "sessions"
private const val ARG_FOLDER = "folder"
private const val ARG_SUGGESTED = "suggested"
private const val ARG_NAME = "name"
private const val ARG_ROOM = "room"

private const val ROUTE_SIGNIN = "signin"
internal const val ROUTE_SESSIONS = "sessions"
private const val ROUTE_PROJECTS = "projects"
private const val ROUTE_PULSE = "pulse?$ARG_SETTINGS={$ARG_SETTINGS}"
internal const val ROUTE_INBOX = "inbox"
private const val ROUTE_PHONE_SETTINGS = "phone-settings"
private const val ROUTE_VOICE_SETTINGS = "voice-settings"
private const val ROUTE_PAIR_COMPUTER = "pair-computer"
private const val ARG_WIDGET = "widgetId"
private const val ROUTE_AGENT_WIDGET = "widget-agent/{$ARG_WIDGET}"
private const val ROUTE_CHAT_STORED = ChatStoredRoute.PATTERN
private const val ROUTE_CHAT_NEW = "chat/new"
private const val ARG_STORED = ChatStoredRoute.ARG_STORED
private const val ARG_CWD = "cwd"
private const val ARG_PROFILE = ChatStoredRoute.ARG_PROFILE
private const val ROUTE_CHAT_NEW_PROFILED = "chat/new?$ARG_PROFILE={$ARG_PROFILE}"
private const val ROUTE_WORKSPACE = "workspace?$ARG_PATH={$ARG_PATH}&$ARG_PROFILE={$ARG_PROFILE}"
private const val ROUTE_ARTIFACTS = "artifacts?$ARG_SESSIONS={$ARG_SESSIONS}&$ARG_FOLDER={$ARG_FOLDER}&$ARG_PROFILE={$ARG_PROFILE}"
private const val ROUTE_HOSTED_APPS = "hosted-apps?$ARG_SUGGESTED={$ARG_SUGGESTED}&$ARG_PROFILE={$ARG_PROFILE}"
private const val ROUTE_CHAT_IN_FOLDER = "project-chat?$ARG_CWD={$ARG_CWD}&$ARG_PROFILE={$ARG_PROFILE}"
private const val ROUTE_BOT_EDITOR = "bot-editor/{$ARG_PROFILE}"
private const val ROUTE_BOT_WORK_SETTINGS = "bot-work-settings/{$ARG_PROFILE}?$ARG_NAME={$ARG_NAME}"
private const val ROUTE_WORK_WATCH_MODEL = "bot-work-watch-model/{$ARG_PROFILE}"
private const val ROUTE_BOT_SCREEN = "bot-screen/{$ARG_PROFILE}"

/** One navigation entry's hold on its chat's view models: its own, or those of the call its chat is on. */
private class ChatOwnerHolder(val owner: ChatViewModelOwner, val onCall: ChatViewModel?) : ViewModel() {
    init { owner.hold() }

    override fun onCleared() = owner.release()
}

@Composable
private fun rememberChatOwner(app: ConduitApp, stored: String? = null, profile: String? = null): ChatOwnerHolder = viewModel(
    // By chat too: a single-top launch puts another chat into the same entry.
    key = "chat-owner-$stored:$profile",
    factory = viewModelFactory {
        initializer {
            val call = stored?.let { app.liveCalls.callFor(listOf(it)) }
                ?.takeIf { it.owner != null && (profile == null || profile == it.profile) }
            ChatOwnerHolder(call?.owner ?: ChatViewModelOwner(), call?.viewModel)
        }
    },
)

private fun chatViewModelFactory(create: () -> ChatViewModel) =
    viewModelFactory { initializer { create() } }

internal fun recordModelSwitch(context: Context, event: ChatNotificationEvent.ModelSwitched) {
    val picks = ModelPickerPrefs.loadQuickPicks(context, event.dashboardId)
    ModelPickerPrefs.saveQuickPicks(context, event.dashboardId, picks.recordSwitch(event.to, event.from))
}

internal fun handleChatNotification(app: ConduitApp, event: ChatNotificationEvent) {
    when (event) {
        is ChatNotificationEvent.ApprovalSettled -> app.pushNotifier.clearApproval(
            profile = event.profile,
            sessionIds = event.sessionIds,
            // Passive resume must not clear host-only workstream approvals (#145).
            workRef = if (event.passiveResume) null else chatWorkRef(app, event.profile, event.sessionIds),
            requestId = event.requestId,
            excludeWorkstreams = event.passiveResume,
        )
        is ChatNotificationEvent.ClarifySettled ->
            app.pushNotifier.clearClarify(event.profile, event.sessionIds, event.requestId)
        is ChatNotificationEvent.ChatRemoved -> {
            app.pushNotifier.clearForChat(
                profile = event.profile,
                sessionIds = event.sessionIds,
                workRef = chatWorkRef(app, event.profile, event.sessionIds),
                includeWaiting = true,
            )
            app.liveTurnController.clearForChat(event.sessionIds)
        }
        is ChatNotificationEvent.ModelSwitched -> recordModelSwitch(app, event)
        is ChatNotificationEvent.TurnSubmitting -> app.liveTurnController.turnSubmitting(event.sessionIds)
        is ChatNotificationEvent.TurnStarted -> app.liveTurnController.turnStarted(
            sessionIds = event.sessionIds,
            primaryId = event.primaryId,
            linkId = event.linkId,
            title = event.title,
            profile = event.profile,
            profileName = event.profileName,
            dashboardId = app.pushService.signedInDashboardId(),
        )
    }
}

private fun chatWorkRef(app: ConduitApp, profile: String, sessionIds: Set<String>): String? =
    ChatWorkstreamsLogic.resolveActiveWorkstream(app.botWorkStore.state.value, sessionIds, profile)?.second?.ref

private const val ROUTE_GROUP_CHATS = "groups?$ARG_ROOM={$ARG_ROOM}"

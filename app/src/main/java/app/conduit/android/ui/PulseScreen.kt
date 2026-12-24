package app.conduit.android.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.conduit.android.ConduitApp
import app.conduit.android.data.PulseCard
import app.conduit.android.data.PulseCardKind
import app.conduit.android.data.PulseDownReason
import app.conduit.android.data.PulseFeedPage
import app.conduit.android.data.PulseFilter
import app.conduit.android.data.PulseLayout
import app.conduit.android.data.PulseLearned
import app.conduit.android.data.PulseLeftOut
import app.conduit.android.data.PulseLesson
import app.conduit.android.data.PulseLevel
import app.conduit.android.data.PulseLookAction
import app.conduit.android.data.PulseLookBody
import app.conduit.android.data.PulseLookState
import app.conduit.android.data.PulseNight
import app.conduit.android.data.PulseNudgeText
import app.conduit.android.data.PulsePreference
import app.conduit.android.data.PulseProposal
import app.conduit.android.data.PulseQuietReason
import app.conduit.android.data.PulseReportTime
import app.conduit.android.data.PulseRest
import app.conduit.android.data.PulseState
import app.conduit.android.data.formattingLocale
import app.conduit.android.data.pulseCardHasChat
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.launch.ShareDraft
import app.conduit.android.launch.ShareDraftBus
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.runCatchingDashboard
import app.conduit.android.phone.PhoneChange
import app.conduit.android.phone.PhoneChangeResult
import app.conduit.android.phone.PhoneSyncOutcome
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ClampedFontScale
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitChatCard
import app.conduit.android.ui.theme.ConduitCircleButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSectionHeader
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSheetHeader
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsInfoRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.bottomChromeInsets
import app.conduit.android.ui.theme.conduitSoftEdgeFade
import app.conduit.android.ui.theme.rememberReduceMotion
import app.conduit.android.ui.theme.settingsSearchAnchor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** What the floating undo bar at the bottom of Pulse would take back. */
private sealed interface PulseUndoBanner {
    val message: String

    data class Done(val cardId: Int, override val message: String) : PulseUndoBanner
    data class Dismissed(val cardId: Int, override val message: String) : PulseUndoBanner
    data class LearnedLesson(val lessonId: Int, override val message: String) : PulseUndoBanner
}

/** Card callbacks passed down to each [PulseCardItem]. */
private data class PulseCardActions(
    val busy: Set<Int>,
    val newIds: Set<Int>,
    val expandedWhy: Set<Int>,
    val onWhy: (Int) -> Unit,
    val onDoIt: (PulseCard) -> Unit,
    val onAsk: (PulseCard, PulseLookAction) -> Unit,
    val onShareDraft: (String) -> Unit,
    val onDone: (PulseCard) -> Unit,
    val onRateUp: (PulseCard) -> Unit,
    val onRateDown: (PulseCard) -> Unit,
    val onNotNow: (PulseCard) -> Unit,
    val onPutBack: (PulseCard) -> Unit,
    val onUndoDone: (PulseCard) -> Unit,
    val onAddProposal: (PulseCard) -> Unit,
    val onUndoProposal: (PulseCard) -> Unit,
    val onDismissProposal: (PulseCard) -> Unit,
    val onOpenChat: (storedId: String, profile: String?) -> Unit,
    val homeChatId: String? = null,
)

/**
 * The Pulse screen (feed, detail sheets, and Pulse settings):
 * morning briefs, open cards, caught-up footer, collapsible cleared rows, bottom undo bar,
 * modal Learned & Left-Out sheets, and a dedicated Pulse Settings subpage.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PulseScreen(
    connection: ConduitConnection,
    onBack: () -> Unit,
    onOpenChat: (storedId: String, profile: String?) -> Unit,
    onNewChat: () -> Unit,
    showBackButton: Boolean = true,
    initialShowSettings: Boolean = false,
    onOpenPhoneSettings: () -> Unit = {},
) {
    val api = remember(connection) { connection.pulseApi() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current
    val locationController = remember(context) {
        (context.applicationContext as ConduitApp).locationController
    }
    val locationUi by locationController.state.collectAsState()
    val phoneSyncController = remember(context) {
        (context.applicationContext as ConduitApp).phoneSyncController
    }
    val phonePrefs by phoneSyncController.preferences.collectAsState()

    var showSettings by remember(initialShowSettings) { mutableStateOf(initialShowSettings) }
    var scrollSettingsToQuiet by remember { mutableStateOf(false) }

    // As a tab there is no page to leave: Back is the shell's, so it can close the app from a first tab.
    BackHandler(enabled = showBackButton || (showSettings && !initialShowSettings), onBack = {
        if (showSettings && !initialShowSettings) {
            showSettings = false
            scrollSettingsToQuiet = false
        } else {
            onBack()
        }
    })

    var page by remember { mutableStateOf<PulseFeedPage?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var busyCards by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var newIds by remember { mutableStateOf<Set<Int>?>(null) }
    var pickedFilter by remember { mutableStateOf<String?>(null) }
    var showsCleared by remember { mutableStateOf(false) }
    var expandedWhy by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var briefFoldOverrides by remember { mutableStateOf<Map<Int, Boolean>>(emptyMap()) }
    var reasonCard by remember { mutableStateOf<PulseCard?>(null) }
    var restCard by remember { mutableStateOf<PulseCard?>(null) }
    var undo by remember { mutableStateOf<PulseUndoBanner?>(null) }
    var showQuietDialog by remember { mutableStateOf(false) }

    var pulseState by remember { mutableStateOf<PulseState?>(null) }
    var settingsLoadError by remember { mutableStateOf<String?>(null) }
    var settingsNotice by remember { mutableStateOf<String?>(null) }
    var settingsBusy by remember { mutableStateOf(false) }

    var learned by remember { mutableStateOf<PulseLearned?>(null) }
    var learnedLoading by remember { mutableStateOf(false) }
    var learnedError by remember { mutableStateOf<String?>(null) }
    var showsLearnedSheet by remember { mutableStateOf(false) }

    var leftOut by remember { mutableStateOf<List<PulseLeftOut>>(emptyList()) }
    var leftOutLoading by remember { mutableStateOf(false) }
    var leftOutError by remember { mutableStateOf<String?>(null) }
    var showsLeftOutSheet by remember { mutableStateOf(false) }

    fun messageOf(e: Throwable): String = dashboardErrorMessage(e)

    /** Whether location sharing is bound to the dashboard this screen shows. */
    fun locationBoundHere(): Boolean {
        val s = locationController.state.value
        val bound = s.config.binding ?: return false
        val here = s.destination ?: return false
        return bound.dashboardId == here.dashboardId
    }

    fun applyPulseState(next: PulseState) {
        pulseState = next
        settingsLoadError = null
        // Pulse, Where you are or Walking past off, here or elsewhere: this
        // phone stops watching shops for this dashboard now (iOS `apply`).
        if (locationBoundHere() &&
            (!next.enabled || next.walkingPast == false || next.whereYouAre == false)
        ) {
            locationController.forgetSpots()
        }
    }

    suspend fun loadFeed() {
        val client = api ?: run {
            loadError = tr("Couldn't read Pulse")
            return
        }
        try {
            val loaded = client.feed(proposals = true, looks = true)
            page = loaded
            if (newIds == null) {
                newIds = loaded.cards.filter { it.seenAt == null && !it.isCleared }.map { it.id }.toSet()
            }
            loadError = null
            errorMessage = null
            if (loaded.unseen > 0) runCatchingDashboard { client.markSeen(proposals = true) }
            (context.applicationContext as? ConduitApp)?.pushNotifier?.clearForPulse(
                homeChatId = loaded.homeChatId,
                profile = loaded.profile,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (page == null) loadError = messageOf(e) else errorMessage = messageOf(e)
        }
    }

    suspend fun loadState() {
        val client = api ?: run {
            settingsLoadError = tr("Couldn't read Pulse's settings")
            return
        }
        runCatchingDashboard { client.state() }
            .onSuccess { applyPulseState(it) }
            .onFailure {
                if (pulseState == null) settingsLoadError = messageOf(it) else errorMessage = messageOf(it)
            }
    }

    suspend fun loadLearned() {
        val client = api ?: return
        learnedLoading = true
        learnedError = null
        runCatchingDashboard { client.learned() }
            .onSuccess { learned = it }
            .onFailure { learnedError = messageOf(it) }
        learnedLoading = false
    }

    suspend fun loadLeftOut() {
        val client = api ?: return
        leftOutLoading = true
        leftOutError = null
        runCatchingDashboard { client.leftOut() }
            .onSuccess { leftOut = it }
            .onFailure { leftOutError = messageOf(it) }
        leftOutLoading = false
    }

    fun reload() {
        scope.launch {
            loadFeed()
            loadState()
            loadLearned()
            refreshing = false
        }
    }

    fun openLearnedSheet() {
        showsLearnedSheet = true
        scope.launch { loadLearned() }
    }

    fun openLeftOutSheet() {
        showsLeftOutSheet = true
        scope.launch { loadLeftOut() }
    }

    LaunchedEffect(Unit) {
        launch { loadFeed() }
        launch { loadState() }
        launch { loadLearned() }
    }
    LifecycleStartEffect(page?.homeChatId, page?.profile) {
        val loaded = page
        if (loaded != null) {
            (context.applicationContext as? ConduitApp)?.pushNotifier?.clearForPulse(
                homeChatId = loaded.homeChatId,
                profile = loaded.profile,
            )
        }
        onStopOrDispose {}
    }

    fun act(card: PulseCard, block: suspend () -> Unit) {
        if (card.id in busyCards) return
        busyCards = busyCards + card.id
        scope.launch {
            try {
                block()
                loadFeed()
                loadLearned()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = messageOf(e)
            } finally {
                busyCards = busyCards - card.id
            }
        }
    }

    fun openWords(card: PulseCard, words: String) {
        if (pulseCardHasChat(card, page?.homeChatId)) {
            // The chat's screen puts the words in its composer once loaded (iOS prefillComposer).
            val dashboardId = (context.applicationContext as? ConduitApp)?.dashboardRegistry?.activeId()
            ChatComposerHandoff.put(dashboardId, card.chatId, words)
            onOpenChat(card.chatId, card.profile.ifEmpty { null })
        } else {
            ShareDraftBus.set(ShareDraft(words, emptyList()))
            onNewChat()
        }
        val client = api ?: return
        scope.launch { runCatchingDashboard { client.acted(card.id) } }
    }

    fun shareDraftText(text: String) {
        if (text.isBlank()) return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }.onFailure {
            ShareDraftBus.set(ShareDraft(text, emptyList()))
            onNewChat()
        }
    }

    fun changeSettings(changes: JsonObject, watchingChange: Boolean = false) {
        val client = api ?: return
        if (settingsBusy) return
        settingsBusy = true
        settingsNotice = null
        scope.launch {
            try {
                val next = client.update(changes)
                applyPulseState(next)
                if (watchingChange && locationBoundHere() && next.enabled &&
                    next.walkingPast == true && next.whereYouAre == true &&
                    locationController.watchesSpots
                ) {
                    locationController.flushSettingsOnly()
                }
                loadFeed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = messageOf(e)
            } finally {
                settingsBusy = false
            }
        }
    }

    fun setQuietForToday(quiet: Boolean) {
        val body = buildJsonObject {
            if (quiet) {
                val tomorrow = LocalDate.now().plusDays(1)
                put("quiet_until", formatWireDate(tomorrow))
            } else {
                put("quiet_until", JsonNull)
            }
        }
        changeSettings(body)
    }

    fun setupPulseHome() {
        val state = pulseState ?: return
        if (settingsBusy) return
        settingsBusy = true
        scope.launch {
            try {
                val profile = state.profile ?: "default"
                val created = connection.createSession()
                connection.renameSession(created.live ?: created.stored, state.homeTitle)
                runCatchingDashboard {
                    val target = created.stored.takeIf { it.isNotBlank() } ?: created.live
                    if (target != null) connection.setPinned(target, true, profile)
                }
                loadState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = messageOf(e)
            } finally {
                settingsBusy = false
            }
        }
    }

    fun pinPulseHome() {
        val state = pulseState ?: return
        val chat = state.homeChat ?: return
        if (settingsBusy) return
        settingsBusy = true
        scope.launch {
            try {
                connection.setPinned(chat.id, pinned = true, profile = state.profile ?: "default")
                loadState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = messageOf(e)
            } finally {
                settingsBusy = false
            }
        }
    }

    fun sendReportNow() {
        val client = api ?: return
        if (settingsBusy) return
        settingsBusy = true
        settingsNotice = null
        scope.launch {
            try {
                client.sendReport()
                settingsNotice = tr("Pulse is checking your chats now.")
                loadFeed()
                loadState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = messageOf(e)
            } finally {
                settingsBusy = false
            }
        }
    }

    if (showSettings) {
        PulseSettingsSubpage(
            state = pulseState,
            loadError = settingsLoadError,
            errorMessage = errorMessage,
            notice = settingsNotice,
            busy = settingsBusy,
            watchesSpots = locationUi.watchesSpots,
            spotRoomFull = locationUi.spotRoomFull,
            scrollToQuiet = scrollSettingsToQuiet,
            onConsumedScrollToQuiet = { scrollSettingsToQuiet = false },
            onRetryLoad = { scope.launch { loadState() } },
            onBack = {
                if (initialShowSettings) onBack() else showSettings = false
            },
            onChange = { changes -> changeSettings(changes) },
            onChangeWatching = { changes -> changeSettings(changes, watchingChange = true) },
            onSetupPulse = { setupPulseHome() },
            onPinHomeChat = { pinPulseHome() },
            onSendReportNow = { sendReportNow() },
        )
        return
    }

    var keptCardIds by remember { mutableStateOf(emptySet<Int>()) }
    val canAddCalendar = phonePrefs.isOn && phonePrefs.calendar.adds
    val canAddReminders = phonePrefs.isOn && phonePrefs.reminders && !phonePrefs.remindersReadOnly
    fun applyProposalAction(card: PulseCard, isUndo: Boolean) {
        val proposal = card.proposal ?: return
        if (!isUndo && !(if (proposal.isEvent) canAddCalendar else canAddReminders)) {
            onOpenPhoneSettings()
            return
        }
        if (!isUndo) keptCardIds = keptCardIds + card.id
        val session = phoneSyncController.sharingSession
        act(card) {
            val updated = if (isUndo) api?.undoProposal(proposal.id) else api?.addProposal(proposal.id)
            val id = if (isUndo) updated?.undoId else updated?.changeId
            if (id != null) {
                val kind = when {
                    isUndo && proposal.isEvent -> PhoneChange.Kind.DELETE_EVENT
                    isUndo -> PhoneChange.Kind.DELETE_REMINDER
                    proposal.isEvent -> PhoneChange.Kind.ADD_EVENT
                    else -> PhoneChange.Kind.ADD_REMINDER
                }
                val outcome = phoneSyncController.applyPulseApproval(id, kind, session)
                val receipt = phoneSyncController.engine.state.value.answered[id]
                val failure = pulseSyncFailureMessage(outcome, receipt, phoneSyncController.engine.lastError.value)
                if (failure != null) {
                    loadFeed()
                    throw IllegalStateException(failure)
                }
            }
        }
    }

    val actions = PulseCardActions(
        busy = busyCards,
        newIds = newIds.orEmpty(),
        expandedWhy = expandedWhy,
        onWhy = { id -> expandedWhy = if (id in expandedWhy) expandedWhy - id else expandedWhy + id },
        onDoIt = { card ->
            Haptics.tap(view)
            openWords(card, card.actionMessage)
        },
        onAsk = { card, action ->
            Haptics.tap(view)
            openWords(card, action.value)
        },
        onShareDraft = { text ->
            Haptics.tap(view)
            shareDraftText(text)
        },
        onDone = { card ->
            Haptics.tap(view)
            act(card) {
                api?.markDone(card.id, true)
                undo = PulseUndoBanner.Done(card.id, message = tr("Marked done"))
            }
        },
        onRateUp = { card ->
            Haptics.tap(view)
            act(card) {
                val rated = api?.rate(card.id, up = true)
                rated?.lessons?.firstOrNull()?.let { lesson ->
                    undo = PulseUndoBanner.LearnedLesson(lesson.id, lesson.text)
                }
            }
        },
        onRateDown = { card ->
            Haptics.tap(view)
            reasonCard = card
        },
        onNotNow = { card ->
            Haptics.tap(view)
            restCard = card
        },
        onPutBack = { card ->
            Haptics.tap(view)
            act(card) { api?.dismiss(card.id, dismissed = false) }
        },
        onUndoDone = { card ->
            Haptics.tap(view)
            act(card) { api?.markDone(card.id, done = false) }
        },
        onAddProposal = { card -> Haptics.tap(view); applyProposalAction(card, isUndo = false) },
        onUndoProposal = { card -> Haptics.tap(view); applyProposalAction(card, isUndo = true) },
        onDismissProposal = { card ->
            Haptics.tap(view)
            act(card) { card.proposal?.let { api?.dismissProposal(it.id) } }
        },
        onOpenChat = onOpenChat,
        homeChatId = page?.homeChatId,
    )

    val layout = page?.let { PulseLayout.of(it.cards, keeping = keptCardIds) }
    val filters = layout?.let { PulseFilter.filters(it) }.orEmpty()
    val picked = pickedFilter?.takeIf { key -> filters.any { it.key == key } }
    LaunchedEffect(pickedFilter, filters) {
        if (pickedFilter != null && picked == null) pickedFilter = null
    }
    fun shown(card: PulseCard): Boolean = picked == null || PulseFilter.of(card).key == picked

    val topNewCount = remember(layout, newIds) {
        val lay = layout ?: return@remember 0
        val freshInBriefs = lay.briefs
            .flatMap { if (it.isSummary) listOf(it.card) else it.items }
            .count { !it.isCleared && newIds?.contains(it.id) == true }
        lay.open.count { newIds?.contains(it.id) == true } + freshInBriefs
    }
    val isQuiet = page?.quietNow != null

    ConduitBackdrop {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                PulseFeedTopBar(
                    newCount = topNewCount,
                    isQuiet = isQuiet,
                    quieting = settingsBusy,
                    showBackButton = showBackButton,
                    onBack = onBack,
                    onQuietClick = {
                        Haptics.tap(view)
                        showQuietDialog = true
                    },
                    onOpenLeftOut = {
                        Haptics.tap(view)
                        openLeftOutSheet()
                    },
                    onOpenLearned = {
                        Haptics.tap(view)
                        openLearnedSheet()
                    },
                    onOpenSettings = {
                        Haptics.tap(view)
                        showSettings = true
                    },
                )

                errorMessage?.let { error ->
                    ConduitChatCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 4.dp),
                        cornerRadius = 14.dp,
                        tint = ConduitColors.Error.copy(alpha = 0.10f),
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.Error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                val current = page
                when {
                    current == null && loadError != null -> {
                        PulseErrorView(
                            message = loadError.orEmpty(),
                            onRetry = { reload() },
                        )
                    }
                    current == null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = ConduitColors.Accent)
                        }
                    }
                    pulseState?.enabled == false && current.cards.isEmpty() -> {
                        PulseUnavailableView(
                            message = tr("Pulse is not enabled on this Hermes dashboard."),
                            onOpenSettings = { showSettings = true },
                        )
                    }
                    current.cards.isEmpty() -> {
                        PullToRefreshBox(
                            isRefreshing = refreshing,
                            onRefresh = { refreshing = true; reload() },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            PulseEmptyFeedView(
                                page = current,
                                quieting = settingsBusy,
                                onEndQuiet = { setQuietForToday(false) },
                                onOpenLeftOut = { openLeftOutSheet() },
                            )
                        }
                    }
                    else -> {
                        val lay = layout ?: PulseLayout()
                        val visibleBriefs = lay.briefs.filter { shown(it.card) }
                        val visibleOpen = lay.open.filter { shown(it) }
                        val bottomInset = bottomChromeInsets().asPaddingValues().calculateBottomPadding()
                        val extraUndoPad = if (undo != null) 76.dp else 32.dp

                        PullToRefreshBox(
                            isRefreshing = refreshing,
                            onRefresh = { refreshing = true; reload() },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            ReadableContentWidth(
                                modifier = Modifier.fillMaxSize(),
                                maxWidth = ConduitReadableWidth.CHAT_BASE,
                            ) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .conduitSoftEdgeFade(bottom = 28.dp),
                                    contentPadding = PaddingValues(
                                        start = ConduitSpacing.ScreenHorizontal,
                                        end = ConduitSpacing.ScreenHorizontal,
                                        top = 8.dp,
                                        bottom = bottomInset + extraUndoPad,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    current.trouble?.let { trouble ->
                                        item(key = "trouble") {
                                            SettingsNoticeBanner(message = trouble)
                                        }
                                    }
                                    if (current.quietNow != null) {
                                        item(key = "quiet_banner") {
                                            PulseQuietBanner(
                                                page = current,
                                                quieting = settingsBusy,
                                                onEndQuiet = {
                                                    if (current.quietNow == PulseQuietReason.UNTIL) {
                                                        setQuietForToday(false)
                                                    } else {
                                                        scrollSettingsToQuiet = true
                                                        showSettings = true
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    if (filters.isNotEmpty()) {
                                        item(key = "filters") {
                                            PulseFilterStrip(
                                                filters = filters,
                                                pickedKey = picked,
                                                onPick = { key ->
                                                    Haptics.tap(view)
                                                    pickedFilter = key
                                                },
                                            )
                                        }
                                    }
                                    items(visibleBriefs, key = { "brief_${it.id}" }) { brief ->
                                        val folded = briefFoldOverrides[brief.id]
                                            ?: (!brief.isSummary && brief.isHandled)
                                        PulseBriefSectionCard(
                                            brief = brief,
                                            folded = folded,
                                            actions = actions,
                                            onToggleFold = {
                                                briefFoldOverrides = briefFoldOverrides + (brief.id to !folded)
                                            },
                                        )
                                    }
                                    items(visibleOpen, key = { "open_${it.id}" }) { card ->
                                        PulseCardItem(card = card, actions = actions)
                                    }
                                    if (lay.isCaughtUp && visibleOpen.isEmpty()) {
                                        item(key = "caught_up") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 12.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = ConduitColors.Success,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = tr("You're all caught up."),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = ConduitColors.TextSecondary,
                                                )
                                            }
                                        }
                                    }
                                    if (picked == null && lay.clearedCount > 0) {
                                        item(key = "cleared_header") {
                                            ConduitSectionHeader(
                                                title = tr("Done and cleared"),
                                                count = lay.clearedCount,
                                                collapsed = !showsCleared,
                                                onToggleCollapse = {
                                                    Haptics.tap(view)
                                                    showsCleared = !showsCleared
                                                },
                                                horizontalPadding = 2.dp,
                                            )
                                        }
                                        if (showsCleared) {
                                            val clearedRows = buildList {
                                                lay.clearedBriefs.forEach { brief ->
                                                    if (brief.items.isEmpty()) add(brief.card) else addAll(brief.items)
                                                }
                                                addAll(lay.cleared)
                                            }
                                            items(clearedRows, key = { "cleared_${it.id}" }) { card ->
                                                PulseClearedCardRow(
                                                    card = card,
                                                    busy = card.id in busyCards,
                                                    onUndoDone = { actions.onUndoDone(card) },
                                                    onPutBack = { actions.onPutBack(card) },
                                                    onUndoProposal = { actions.onUndoProposal(card) },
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

            undo?.let { banner ->
                PulseUndoBar(
                    banner = banner,
                    onUndo = {
                        Haptics.tap(view)
                        undo = null
                        when (banner) {
                            is PulseUndoBanner.Done -> {
                                val card = page?.cards?.firstOrNull { it.id == banner.cardId } ?: return@PulseUndoBar
                                act(card) { api?.markDone(card.id, done = false) }
                            }
                            is PulseUndoBanner.Dismissed -> {
                                val card = page?.cards?.firstOrNull { it.id == banner.cardId } ?: return@PulseUndoBar
                                act(card) { api?.dismiss(card.id, dismissed = false) }
                            }
                            is PulseUndoBanner.LearnedLesson -> {
                                scope.launch {
                                    runCatchingDashboard { api?.undoLesson(banner.lessonId) }
                                        .onSuccess { updated ->
                                            if (updated != null) learned = updated
                                            loadFeed()
                                        }
                                        .onFailure { errorMessage = messageOf(it) }
                                }
                            }
                        }
                    },
                    onDismiss = { undo = null },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(bottomChromeInsets())
                        .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 14.dp)
                        .widthIn(max = 560.dp),
                )
            }
        }
    }

    if (showQuietDialog) {
        PulseQuietControlDialog(
            quietNow = page?.quietNow,
            quietEndsAt = page?.quietEndsAt,
            busy = settingsBusy,
            onQuietToday = {
                showQuietDialog = false
                setQuietForToday(true)
            },
            onEndQuiet = {
                showQuietDialog = false
                setQuietForToday(false)
            },
            onOpenQuietSettings = {
                showQuietDialog = false
                scrollSettingsToQuiet = true
                showSettings = true
            },
            onCancel = { showQuietDialog = false },
        )
    }

    restCard?.let { card ->
        val choices = PulseRest.choices(night = page?.night, briefMinutes = page?.briefTime)
        val canForGood = !card.canBeDone && !card.isProposal
        PulseSnoozeDialog(
            card = card,
            choices = choices,
            canDismissForGood = canForGood,
            onPickRest = { rest ->
                restCard = null
                act(card) {
                    val answer = api?.dismiss(card.id, dismissed = true, until = rest)
                    val message = answer?.restUntil?.let { back ->
                        PulseRest.returning(back).undoMessage
                    } ?: rest.undoMessage
                    undo = PulseUndoBanner.Dismissed(card.id, message)
                }
            },
            onDismissForGood = {
                restCard = null
                act(card) {
                    api?.dismiss(card.id, dismissed = true)
                    undo = PulseUndoBanner.Dismissed(
                        card.id,
                        tr("Moved to Done and cleared. Pulse learned nothing from it."),
                    )
                }
            },
            onCancel = { restCard = null },
        )
    }

    reasonCard?.let { card ->
        PulseDownReasonDialog(
            reasons = PulseDownReason.entries,
            onSelect = { reason ->
                reasonCard = null
                act(card) {
                    val rated = api?.rate(card.id, up = false, reason = reason)
                    val lesson = rated?.lessons?.firstOrNull()
                    if (lesson != null) {
                        undo = PulseUndoBanner.LearnedLesson(lesson.id, lesson.text)
                    } else {
                        rated?.restUntil?.let { back ->
                            undo = PulseUndoBanner.Dismissed(card.id, PulseRest.returning(back).undoMessage)
                        }
                    }
                }
            },
            onCancel = { reasonCard = null },
        )
    }

    if (showsLearnedSheet) {
        ModalBottomSheet(
            onDismissRequest = { showsLearnedSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = ConduitRadius.Sheet, topEnd = ConduitRadius.Sheet),
        ) {
            PulseLearnedSheet(
                learned = learned,
                loading = learnedLoading,
                error = learnedError,
                onSetLevel = { kind, level ->
                    scope.launch {
                        runCatchingDashboard { api?.setLevel(level, kind) }
                            .onSuccess { updated ->
                                if (updated != null) learned = updated
                                loadFeed()
                            }
                            .onFailure { errorMessage = messageOf(it) }
                    }
                },
                onUndoLesson = { lessonId ->
                    scope.launch {
                        runCatchingDashboard { api?.undoLesson(lessonId) }
                            .onSuccess { updated ->
                                if (updated != null) learned = updated
                                loadFeed()
                            }
                            .onFailure { errorMessage = messageOf(it) }
                    }
                },
                onResetPreference = { preference ->
                    scope.launch {
                        runCatchingDashboard { api?.resetPreference(preference) }
                            .onSuccess { updated ->
                                if (updated != null) learned = updated
                                loadFeed()
                            }
                            .onFailure { errorMessage = messageOf(it) }
                    }
                },
                onRetry = { scope.launch { loadLearned() } },
                onDismiss = { showsLearnedSheet = false },
            )
        }
    }

    if (showsLeftOutSheet) {
        ModalBottomSheet(
            onDismissRequest = { showsLeftOutSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = ConduitRadius.Sheet, topEnd = ConduitRadius.Sheet),
        ) {
            PulseLeftOutSheet(
                entries = leftOut,
                loading = leftOutLoading,
                error = leftOutError,
                onBringUp = { id ->
                    scope.launch {
                        runCatchingDashboard { api?.bringUp(id) }
                            .onSuccess { brought ->
                                leftOut = leftOut.map {
                                    if (it.id == id) it.copy(cardId = brought?.id ?: it.cardId) else it
                                }
                                showsLeftOutSheet = false
                                loadFeed()
                            }
                            .onFailure { errorMessage = messageOf(it) }
                    }
                },
                onRetry = { scope.launch { loadLeftOut() } },
                onDismiss = { showsLeftOutSheet = false },
            )
        }
    }
}

@Composable
private fun PulseFeedTopBar(
    newCount: Int,
    isQuiet: Boolean,
    quieting: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onQuietClick: () -> Unit,
    onOpenLeftOut: () -> Unit,
    onOpenLearned: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    ClampedFontScale(maxFontScale = 1.35f) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (showBackButton) {
                    ConduitCircleButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = tr("Back"),
                        onClick = onBack,
                        size = 40.dp,
                        iconSize = 20.dp,
                    )
                }
                Text(
                    text = tr("Pulse"),
                    style = MaterialTheme.typography.headlineMedium,
                    color = ConduitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (newCount > 0) {
                    Text(
                        text = trf("%s new", newCount),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = ConduitColors.OnAccent,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ConduitColors.Accent)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            ConduitControlCapsule {
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Bedtime,
                    contentDescription = if (isQuiet) tr("Pulse is quiet") else tr("Quiet Pulse for today"),
                    enabled = !quieting,
                    tint = if (isQuiet) ConduitColors.Scheduled else ConduitColors.TextPrimary,
                    dotColor = if (isQuiet) ConduitColors.Scheduled else null,
                    onClick = onQuietClick,
                )
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.VisibilityOff,
                    contentDescription = tr("What Pulse left out"),
                    onClick = onOpenLeftOut,
                )
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Psychology,
                    contentDescription = tr("What Pulse learned"),
                    onClick = onOpenLearned,
                )
                ConduitCapsuleIconButton(
                    icon = Icons.Rounded.Tune,
                    contentDescription = tr("Pulse settings"),
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

@Composable
private fun PulseFilterStrip(
    filters: List<PulseFilter>,
    pickedKey: String?,
    onPick: (String?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulseFilterPill(
            title = tr("All"),
            count = filters.sumOf { it.count },
            selected = pickedKey == null,
            tone = null,
            onClick = { onPick(null) },
        )
        filters.forEach { filter ->
            PulseFilterPill(
                title = filter.title,
                count = filter.count,
                selected = pickedKey == filter.key,
                tone = filter.tone,
                onClick = { onPick(filter.key) },
            )
        }
    }
}

@Composable
private fun PulseFilterPill(
    title: String,
    count: Int,
    selected: Boolean,
    tone: PulseLookState?,
    onClick: () -> Unit,
) {
    val toneColor = when (tone) {
        PulseLookState.WARN -> ConduitColors.Attention
        PulseLookState.FAIL -> ConduitColors.Error
        else -> ConduitColors.Accent
    }
    ConduitGlassControl(
        cornerRadius = 20.dp,
        tint = if (selected) toneColor.copy(alpha = 0.16f) else Color.Transparent,
        onClick = onClick,
        modifier = Modifier.heightIn(min = 36.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = when {
                    tone == PulseLookState.WARN -> ConduitColors.Attention
                    tone == PulseLookState.FAIL -> ConduitColors.Error
                    selected -> ConduitColors.TextPrimary
                    else -> ConduitColors.TextSecondary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = if (selected) toneColor else ConduitColors.TextSecondary,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) toneColor.copy(alpha = 0.16f) else ConduitColors.CardFill)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun PulseBriefSectionCard(
    brief: PulseLayout.Brief,
    folded: Boolean,
    actions: PulseCardActions,
    onToggleFold: () -> Unit,
) {
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()
    val chevronRotation by animateFloatAsState(
        targetValue = if (folded) -90f else 0f,
        animationSpec = ConduitMotion.easeSpec(reduceMotion = reduceMotion),
        label = "briefFoldChevron",
    )

    ConduitChatCard(
        cornerRadius = ConduitRadius.ChatCard,
        tint = ConduitColors.Accent.copy(alpha = 0.06f),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) {
                        Haptics.tap(view)
                        onToggleFold()
                    }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(ConduitColors.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WbSunny,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("Morning brief"),
                        style = MaterialTheme.typography.titleMedium,
                        color = ConduitColors.TextPrimary,
                    )
                    val subtitle = when {
                        brief.isSummary -> tr("Summary")
                        brief.isHandled -> tr("All handled")
                        else -> trf("%s left", brief.left)
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = if (brief.isHandled) ConduitColors.Success else ConduitColors.Accent,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (folded) tr("Expand morning brief") else tr("Collapse morning brief"),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(22.dp).rotate(chevronRotation),
                )
            }

            AnimatedVisibility(
                visible = !folded,
                enter = expandVertically(ConduitMotion.easeSpec(reduceMotion)) +
                    fadeIn(ConduitMotion.settleSpec(reduceMotion)),
                exit = shrinkVertically(ConduitMotion.easeSpec(reduceMotion)) +
                    fadeOut(ConduitMotion.settleSpec(reduceMotion)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val parts = brief.card.look?.briefParts
                    if (parts != null && !(parts.summary.isEmpty() && parts.today.isEmpty() && parts.open.isEmpty() && parts.held == 0)) {
                        PulseBriefPartsView(parts)
                    } else if (brief.card.news.isNotEmpty()) {
                        Text(
                            text = brief.card.news,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextPrimary,
                        )
                    }
                    brief.items.forEach { child ->
                        HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                        PulseCardItem(card = child, actions = actions)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PulseCardItem(
    card: PulseCard,
    actions: PulseCardActions,
) {
    val uriHandler = LocalUriHandler.current
    val isBusy = card.id in actions.busy
    val isNew = card.id in actions.newIds && !card.isCleared
    val whyExpanded = card.id in actions.expandedWhy
    val look = card.look
    val visual = look?.takeIf { it.drawsBody }?.let { rememberPulseLookVisual(it.body) }
    val cardTint = when {
        card.isProposal -> ConduitColors.Accent.copy(alpha = 0.06f)
        visual?.washesCard == true -> visual.tint.copy(alpha = 0.09f)
        else -> Color.Transparent
    }
    val dateBody = look?.body as? PulseLookBody.Date

    ConduitChatCard(cornerRadius = ConduitRadius.ChatCard, tint = cardTint) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (dateBody != null && visual != null) {
                PulseDateColumn(
                    dayEpochMs = dateBody.day,
                    tint = visual.tint,
                    modifier = Modifier.fillMaxHeight(),
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(15.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                // Header: Category heading + NEW pill + subtle thumbs rating
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = card.heading,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = visual?.tint ?: ConduitColors.Accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isNew) {
                            Text(
                                text = tr("NEW"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = ConduitColors.OnAccent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(ConduitColors.Accent)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }

                    if (card.isRatable && !card.isCleared) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { actions.onRateUp(card) },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .size(34.dp)
                                    .semantics { contentDescription = tr("Helpful") },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ThumbUp,
                                    contentDescription = null,
                                    tint = if (card.rating == "up") ConduitColors.Success else ConduitColors.TextTertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(
                                onClick = { actions.onRateDown(card) },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .size(34.dp)
                                    .semantics { contentDescription = tr("Not helpful") },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ThumbDown,
                                    contentDescription = null,
                                    tint = if (card.rating == "down") ConduitColors.Error else ConduitColors.TextTertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // Native PulseLook visual above the words
                if (look != null && look.drawsBody && visual?.place != PulseLookPlace.UNDER) {
                    PulseLookBodyView(look = look, framed = true)
                }

                val headline = look?.line?.takeIf { it.isNotEmpty() } ?: card.title
                if (headline.isNotEmpty()) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = ConduitColors.TextPrimary,
                    )
                }
                val detail = look?.detail?.takeIf { it.isNotEmpty() } ?: card.news
                if (detail.isNotEmpty() && detail != headline) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextPrimary.copy(alpha = 0.90f),
                    )
                }
                if (card.quote.isNotEmpty() && !card.drawsPromise) {
                    Text(
                        text = "“${card.quote}”",
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.TextSecondary,
                    )
                }

                // Native PulseLook visual under the words (Steps checklist / drawn board)
                if (look != null && look.drawsBody && visual?.place == PulseLookPlace.UNDER) {
                    PulseLookBodyView(look = look, framed = true)
                }

                // Source link pill (chat or Kanban task)
                if (pulseCardHasChat(card, actions.homeChatId)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(ConduitColors.Accent.copy(alpha = 0.08f))
                            .clickable(enabled = !isBusy, role = Role.Button) {
                                actions.onOpenChat(card.chatId, card.profile.ifEmpty { null })
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChatBubbleOutline,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = card.chatTitle.ifEmpty { tr("Open source chat") },
                            style = MaterialTheme.typography.labelMedium,
                            color = ConduitColors.Accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    card.kanbanTask?.let { task ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(ConduitColors.Accent.copy(alpha = 0.08f))
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ViewColumn,
                                contentDescription = null,
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = trf("Kanban task %s", task),
                                style = MaterialTheme.typography.labelMedium,
                                color = ConduitColors.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Proposal block OR crisp 2-button action cap + quiet Not now
                val proposal = card.proposal
                if (card.isProposal && proposal != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ConduitColors.CardFill)
                            .border(0.5.dp, ConduitColors.CardStroke, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(ConduitColors.Accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (proposal.isEvent) Icons.Rounded.Event else Icons.Rounded.TaskAlt,
                                    contentDescription = null,
                                    tint = ConduitColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (proposal.line.isNotEmpty()) {
                                    Text(
                                        text = proposal.line,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ConduitColors.TextPrimary,
                                    )
                                }
                                if (proposal.stateText.isNotEmpty()) {
                                    Text(
                                        text = proposal.stateText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ConduitColors.Accent,
                                    )
                                }
                                if (proposal.note.isNotEmpty()) {
                                    Text(
                                        text = proposal.note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextSecondary,
                                    )
                                }
                            }
                        }
                        if (proposal.isOpen) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (proposal.state == PulseProposal.State.WAITING) {
                                    ConduitAccentButton(
                                        label = tr("Add"),
                                        style = AccentButtonStyle.PRIMARY,
                                        enabled = !isBusy && !proposal.isInFlight,
                                        onClick = { actions.onAddProposal(card) },
                                    )
                                }
                                ConduitAccentButton(
                                    label = tr("Not now"),
                                    style = AccentButtonStyle.TONAL,
                                    enabled = !isBusy && !proposal.isInFlight,
                                    onClick = { actions.onDismissProposal(card) },
                                )
                            }
                        } else if (proposal.canUndo) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ConduitAccentButton(
                                    label = tr("Undo"),
                                    style = AccentButtonStyle.TONAL,
                                    enabled = !isBusy && !proposal.isInFlight,
                                    onClick = { actions.onUndoProposal(card) },
                                )
                            }
                        }
                    }
                } else if (!card.isCleared) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        var primaryShown = 0
                        val askAction = look?.ask
                        if (askAction != null && primaryShown < 2) {
                            primaryShown++
                            ConduitAccentButton(
                                label = askAction.label.ifEmpty { tr("Ask") },
                                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                                style = AccentButtonStyle.PRIMARY,
                                enabled = !isBusy,
                                onClick = { actions.onAsk(card, askAction) },
                            )
                        } else if (card.isActionable && primaryShown < 2) {
                            primaryShown++
                            ConduitAccentButton(
                                label = tr("Do it"),
                                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                                style = AccentButtonStyle.PRIMARY,
                                enabled = !isBusy,
                                onClick = { actions.onDoIt(card) },
                            )
                        }
                        look?.extraActions.orEmpty().forEach { extra ->
                            if (primaryShown >= 2) return@forEach
                            primaryShown++
                            ConduitAccentButton(
                                label = extra.label.ifEmpty { extra.does },
                                icon = when (extra.does) {
                                    "open" -> Icons.AutoMirrored.Rounded.OpenInNew
                                    "draft" -> Icons.Rounded.EditNote
                                    else -> null
                                },
                                style = AccentButtonStyle.TONAL,
                                enabled = !isBusy,
                                onClick = {
                                    when (extra.does) {
                                        "open" -> extra.url?.let { runCatching { uriHandler.openUri(it) } }
                                        "draft" -> actions.onShareDraft(extra.value)
                                        else -> Unit
                                    }
                                },
                            )
                        }
                        if (card.canBeDone && primaryShown < 2) {
                            primaryShown++
                            ConduitAccentButton(
                                label = tr("Done"),
                                icon = Icons.Rounded.Check,
                                style = AccentButtonStyle.TONAL,
                                enabled = !isBusy,
                                onClick = { actions.onDone(card) },
                            )
                        }
                        TextButton(
                            onClick = { actions.onNotNow(card) },
                            enabled = !isBusy,
                        ) {
                            Text(tr("Not now"), color = ConduitColors.TextSecondary)
                        }
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = card.clearedTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = ConduitColors.TextSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        if (card.doneAt != null) {
                            TextButton(onClick = { actions.onUndoDone(card) }, enabled = !isBusy) {
                                Text(tr("Undo"))
                            }
                        } else if (card.dismissedAt != null) {
                            TextButton(onClick = { actions.onPutBack(card) }, enabled = !isBusy) {
                                Text(tr("Put back"))
                            }
                        }
                    }
                }

                // Quiet "Why?" / "Hide why" disclosure
                if (card.why.isNotEmpty() || card.learned != null || card.lookedText != null || card.backText() != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) { actions.onWhy(card.id) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = ConduitColors.TextTertiary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (whyExpanded) tr("Hide why") else tr("Why?"),
                            style = MaterialTheme.typography.labelMedium,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                    AnimatedVisibility(visible = whyExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ConduitColors.CardFill)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            card.backText()?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                            }
                            if (card.why.isNotEmpty()) {
                                Text(card.why, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
                            }
                            card.learned?.let { pref ->
                                Text(
                                    text = "${pref.subject} · ${pref.detail}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.TextTertiary,
                                )
                            }
                            card.lookedText?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextTertiary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PulseClearedCardRow(
    card: PulseCard,
    busy: Boolean,
    onUndoDone: () -> Unit,
    onPutBack: () -> Unit,
    onUndoProposal: () -> Unit = {},
) {
    ConduitSettingsCard(cornerRadius = 16.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = card.title.ifEmpty { card.proposal?.line?.ifEmpty { null } ?: card.news.ifEmpty { card.heading } },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ConduitColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = card.clearedTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = ConduitColors.TextTertiary,
                )
            }
            when {
                card.isProposal && card.proposal?.canUndo == true ->
                    TextButton(onClick = onUndoProposal, enabled = !busy && card.proposal?.isInFlight != true) { Text(tr("Undo")) }
                card.doneAt != null -> TextButton(onClick = onUndoDone, enabled = !busy) { Text(tr("Undo")) }
                card.dismissedAt != null -> TextButton(onClick = onPutBack, enabled = !busy) { Text(tr("Put back")) }
            }
        }
    }
}

@Composable
private fun PulseQuietBanner(
    page: PulseFeedPage,
    quieting: Boolean,
    onEndQuiet: () -> Unit,
) {
    val subtitle = page.quietEndsAt?.let { PulseRest.backText(it) } ?: tr("Quiet right now")
    ConduitGlassSurface(
        cornerRadius = ConduitRadius.Banner,
        tint = ConduitColors.Scheduled.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(ConduitColors.Scheduled.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    tint = ConduitColors.Scheduled,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(tr("Pulse is quiet"), style = MaterialTheme.typography.labelLarge, color = ConduitColors.TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
            }
            ConduitAccentButton(
                label = tr("End quiet time"),
                style = AccentButtonStyle.TONAL,
                enabled = !quieting,
                onClick = onEndQuiet,
            )
        }
    }
}

@Composable
private fun PulseUndoBar(
    banner: PulseUndoBanner,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = when (banner) {
        is PulseUndoBanner.LearnedLesson -> Icons.Rounded.AutoAwesome
        is PulseUndoBanner.Done -> Icons.Rounded.CheckCircle
        is PulseUndoBanner.Dismissed -> Icons.Rounded.Bedtime
    }

    ConduitGlassSurface(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        tint = ConduitColors.Accent.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ConduitColors.Accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = banner.message,
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUndo) {
                Text(tr("Undo"), fontWeight = FontWeight.SemiBold, color = ConduitColors.Accent)
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = tr("Dismiss"),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun PulseEmptyFeedView(
    page: PulseFeedPage,
    quieting: Boolean,
    onEndQuiet: () -> Unit,
    onOpenLeftOut: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ConduitSpacing.ScreenHorizontal),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (page.quietNow != null) {
            PulseQuietBanner(page = page, quieting = quieting, onEndQuiet = onEndQuiet)
            Spacer(Modifier.height(12.dp))
        }
        ConduitEmptyState(
            icon = Icons.Rounded.NotificationsNone,
            title = tr("Nothing yet"),
            description = tr("Your reports, your morning brief, and follow-ups on what Hermes promised to check land here."),
            actionLabel = tr("What Pulse left out"),
            actionIcon = Icons.Rounded.VisibilityOff,
            onAction = onOpenLeftOut,
        )
    }
}

@Composable
private fun PulseErrorView(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ConduitEmptyState(
            icon = Icons.Rounded.CloudOff,
            title = tr("Couldn't read Pulse"),
            description = message,
            actionLabel = tr("Try again"),
            actionIcon = Icons.Rounded.Refresh,
            onAction = onRetry,
        )
    }
}

@Composable
private fun PulseUnavailableView(message: String, onOpenSettings: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ConduitEmptyState(
            icon = Icons.Rounded.AutoAwesome,
            title = tr("Pulse unavailable"),
            description = message,
            actionLabel = tr("Pulse settings"),
            actionIcon = Icons.Rounded.Tune,
            onAction = onOpenSettings,
        )
    }
}

// =================================================================================================
// Dialogs & Modal Bottom Sheets
// =================================================================================================

@Composable
private fun PulseQuietControlDialog(
    quietNow: PulseQuietReason?,
    quietEndsAt: Long?,
    busy: Boolean,
    onQuietToday: () -> Unit,
    onEndQuiet: () -> Unit,
    onOpenQuietSettings: () -> Unit,
    onCancel: () -> Unit,
) {
    val view = LocalView.current
    val isQuiet = quietNow != null
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = if (isQuiet) tr("Pulse is quiet") else tr("Quiet times"),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (isQuiet) {
                    quietEndsAt?.let { end ->
                        Text(
                            text = PulseRest.backText(end),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    if (quietNow == PulseQuietReason.UNTIL) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !busy, role = Role.Button) {
                                    Haptics.tap(view)
                                    onEndQuiet()
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WbSunny,
                                contentDescription = null,
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = tr("End quiet time"),
                                style = MaterialTheme.typography.bodyLarge,
                                color = ConduitColors.TextPrimary,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !busy, role = Role.Button) {
                                Haptics.tap(view)
                                onQuietToday()
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = ConduitColors.Scheduled,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = tr("Quiet Pulse for today"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextPrimary,
                        )
                    }
                }
                HorizontalDivider(color = ConduitColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            Haptics.tap(view)
                            onOpenQuietSettings()
                        }
                        .padding(vertical = 12.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = tr("Quiet times settings"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ConduitColors.TextSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(tr("Cancel"), color = ConduitColors.TextSecondary) }
        },
    )
}

@Composable
private fun PulseSnoozeDialog(
    card: PulseCard,
    choices: List<PulseRest>,
    canDismissForGood: Boolean,
    onPickRest: (PulseRest) -> Unit,
    onDismissForGood: () -> Unit,
    onCancel: () -> Unit,
) {
    val view = LocalView.current
    val heading = card.heading.ifEmpty { tr("Not now") }
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "${tr("Not now")} · $heading",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                choices.forEach { rest ->
                    val icon = when (rest) {
                        PulseRest.LATER_TODAY -> Icons.Rounded.Schedule
                        PulseRest.TOMORROW -> Icons.Rounded.WbSunny
                        PulseRest.NEXT_WEEK -> Icons.Rounded.CalendarMonth
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                Haptics.tap(view)
                                onPickRest(rest)
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = rest.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextPrimary,
                        )
                    }
                }
                if (canDismissForGood) {
                    HorizontalDivider(color = ConduitColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                Haptics.tap(view)
                                onDismissForGood()
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DoNotDisturbOn,
                            contentDescription = null,
                            tint = ConduitColors.Error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = tr("Don't bring it back"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.Error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(tr("Cancel"), color = ConduitColors.TextSecondary) }
        },
    )
}

@Composable
private fun PulseDownReasonDialog(
    reasons: List<PulseDownReason>,
    onSelect: (PulseDownReason?) -> Unit,
    onCancel: () -> Unit,
) {
    val view = LocalView.current
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = tr("Why wasn't this useful?"),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                reasons.forEach { reason ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                Haptics.tap(view)
                                onSelect(reason)
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = when (reason) {
                                PulseDownReason.NOT_RELEVANT -> Icons.Rounded.VisibilityOff
                                PulseDownReason.ALREADY_KNEW -> Icons.Rounded.CheckCircle
                                PulseDownReason.TOO_LATE -> Icons.Rounded.Schedule
                                PulseDownReason.TOO_OFTEN -> Icons.Rounded.NotificationsNone
                                PulseDownReason.WRONG_TIME -> Icons.Rounded.Bedtime
                            },
                            contentDescription = null,
                            tint = ConduitColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = reason.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ConduitColors.TextPrimary,
                        )
                    }
                }
                HorizontalDivider(color = ConduitColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            Haptics.tap(view)
                            onSelect(null)
                        }
                        .padding(vertical = 12.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ThumbDown,
                        contentDescription = null,
                        tint = ConduitColors.TextTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = tr("Just thumbs down"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ConduitColors.TextSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(tr("Cancel"), color = ConduitColors.TextSecondary) }
        },
    )
}

@Composable
private fun PulseLearnedSheet(
    learned: PulseLearned?,
    loading: Boolean,
    error: String?,
    onSetLevel: (kind: String, level: PulseLevel) -> Unit,
    onUndoLesson: (Int) -> Unit,
    onResetPreference: (PulsePreference?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    var confirmResetAll by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSheetHeader(title = tr("What Pulse learned"), onDismiss = onDismiss)
        when {
            loading && learned == null -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalArrangement = Arrangement.Center,
                ) { CircularProgressIndicator(color = ConduitColors.Accent) }
            }
            error != null && learned == null -> {
                ConduitEmptyState(
                    icon = Icons.Rounded.AutoAwesome,
                    title = tr("Couldn't load Pulse learning"),
                    description = error,
                    actionLabel = tr("Try again"),
                    actionIcon = Icons.Rounded.Refresh,
                    onAction = onRetry,
                )
            }
            learned != null -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (learned.levels.isNotEmpty()) {
                        item(key = "levels_header") {
                            ConduitSectionHeader(
                                title = tr("Loudness by kind"),
                                horizontalPadding = 4.dp,
                            )
                        }
                        item(key = "levels_card") {
                            ConduitSettingsCard {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    learned.levels.entries.forEachIndexed { idx, (kind, level) ->
                                        if (idx > 0) {
                                            HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                                        }
                                        LevelPickerRow(
                                            kind = kind,
                                            level = level,
                                            onSetLevel = { onSetLevel(kind, it) },
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "levels_footer") {
                            Text(
                                text = tr("Pulse adjusts these as you rate cards, or you can pick a level yourself."),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }

                    item(key = "prefs_header") {
                        ConduitSectionHeader(
                            title = tr("Learned preferences"),
                            count = learned.preferences.size,
                            horizontalPadding = 4.dp,
                            trailing = if (learned.preferences.isNotEmpty()) {
                                {
                                    TextButton(onClick = { confirmResetAll = true }) {
                                        Text(tr("Start over"), color = ConduitColors.Error)
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                    if (learned.preferences.isEmpty()) {
                        item(key = "no_prefs") {
                            Text(
                                text = tr("Nothing yet. Rate Pulse's cards and what it learns shows up here."),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(learned.preferences, key = { "pref_${it.scope}_${it.value}" }) { pref ->
                            ConduitSettingsCard(cornerRadius = 16.dp) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = pref.subject,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = ConduitColors.TextPrimary,
                                        )
                                        Text(
                                            text = pref.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ConduitColors.TextSecondary,
                                        )
                                    }
                                    if (pref.scope != "all") {
                                        TextButton(
                                            onClick = {
                                                Haptics.tap(view)
                                                onResetPreference(pref)
                                            },
                                        ) { Text(tr("Reset")) }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "lessons_header") {
                        ConduitSectionHeader(
                            title = tr("Lessons"),
                            count = learned.lessons.size,
                            horizontalPadding = 4.dp,
                        )
                    }
                    if (learned.lessons.isEmpty()) {
                        item(key = "no_lessons") {
                            Text(
                                text = tr("Nothing yet. Rate Pulse's cards and what it learns shows up here."),
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(learned.lessons, key = { "lesson_${it.id}" }) { lesson ->
                            ConduitSettingsCard(cornerRadius = 16.dp) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = lesson.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = ConduitColors.TextPrimary,
                                        )
                                        lesson.causeText()?.let { cause ->
                                            Text(
                                                text = cause,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = ConduitColors.TextSecondary,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            Haptics.tap(view)
                                            onUndoLesson(lesson.id)
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(tr("Undo"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmResetAll) {
        ConfirmationDialog(
            title = tr("Start over?"),
            message = tr("Forget everything Pulse learned from your ratings, Do it and Done?"),
            confirmLabel = tr("Start over"),
            isDestructive = true,
            onConfirm = {
                confirmResetAll = false
                onResetPreference(null)
            },
            onDismiss = { confirmResetAll = false },
        )
    }
}

@Composable
private fun LevelPickerRow(
    kind: String,
    level: PulseLevel,
    onSetLevel: (PulseLevel) -> Unit,
) {
    val view = LocalView.current
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    expanded = true
                }
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (level == PulseLevel.OFF) Icons.Rounded.Bedtime else Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = if (level == PulseLevel.OFF) ConduitColors.TextTertiary else ConduitColors.Accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = PulseCardKind.name(kind),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = ConduitColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = level.title,
                style = MaterialTheme.typography.labelMedium,
                color = ConduitColors.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp),
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        ConduitDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PulseLevel.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.title) },
                    onClick = {
                        expanded = false
                        if (option != level) {
                            Haptics.tap(view)
                            onSetLevel(option)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PulseLeftOutSheet(
    entries: List<PulseLeftOut>,
    loading: Boolean,
    error: String?,
    onBringUp: (Int) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    Column(modifier = Modifier.fillMaxWidth()) {
        ConduitSheetHeader(title = tr("What Pulse left out"), onDismiss = onDismiss)
        when {
            loading && entries.isEmpty() -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalArrangement = Arrangement.Center,
                ) { CircularProgressIndicator(color = ConduitColors.Accent) }
            }
            error != null && entries.isEmpty() -> {
                ConduitEmptyState(
                    icon = Icons.Rounded.VisibilityOff,
                    title = tr("Couldn't load left-out items"),
                    description = error,
                    actionLabel = tr("Try again"),
                    actionIcon = Icons.Rounded.Refresh,
                    onAction = onRetry,
                )
            }
            entries.isEmpty() -> {
                ConduitEmptyState(
                    icon = Icons.Rounded.VisibilityOff,
                    title = tr("Nothing left out"),
                    description = tr("Nothing was filtered out in the latest Pulse reports."),
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        ConduitSettingsCard(cornerRadius = 18.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = PulseCardKind.topic(entry.kind),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ConduitColors.Accent,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = entry.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ConduitColors.TextPrimary,
                                )
                                Text(
                                    text = entry.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.TextSecondary,
                                )
                                entry.learned?.let { pref ->
                                    Text(
                                        text = "${pref.subject} · ${pref.detail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextTertiary,
                                    )
                                }
                                if (entry.chatTitle.isNotEmpty() && entry.learned == null) {
                                    Text(
                                        text = trf("From “%s”", entry.chatTitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextTertiary,
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    if (entry.cardId != null) {
                                        SettingsStatusPill(
                                            label = tr("Brought up"),
                                            color = ConduitColors.Success,
                                        )
                                    } else {
                                        ConduitAccentButton(
                                            label = tr("Bring it up"),
                                            style = AccentButtonStyle.TONAL,
                                            onClick = {
                                                Haptics.tap(view)
                                                onBringUp(entry.id)
                                            },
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
}

// =================================================================================================
// Dedicated Pulse Settings Subpage (via SettingsSubpageScaffold)
// =================================================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PulseSettingsSubpage(
    state: PulseState?,
    loadError: String?,
    errorMessage: String?,
    notice: String?,
    busy: Boolean,
    watchesSpots: Boolean,
    spotRoomFull: Boolean,
    scrollToQuiet: Boolean,
    onConsumedScrollToQuiet: () -> Unit,
    onRetryLoad: () -> Unit,
    onBack: () -> Unit,
    onChange: (JsonObject) -> Unit,
    onChangeWatching: (JsonObject) -> Unit,
    onSetupPulse: () -> Unit,
    onPinHomeChat: () -> Unit,
    onSendReportNow: () -> Unit,
) {
    val view = LocalView.current
    val listState = rememberLazyListState()
    var confirmInboxOff by remember { mutableStateOf(false) }

    LaunchedEffect(scrollToQuiet, state?.enabled, errorMessage, notice) {
        if (scrollToQuiet && state?.enabled == true) {
            val quietIndex = (if (errorMessage != null) 1 else 0) + (if (notice != null) 1 else 0) + 4
            listState.animateScrollToItem(index = quietIndex)
            onConsumedScrollToQuiet()
        }
    }

    SettingsSubpageScaffold(
        title = tr("Pulse"),
        subtitle = state?.profile?.let { profileDisplayName(it) },
        onBack = onBack,
        listState = listState,
    ) {
        when {
            state == null && loadError != null -> {
                item(key = "settings_load_error") {
                    ConduitEmptyState(
                        icon = Icons.Rounded.CloudOff,
                        title = tr("Couldn't read Pulse's settings"),
                        description = loadError,
                        actionLabel = tr("Try again"),
                        actionIcon = Icons.Rounded.Refresh,
                        onAction = onRetryLoad,
                    )
                }
            }
            state == null -> {
                item(key = "settings_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = ConduitColors.Accent)
                    }
                }
            }
            else -> {
                errorMessage?.let { err ->
                    item(key = "settings_err") {
                        SettingsNoticeBanner(message = err, isError = true)
                    }
                }
                notice?.let { note ->
                    item(key = "settings_notice") {
                        SettingsNoticeBanner(message = note, isPositive = true)
                    }
                }

                // 1. Overview & Home Chat
                item(key = "sec_overview_hdr") {
                    ConduitSectionHeader(title = tr("Pulse"), horizontalPadding = 4.dp)
                }
                item(key = "sec_overview") {
                    ConduitSettingsCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsToggleRow(
                                title = tr("Enable Pulse"),
                                subtitle = tr("Read chats, track promises, and surface cards on the Pulse screen."),
                                icon = Icons.Rounded.AutoAwesome,
                                iconTint = ConduitColors.Accent,
                                checked = state.enabled,
                                enabled = !busy,
                                onCheckedChange = { on ->
                                    onChange(buildJsonObject { put("enabled", on) })
                                },
                            )
                            if (state.enabled) {
                                ConduitHairlineDivider()
                                val statusText = when {
                                    state.running -> tr("Pulse is running on the dashboard.")
                                    state.hermesTooOld -> tr("This Hermes is too old to run Pulse. Update Hermes, then restart the dashboard.")
                                    else -> tr("The dashboard isn't running Pulse. Restart it after updating the plugin.")
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (state.running) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = if (state.running) ConduitColors.Success else ConduitColors.Attention,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.running) ConduitColors.TextSecondary else ConduitColors.Attention,
                                    )
                                }
                            }
                            if (state.staleBuild) {
                                Text(
                                    text = tr("The dashboard is running an older copy of Pulse. Restart it to use the update."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.Attention,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                            if (state.homeProblem.isNotEmpty()) {
                                Text(
                                    text = state.homeProblem,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ConduitColors.Attention,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                            if (state.homeChat == null) {
                                ConduitHairlineDivider()
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = trf(
                                            "Pulse keeps its reports in a chat of its own in the profile it runs in, %s. It stays out of your chats.",
                                            profileDisplayName(state.profile ?: "default"),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextSecondary,
                                    )
                                    ConduitAccentButton(
                                        label = tr("Set up Pulse chat"),
                                        style = AccentButtonStyle.TONAL,
                                        enabled = !busy,
                                        onClick = onSetupPulse,
                                    )
                                }
                            } else if (!state.homeChat.pinned) {
                                ConduitHairlineDivider()
                                Box(modifier = Modifier.padding(14.dp)) {
                                    ConduitAccentButton(
                                        label = tr("Pin Pulse chat"),
                                        icon = Icons.Rounded.PushPin,
                                        style = AccentButtonStyle.TONAL,
                                        enabled = !busy,
                                        onClick = onPinHomeChat,
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.enabled) {
                    // 2. When Pulse speaks up
                    item(key = "sec_speak_hdr") {
                        ConduitSectionHeader(title = tr("When Pulse speaks up"), horizontalPadding = 4.dp)
                    }
                    item(key = "sec_speak") {
                        ConduitSettingsCard {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = tr("Nudging"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ConduitColors.TextSecondary,
                                        modifier = Modifier.fillMaxWidth().settingsSearchAnchor(tr("Nudging"), markOutset = 6.dp),
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PulseNudgeText.levels.forEach { level ->
                                            FilterChip(
                                                selected = state.nudge == level,
                                                onClick = {
                                                    Haptics.tap(view)
                                                    if (level != state.nudge) {
                                                        onChange(buildJsonObject { put("nudge", level) })
                                                    }
                                                },
                                                enabled = !busy,
                                                label = { Text(PulseNudgeText.title(level)) },
                                            )
                                        }
                                    }
                                    Text(
                                        text = PulseNudgeText.detail(state.nudge),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ConduitColors.TextSecondary,
                                    )
                                }
                                ConduitHairlineDivider(insetStart = 14.dp)
                                SettingsToggleRow(
                                    title = tr("Daily reports"),
                                    icon = Icons.Rounded.NotificationsActive,
                                    iconTint = ConduitColors.Accent,
                                    checked = state.dailyReport,
                                    enabled = !busy,
                                    onCheckedChange = { on ->
                                        onChange(buildJsonObject { put("daily_report", on) })
                                    },
                                )
                                ConduitHairlineDivider()
                                val briefPresets = listOf("06:00", "07:00", "08:00", "09:00")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WbSunny,
                                            contentDescription = null,
                                            tint = ConduitColors.Accent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = tr("Morning brief"),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = ConduitColors.TextPrimary,
                                            modifier = Modifier.settingsSearchAnchor(tr("Morning brief"), markOutset = 6.dp),
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            Haptics.tap(view)
                                            val idx = briefPresets.indexOf(state.briefTime)
                                            val next = briefPresets[(idx + 1) % briefPresets.size]
                                            onChange(buildJsonObject { put("brief_time", next) })
                                        },
                                        enabled = !busy,
                                    ) {
                                        Text(
                                            text = state.briefTime,
                                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                            color = ConduitColors.Accent,
                                        )
                                    }
                                }
                                if (state.reportTimes.isNotEmpty()) {
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = trf("Report times: %s", state.reportTimes.joinToString(", ")),
                                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                            color = ConduitColors.TextSecondary,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (state.reportTimes.size < PulseReportTime.MAX_COUNT) {
                                                ConduitAccentButton(
                                                    label = tr("Add a time"),
                                                    style = AccentButtonStyle.TONAL,
                                                    enabled = !busy,
                                                    onClick = {
                                                        Haptics.tap(view)
                                                        val next = PulseReportTime.normalized(
                                                            state.reportTimes + PulseReportTime.next(state.reportTimes),
                                                        )
                                                        onChange(
                                                            buildJsonObject {
                                                                put("report_times", buildJsonArray {
                                                                    next.forEach { add(JsonPrimitive(it)) }
                                                                })
                                                            },
                                                        )
                                                    },
                                                )
                                            }
                                            if (state.reportTimes.size > 1) {
                                                TextButton(
                                                    onClick = {
                                                        Haptics.tap(view)
                                                        val next = state.reportTimes.dropLast(1)
                                                        onChange(
                                                            buildJsonObject {
                                                                put("report_times", buildJsonArray {
                                                                    next.forEach { add(JsonPrimitive(it)) }
                                                                })
                                                            },
                                                        )
                                                    },
                                                    enabled = !busy,
                                                ) {
                                                    Text(tr("Remove last"), color = ConduitColors.TextSecondary)
                                                }
                                            }
                                        }
                                    }
                                }
                                state.privatePushes?.let { hides ->
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Hide private reminders on Lock Screen"),
                                        checked = hides,
                                        enabled = !busy,
                                        onCheckedChange = { on ->
                                            onChange(buildJsonObject { put("private_pushes", on) })
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 3. Quiet times & Night
                    item(key = "sec_quiet_hdr") {
                        ConduitSectionHeader(title = tr("Quiet times"), horizontalPadding = 4.dp)
                    }
                    item(key = "sec_quiet") {
                        ConduitSettingsCard {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = tr("Quiet days"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ConduitColors.TextSecondary,
                                        modifier = Modifier.fillMaxWidth().settingsSearchAnchor(tr("Quiet days"), markOutset = 6.dp),
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        (0..6).forEach { day ->
                                            val selected = day in state.quietDays
                                            FilterChip(
                                                selected = selected,
                                                onClick = {
                                                    Haptics.tap(view)
                                                    val next = if (selected) state.quietDays - day
                                                    else (state.quietDays + day).sorted()
                                                    onChange(
                                                        buildJsonObject {
                                                            put("quiet_days", buildJsonArray {
                                                                next.forEach { add(JsonPrimitive(it)) }
                                                            })
                                                        },
                                                    )
                                                },
                                                enabled = !busy,
                                                label = { Text(weekdayShortName(day)) },
                                            )
                                        }
                                    }
                                }
                                ConduitHairlineDivider(insetStart = 14.dp)
                                SettingsToggleRow(
                                    title = tr("Vacation quiet spell"),
                                    subtitle = state.quietUntil?.let { PulseRest.backText(it) },
                                    icon = Icons.Rounded.Bedtime,
                                    iconTint = ConduitColors.Scheduled,
                                    checked = state.quietUntil != null,
                                    enabled = !busy,
                                    onCheckedChange = { on ->
                                        onChange(
                                            buildJsonObject {
                                                if (on) {
                                                    put("quiet_until", formatWireDate(LocalDate.now().plusDays(7)))
                                                } else {
                                                    put("quiet_until", JsonNull)
                                                }
                                            },
                                        )
                                    },
                                )
                                ConduitHairlineDivider()
                                SettingsToggleRow(
                                    title = tr("Night"),
                                    subtitle = state.night?.setting?.joinToString(" – "),
                                    icon = Icons.Rounded.NightsStay,
                                    iconTint = ConduitColors.Scheduled,
                                    checked = state.night != null,
                                    enabled = !busy,
                                    onCheckedChange = { on ->
                                        onChange(
                                            buildJsonObject {
                                                put(
                                                    "night",
                                                    buildJsonArray {
                                                        if (on) {
                                                            PulseNight.default.setting.forEach { add(JsonPrimitive(it)) }
                                                        }
                                                    },
                                                )
                                            },
                                        )
                                    },
                                )
                            }
                        }
                    }

                    // 4. What Pulse reads & remembers (including Android Location / Walking past geofences)
                    item(key = "sec_reads_hdr") {
                        ConduitSectionHeader(title = tr("What Pulse reads & remembers"), horizontalPadding = 4.dp)
                    }
                    item(key = "sec_reads") {
                        ConduitSettingsCard {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                SettingsToggleRow(
                                    title = tr("Memory"),
                                    subtitle = tr("Track commitments, promises, deadlines, and yearly dates across chats."),
                                    icon = Icons.Rounded.Psychology,
                                    iconTint = ConduitColors.Accent,
                                    checked = state.memory,
                                    enabled = !busy,
                                    onCheckedChange = { on ->
                                        onChange(buildJsonObject { put("memory", on) })
                                    },
                                )
                                state.inboxDeadlines?.let { deadlines ->
                                    ConduitHairlineDivider()
                                    SettingsToggleRow(
                                        title = tr("Deadlines from Shortcuts"),
                                        checked = deadlines,
                                        enabled = !busy && state.memory,
                                        onCheckedChange = { on ->
                                            if (on) {
                                                onChange(buildJsonObject { put("inbox_deadlines", true) })
                                            } else {
                                                confirmInboxOff = true
                                            }
                                        },
                                    )
                                }
                                state.lookFirst?.let { lookFirst ->
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                    SettingsToggleRow(
                                        title = tr("Look things up first"),
                                        subtitle = tr("Before Pulse writes to you, it can check your calendar, reminders, contacts and alarms, look up places in Maps, and search the web when it follows up on a promise. It never changes anything on your phone."),
                                        icon = Icons.Rounded.Search,
                                        iconTint = ConduitColors.AuraText,
                                        checked = lookFirst,
                                        enabled = !busy,
                                        onCheckedChange = { on ->
                                            onChange(buildJsonObject { put("look_first", on) })
                                        },
                                    )
                                }
                                state.whereYouAre?.let { whereOn ->
                                    ConduitHairlineDivider()
                                    SettingsToggleRow(
                                        title = tr("Where you are"),
                                        subtitle = tr("Pulse can remind you of what you said you'd do at one of your saved places as you get there or leave, bring up something it saved for that moment, and use where you are when it looks things up."),
                                        icon = Icons.Rounded.LocationOn,
                                        iconTint = ConduitColors.Success,
                                        checked = whereOn,
                                        enabled = !busy,
                                        onCheckedChange = { on ->
                                            onChangeWatching(buildJsonObject { put("where", on) })
                                        },
                                    )
                                    if (whereOn && !state.whereReady) {
                                        Text(
                                            text = tr("Pulse can't read where you are yet: in Settings > Location, turn on Share in the background, or Resume sharing if it's paused."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ConduitColors.Attention,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        )
                                    }
                                    if (whereOn) {
                                        state.walkingPast?.let { walking ->
                                            ConduitHairlineDivider()
                                            SettingsToggleRow(
                                                title = tr("Walking past (Pulse Spots)"),
                                                subtitle = tr("Watch for a few kinds of shop near you while sharing precise location in the background. Turning this off deletes the shops your gateway kept."),
                                                checked = walking,
                                                enabled = !busy,
                                                onCheckedChange = { on ->
                                                    onChangeWatching(buildJsonObject { put("spots", on) })
                                                },
                                            )
                                            if (walking && state.whereReady && !watchesSpots) {
                                                Text(
                                                    text = tr("This phone isn't watching shops: in Settings > Location, share in the background at Precise, and allow Conduit's location all the time, with Precise location on."),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ConduitColors.Attention,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                                )
                                            } else if (walking && state.whereReady && spotRoomFull) {
                                                Text(
                                                    text = tr("This phone isn't watching shops: your saved places use all the places Android lets Conduit watch. Remove one in Settings > Location to make room."),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ConduitColors.Attention,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. Behind the scenes
                    item(key = "sec_behind_hdr") {
                        ConduitSectionHeader(title = tr("Behind the scenes"), horizontalPadding = 4.dp)
                    }
                    item(key = "sec_behind") {
                        ConduitSettingsCard {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                val totalMemory = state.memoryCounts.values.sum()
                                if (totalMemory > 0) {
                                    SettingsInfoRow(
                                        label = tr("Open memories"),
                                        value = totalMemory.toString(),
                                    )
                                    ConduitHairlineDivider(insetStart = 14.dp)
                                }
                                Box(modifier = Modifier.padding(14.dp)) {
                                    ConduitAccentButton(
                                        label = tr("Check chats now"),
                                        icon = Icons.Rounded.Refresh,
                                        style = AccentButtonStyle.TONAL,
                                        enabled = !busy,
                                        onClick = {
                                            Haptics.tap(view)
                                            onSendReportNow()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmInboxOff) {
        ConfirmationDialog(
            title = tr("Turn off deadlines from Shortcuts?"),
            message = tr("Pulse forgets the deadlines it kept from your Shortcuts inbox."),
            confirmLabel = tr("Turn off"),
            isDestructive = true,
            onConfirm = {
                confirmInboxOff = false
                onChange(buildJsonObject { put("inbox_deadlines", false) })
            },
            onDismiss = { confirmInboxOff = false },
        )
    }
}

private fun PulseLesson.causeText(): String? = when (cause) {
    "", "set", "reset" -> null
    "too often" -> tr("You said too often")
    "too late" -> tr("You said too late")
    "already knew" -> tr("You said you already knew")
    "not relevant" -> tr("You said not relevant")
    "wrong time" -> tr("You said wrong time")
    else -> when {
        cause.endsWith("thumbs up") -> tr("After thumbs up")
        cause.endsWith("thumbs down") -> tr("After thumbs down")
        else -> cause
    }
}

private fun formatWireDate(date: LocalDate): String =
    "%04d-%02d-%02d".format(Locale.US, date.year, date.monthValue, date.dayOfMonth)

private fun weekdayShortName(pluginDay: Int): String =
    DayOfWeek.of((pluginDay.coerceIn(0, 6)) + 1).getDisplayName(TextStyle.SHORT, formattingLocale())

internal fun pulseSyncFailureMessage(
    outcome: PhoneSyncOutcome,
    receipt: PhoneChangeResult? = null,
    lastError: String? = null,
): String? = when (outcome) {
    PhoneSyncOutcome.Synced ->
        if (receipt?.outcome == PhoneChangeResult.Outcome.FAILED) {
            receipt.note?.takeIf { it.isNotBlank() } ?: tr("Couldn't apply that change on this phone.")
        } else null
    is PhoneSyncOutcome.Paused -> PhoneSettingsText.pause(outcome.pause)
    is PhoneSyncOutcome.Failed -> outcome.message.takeIf { it.isNotBlank() } ?: tr("Couldn't sync with this phone.")
    PhoneSyncOutcome.Off -> tr("Calendar and phone sharing is turned off.")
    PhoneSyncOutcome.Unfinished -> lastError?.takeIf { it.isNotBlank() } ?: tr("Couldn't sync with this phone.")
}

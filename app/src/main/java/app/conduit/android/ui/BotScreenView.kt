package app.conduit.android.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.format.DateUtils
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.conduit.android.ConduitApp
import app.conduit.android.data.BotScreenApi
import app.conduit.android.data.BotScreenAvailability
import app.conduit.android.data.BotScreenKey
import app.conduit.android.data.BotScreenModel
import app.conduit.android.data.BotScreenPage
import app.conduit.android.data.BotScreenPageMessage
import app.conduit.android.data.BotScreenStatus
import app.conduit.android.data.BotScreenStream
import app.conduit.android.data.BotScreenStreamOpener
import app.conduit.android.data.BotScreenUiState
import app.conduit.android.data.BotScreenUse
import app.conduit.android.data.BotWorkRefresh
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.proto.BotProfile
import app.conduit.android.ui.orbs.ConduitOrb
import app.conduit.android.ui.orbs.OrbSize
import app.conduit.android.ui.orbs.OrbState
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitCapsuleIconButton
import app.conduit.android.ui.theme.ConduitCircleButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitControlCapsule
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitEmptyState
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitLiveDot
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitReadableWidth
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.conduitMenuItemColors
import app.conduit.android.ui.theme.conduitPressable
import app.conduit.android.ui.theme.rememberReduceMotion
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Keeps [BotScreenModel] alive across configuration changes (such as rotating into
 * full-screen landscape) while clearing it on normal dismissal.
 */
internal class BotScreenViewModel : ViewModel() {
    private var key: Triple<String, String?, Int>? = null
    var model: BotScreenModel? = null
        private set

    fun obtain(
        profile: String,
        dashboardId: String?,
        connectionId: Int,
        api: BotScreenApi,
        opener: BotScreenStreamOpener,
        releaseScope: CoroutineScope,
    ): BotScreenModel {
        val nextKey = Triple(profile, dashboardId, connectionId)
        val existing = model
        if (existing != null && key == nextKey) return existing
        existing?.close(reconnecting = key?.first == profile && key?.second == dashboardId)
        return BotScreenModel(profile, api, opener, viewModelScope, releaseScope, dashboardId = dashboardId).also {
            key = nextKey
            model = it
        }
    }

    fun clearIfMatches(target: BotScreenModel) {
        if (model === target) {
            model = null
            key = null
        }
    }
}

/**
 * A bot's screen (iOS `BotScreenSheet`): watch the headless desktop the bot's computer use and
 * browser act on, install host packages with a live log and sudo prompt, switch sandbox images,
 * see which chat is using the screen, pinch to zoom and pan, enter rotatable full-screen mode,
 * take over for a sign-in or CAPTCHA, and hand back reliably.
 */
@Composable
fun BotScreenScreen(
    connection: ConduitConnection,
    bot: BotProfile,
    onBack: () -> Unit,
    botWorkStore: BotWorkStore? = null,
    chatSessionIds: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val app = context.applicationContext as? ConduitApp
    val far = LocalFarDashboard.current
    val scope = rememberCoroutineScope()
    val api = remember(connection) { connection.botScreenApi() }
    val opener = remember(connection) { connection.botScreenOpener() }
    val releaseScope = remember(app, scope) { app?.appScope ?: scope }
    val dashboardId = remember(app, connection) {
        far?.id ?: runCatching { app?.dashboardRegistry?.activeId()?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    val vm: BotScreenViewModel? = if (LocalViewModelStoreOwner.current != null) viewModel(key = "bot-screen-${bot.name}") else null
    val model = remember(bot.name, dashboardId, connection, api, opener, vm) {
        if (api == null || opener == null) null
        else vm?.obtain(bot.name, dashboardId, System.identityHashCode(connection), api, opener, releaseScope)
            ?: BotScreenModel(bot.name, api, opener, scope, releaseScope, dashboardId = dashboardId)
    }

    var confirmsStop by rememberSaveable(bot.name) { mutableStateOf(false) }
    var showsFullScreen by rememberSaveable(bot.name) { mutableStateOf(false) }
    var typed by remember(bot.name) { mutableStateOf("") }
    var typesSecret by rememberSaveable(bot.name) { mutableStateOf(true) }
    val owner = LocalLifecycleOwner.current

    BackHandler(enabled = !showsFullScreen, onBack = onBack)
    if (model == null) {
        ConduitBackdrop(drifts = false) {
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                ConduitTopBar(
                    title = trf("%s's Screen", bot.displayLabel),
                    onBack = onBack,
                )
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ConduitEmptyState(
                        icon = ConduitIcons.Desktop,
                        title = trf("%s's Screen", bot.displayLabel),
                        description = tr("Not connected to Hermes."),
                    )
                }
            }
        }
        return
    }
    val state by model.state.collectAsStateWithLifecycle()
    val screenUse = botWorkStore?.state?.collectAsStateWithLifecycle()?.value?.snapshot(bot.name)?.screen

    LaunchedEffect(botWorkStore, bot.name) {
        val store = botWorkStore ?: return@LaunchedEffect
        while (true) {
            store.refresh(bot.name)
            val snapshot = store.state.value.snapshot(bot.name)
            if (snapshot?.isOn == false) return@LaunchedEffect
            delay(BotWorkRefresh.intervalMs(snapshot))
        }
    }
    LaunchedEffect(model) { model.load() }
    val isRunning = state.status?.isRunning == true
    LaunchedEffect(isRunning) { if (!isRunning) showsFullScreen = false }

    DisposableEffect(owner, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (activity?.isChangingConfigurations != true) model.backgrounded()
                Lifecycle.Event.ON_START -> if (model.foregrounded()) scope.launch { model.load() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            val rotating = activity?.isChangingConfigurations == true
            model.close(reconnecting = rotating)
            if (!rotating) vm?.clearIfMatches(model)
        }
    }

    val movableViewer = remember(model) {
        movableContentOf { currentState: BotScreenUiState, currentBotLabel: String, isFullScreen: Boolean, mod: Modifier ->
            ScreenViewerFrame(
                model = model,
                state = currentState,
                botLabel = currentBotLabel,
                isFullScreen = isFullScreen,
                modifier = mod,
            )
        }
    }

    val typeBarSlot: @Composable (Boolean) -> Unit = { showSpacer ->
        TypeBar(
            model = model,
            typed = typed,
            onTypedChange = { typed = it },
            secret = typesSecret,
            onToggleSecret = { typesSecret = !typesSecret },
            showSpacer = showSpacer,
        )
    }

    ConduitBackdrop(drifts = false) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                ConduitTopBar(
                    title = trf("%s's Screen", bot.displayLabel),
                    onBack = onBack,
                )
                ReadableContentWidth(
                    maxWidth = ConduitReadableWidth.SETTINGS_BASE,
                    modifier = Modifier.weight(1f),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = ConduitSpacing.ScreenHorizontal,
                                end = ConduitSpacing.ScreenHorizontal,
                                top = 8.dp,
                                bottom = 20.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD),
                    ) {
                        when (val availability = state.availability) {
                            BotScreenAvailability.Loading -> LoadingState()
                            BotScreenAvailability.Unsupported -> ConduitEmptyState(
                                icon = ConduitIcons.Desktop,
                                title = tr("No screen on this host"),
                                description = tr("A bot's screen needs Hermes on a Linux host and a recent Hermes."),
                                modifier = Modifier.padding(top = 48.dp),
                            )
                            is BotScreenAvailability.Failed -> ConduitEmptyState(
                                icon = ConduitIcons.WarningTriangle,
                                title = tr("Couldn't read the screen"),
                                description = availability.message,
                                actionLabel = tr("Try Again"),
                                actionIcon = ConduitIcons.Refresh,
                                onAction = { scope.launch { model.load() } },
                                modifier = Modifier.padding(top = 48.dp),
                            )
                            BotScreenAvailability.Available -> when (val status = state.status) {
                                null -> Unit
                                else -> when {
                                    state.isInstalling || state.installLog.isNotEmpty() -> InstallProgress(
                                        status = status,
                                        state = state,
                                        onAnswerSudo = { pwd -> scope.launch { model.answerSudo(pwd) } },
                                        onContinue = { scope.launch { model.continueAfterInstall() } },
                                    )
                                    status.imageSwitch != null -> ImageSwitchCard(
                                        image = status.imageSwitch,
                                        busy = state.busy,
                                        onApprove = { scope.launch { model.switchImage(approve = true) } },
                                        onKeep = { scope.launch { model.switchImage(approve = false) } },
                                    )
                                    !status.isInstalled -> InstallCard(status, state.busy) { scope.launch { model.install() } }
                                    !status.isRunning -> OffCard(status.blocker, state.busy, screenUse, chatSessionIds) { scope.launch { model.start() } }
                                    else -> LiveView(
                                        model = model,
                                        state = state,
                                        aspectRatio = status.aspectRatio,
                                        botLabel = bot.displayLabel,
                                        screenUse = screenUse,
                                        chatSessionIds = chatSessionIds,
                                        showsFullScreen = showsFullScreen,
                                        viewer = { mod -> movableViewer(state, bot.displayLabel, false, mod) },
                                        onOpenFullScreen = { showsFullScreen = true },
                                        onStop = { confirmsStop = true },
                                        typeBar = typeBarSlot,
                                    )
                                }
                            }
                        }
                        state.error?.let { error ->
                            SettingsNoticeBanner(
                                message = error,
                                isError = true,
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClickLabel = tr("Dismiss error"),
                                ) { model.dismissError() },
                                trailing = {
                                    Icon(
                                        imageVector = ConduitIcons.Xmark,
                                        contentDescription = null,
                                        tint = ConduitColors.TextSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                        Spacer(Modifier.height(ConduitSpacing.MD))
                    }
                }
            }

            val runningStatus = state.status
            if (showsFullScreen && runningStatus != null && runningStatus.isRunning) {
                BotScreenFullScreenOverlay(
                    model = model,
                    state = state,
                    aspectRatio = runningStatus.aspectRatio,
                    botName = bot.name,
                    viewer = { mod -> movableViewer(state, bot.displayLabel, true, mod) },
                    typeBar = typeBarSlot,
                    onExit = { showsFullScreen = false },
                )
            }
        }
    }

    if (confirmsStop) {
        ConfirmationDialog(
            title = tr("Stop the screen?"),
            message = tr("The bot's open windows close. It starts again the next time it's needed."),
            confirmLabel = tr("Stop Screen"),
            isDestructive = true,
            onConfirm = {
                confirmsStop = false
                scope.launch { model.stop() }
            },
            onDismiss = { confirmsStop = false },
        )
    }
}

@Composable
private fun Modifier.codeSurface(): Modifier {
    val shape = RoundedCornerShape(14.dp)
    val fill = if (AppearanceSettings.isDark) ConduitColors.Background.copy(alpha = 0.72f) else ConduitColors.Surface
    return clip(shape).background(fill, shape).border(0.5.dp, ConduitColors.CardStroke, shape)
}

@Composable
private fun ScreenCard(content: @Composable ColumnScope.() -> Unit) {
    ConduitSettingsCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ConduitSpacing.ScreenHorizontal),
            verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD),
            content = content,
        )
    }
}

@Composable
private fun LoadingState() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ConduitSpacing.MD),
    ) {
        ConduitOrb(state = OrbState.Working, size = OrbSize.Px64, displaySize = 44.dp)
        Text(
            text = tr("Loading…"),
            color = ConduitColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun CardHeader(
    icon: ImageVector,
    title: String,
    detail: String,
    tint: Color = ConduitColors.Accent,
) {
    val badgeShape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.MD),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(badgeShape)
                .background(tint.copy(alpha = 0.14f), badgeShape)
                .border(0.5.dp, tint.copy(alpha = 0.25f), badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ConduitSpacing.XS)) {
            Text(title, color = ConduitColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun InstallCard(status: BotScreenStatus, busy: Boolean, onInstall: () -> Unit) {
    ScreenCard {
        CardHeader(
            icon = ConduitIcons.Desktop,
            title = tr("The screen isn't set up on this host yet"),
            detail = tr("Installing adds a small desktop and its packages on the Hermes host (about 1 GB of disk). Hermes asks for the host's password if it needs one."),
        )
        if (status.missing.isNotEmpty()) {
            Text(
                text = status.missing.joinToString(", "),
                color = ConduitColors.TextSecondary,
                style = ConduitCodeTextStyle,
                modifier = Modifier.fillMaxWidth().codeSurface().padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        ConduitAccentButton(
            label = tr("Install on Host"),
            icon = ConduitIcons.ArrowDownCircle,
            enabled = !busy && status.installCommand != null,
            onClick = onInstall,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        )
        val command = status.installCommand
        if (command == null) {
            SettingsNoticeBanner(
                message = tr("This host has no package manager Hermes knows (apt, dnf or pacman)."),
            )
        } else {
            CommandBox(command)
        }
    }
}

@Composable
private fun InstallProgress(
    status: BotScreenStatus,
    state: BotScreenUiState,
    onAnswerSudo: (String) -> Unit,
    onContinue: () -> Unit,
) {
    // Transient remember keyed by sudoRequestId: cleared automatically on new/cancelled requests, never saved to state.
    var sudoPassword by remember(state.sudoRequestId) { mutableStateOf("") }
    fun submitSudo() {
        val pwd = sudoPassword
        sudoPassword = ""
        if (pwd.isNotEmpty()) onAnswerSudo(pwd)
    }

    ScreenCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.isInstalling) {
                ConduitOrb(state = OrbState.Working, size = OrbSize.Px20, displaySize = 20.dp)
            } else {
                val succeeded = status.isInstalled && state.error == null
                val icon = if (succeeded) ConduitIcons.CheckCircle else ConduitIcons.WarningTriangle
                val tint = when {
                    succeeded -> ConduitColors.Success
                    state.error != null -> ConduitColors.Destructive
                    else -> ConduitColors.Attention
                }
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Text(
                if (state.isInstalling) tr("Installing on the host…") else tr("Install finished"),
                color = ConduitColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
        }

        if (state.sudoRequestId != null) {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(ConduitSpacing.MD),
                    verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
                ) {
                    Text(tr("The host's sudo password"), color = ConduitColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                    Text(tr("It goes to the Hermes host only, for this install, and isn't kept."), color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
                        ScreenTextField(
                            value = sudoPassword,
                            onValueChange = { sudoPassword = it },
                            placeholder = tr("Password"),
                            secret = true,
                            onSend = ::submitSudo,
                            modifier = Modifier.weight(1f),
                        )
                        ConduitAccentButton(
                            label = tr("Send"),
                            style = AccentButtonStyle.TONAL,
                            enabled = sudoPassword.isNotEmpty(),
                            onClick = ::submitSudo,
                            modifier = Modifier.heightIn(min = 44.dp),
                        )
                    }
                    ConduitAccentButton(
                        label = tr("Cancel Install"),
                        style = AccentButtonStyle.DESTRUCTIVE,
                        onClick = { sudoPassword = ""; onAnswerSudo("") },
                        modifier = Modifier.heightIn(min = 44.dp),
                    )
                }
            }
        }

        val listState = rememberLazyListState()
        LaunchedEffect(state.installLog.size) {
            if (state.installLog.isNotEmpty()) listState.animateScrollToItem(state.installLog.lastIndex)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().height(220.dp).codeSurface().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(state.installLog) { _, line ->
                Text(line, color = ConduitColors.TextPrimary, style = ConduitCodeTextStyle)
            }
        }

        if (!state.isInstalling) {
            ConduitAccentButton(
                label = tr("Continue"),
                onClick = onContinue,
                modifier = Modifier.heightIn(min = 44.dp),
            )
            if (!status.isInstalled && status.installCommand != null) CommandBox(status.installCommand)
        }
    }
}

/** A copyable command in a monospaced box; [caption] introduces it, or is omitted when null. */
@Composable
internal fun CommandBox(command: String, caption: String? = tr("Or run this on the host:")) {
    val context = LocalContext.current
    val view = LocalView.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!caption.isNullOrBlank()) {
            Text(caption, color = ConduitColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
        }
        Row(
            modifier = Modifier.fillMaxWidth().codeSurface().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
        ) {
            SelectionContainer(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(command, color = ConduitColors.TextPrimary, style = ConduitCodeTextStyle)
            }
            ConduitCircleButton(
                icon = ConduitIcons.Copy,
                contentDescription = tr("Copy Command"),
                tint = ConduitColors.Accent,
                iconSize = 18.dp,
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("command", command))
                    Haptics.success(view)
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageSwitchCard(image: BotScreenStatus.ImageSwitch, busy: Boolean, onApprove: () -> Unit, onKeep: () -> Unit) {
    ScreenCard {
        CardHeader(
            icon = ConduitIcons.PackageBox,
            title = tr("The bot's sandbox needs the desktop image"),
            detail = trf(
                "Its sandbox runs %s. The screen needs %s. Switching keeps its files; packages installed inside it come back on use.",
                image.current,
                image.target,
            ),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
        ) {
            ConduitAccentButton(
                label = tr("Switch Image"),
                enabled = !busy,
                onClick = onApprove,
                modifier = Modifier.heightIn(min = 44.dp),
            )
            ConduitAccentButton(
                label = tr("Keep Current Image"),
                style = AccentButtonStyle.TONAL,
                enabled = !busy,
                onClick = onKeep,
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
    }
}

@Composable
private fun OffCard(blocker: String?, busy: Boolean, screenUse: BotScreenUse?, chatSessionIds: Set<String>, onStart: () -> Unit) {
    ScreenCard {
        CardHeader(
            icon = ConduitIcons.Desktop,
            title = tr("The screen is off"),
            detail = tr("It starts when you start it here, and stops after a while nobody uses it."),
        )
        if (blocker != null) {
            SettingsNoticeBanner(message = blocker)
        } else {
            ConduitAccentButton(
                label = tr("Start Screen"),
                icon = ConduitIcons.Play,
                enabled = !busy,
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            )
        }
        UseLine(screenUse, chatSessionIds)
    }
}

@Composable
private fun ControlChip(state: BotScreenUiState, botLabel: String) {
    val (tone, icon, label) = when {
        state.iHold -> Triple(ConduitColors.Destructive, ConduitIcons.HandTap, tr("You're in control"))
        state.someoneElseHolds -> Triple(ConduitColors.Attention, ConduitIcons.People, tr("Someone else is in control"))
        else -> Triple(ConduitColors.Success, null, trf("%s is in control", botLabel))
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(tone.copy(alpha = 0.15f), CircleShape)
            .border(0.5.dp, tone.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(14.dp))
        } else {
            ConduitLiveDot(color = tone, size = 8.dp, pulsing = state.stream == BotScreenStream.Live, bordered = false)
        }
        Text(
            text = label,
            color = ConduitColors.TextPrimary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun UseLine(screenUse: BotScreenUse?, chatSessionIds: Set<String>) {
    val line = remember(screenUse, chatSessionIds) {
        val controlling = screenUse?.controlling
        val last = screenUse?.last
        when {
            controlling != null -> BotScreenUse.controllingLine(controlling, chatSessionIds)
            last?.at != null -> {
                val relative = DateUtils.getRelativeTimeSpanString(
                    (last.at * 1000).toLong(),
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                ).toString()
                trf("Nobody is using it now. Last used by %s, %s.", BotScreenUse.name(last, chatSessionIds), relative)
            }
            else -> null
        }
    }
    if (line != null) Text(line, color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LiveView(
    model: BotScreenModel,
    state: BotScreenUiState,
    aspectRatio: Float,
    botLabel: String,
    screenUse: BotScreenUse?,
    chatSessionIds: Set<String>,
    showsFullScreen: Boolean,
    viewer: @Composable (Modifier) -> Unit,
    onOpenFullScreen: () -> Unit,
    onStop: () -> Unit,
    typeBar: @Composable (showSpacer: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var moreOpen by remember { mutableStateOf(false) }
    val live = !state.busy && state.stream == BotScreenStream.Live

    ControlChip(state, botLabel)

    if (showsFullScreen) {
        ConduitSettingsCard(Modifier.fillMaxWidth().heightIn(min = 120.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(ConduitIcons.Expand, contentDescription = null, tint = ConduitColors.TextSecondary, modifier = Modifier.size(18.dp))
                    Text(tr("Showing in full screen"), color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    } else {
        viewer(Modifier.fillMaxWidth().aspectRatio(aspectRatio))
        Text(
            tr("Pinch to zoom in. Drag with two fingers to look around."),
            color = ConduitColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }

    UseLine(screenUse, chatSessionIds)

    Row(horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        ConduitAccentButton(
            label = if (state.iHold) tr("Hand Back") else tr("Take Over"),
            icon = if (state.iHold) ConduitIcons.HandBack else ConduitIcons.HandTap,
            style = if (state.iHold) AccentButtonStyle.PRIMARY else AccentButtonStyle.DESTRUCTIVE,
            enabled = if (state.iHold) !state.busy else live,
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            onClick = {
                Haptics.tap(view)
                scope.launch { if (state.iHold) model.handBack() else model.takeOver() }
            },
        )
        ConduitControlCapsule {
            ConduitCapsuleIconButton(
                icon = ConduitIcons.Expand,
                contentDescription = tr("Full Screen"),
                enabled = live,
                onClick = onOpenFullScreen,
            )
            Box {
                ConduitCapsuleIconButton(
                    icon = ConduitIcons.EllipsisCircle,
                    contentDescription = tr("More"),
                    enabled = !state.busy,
                    onClick = { moreOpen = true },
                )
                ConduitDropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    if (state.someoneElseHolds) {
                        DropdownMenuItem(
                            text = { Text(tr("Hand Back for Them")) },
                            colors = conduitMenuItemColors(),
                            onClick = { moreOpen = false; scope.launch { model.handBack(force = true) } },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(tr("Stop Screen")) },
                        colors = conduitMenuItemColors(destructive = true),
                        onClick = { moreOpen = false; onStop() },
                    )
                }
            }
        }
    }

    if (state.iHold && !showsFullScreen) typeBar(true)
}

@Composable
private fun ScreenViewerFrame(
    model: BotScreenModel,
    state: BotScreenUiState,
    botLabel: String,
    isFullScreen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var isZoomed by remember(model) { mutableStateOf(false) }
    var resetZoom by remember(model) { mutableIntStateOf(0) }
    var webViewKey by remember(model) { mutableIntStateOf(0) }
    var rendererCrashed by remember(model) { mutableStateOf(false) }
    val cornerRadius = if (isFullScreen) 0.dp else 10.dp
    val cornerRadiusPx = with(LocalDensity.current) { cornerRadius.toPx() }
    val screenLabel = trf("%s's Screen", botLabel)

    // Native ViewOutlineProvider inside BotScreenZoomContainer handles rounded clipping
    // so Compose doesn't force an offscreen graphicsLayer clip over the hardware WebView.
    Box(
        modifier.background(Color.Black, RoundedCornerShape(cornerRadius)).semantics { contentDescription = screenLabel },
        contentAlignment = Alignment.Center,
    ) {
        key(webViewKey) {
            BotScreenWebView(
                model = model,
                oneFingerPans = !state.iHold,
                resetZoom = resetZoom,
                cornerRadiusPx = cornerRadiusPx,
                onZoomChanged = { isZoomed = it },
                onRenderProcessGone = { rendererCrashed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (state.iHold) {
            Box(Modifier.fillMaxSize().border(3.dp, ConduitColors.Destructive, RoundedCornerShape(cornerRadius)))
        }
        when (val stream = state.stream) {
            BotScreenStream.Idle, BotScreenStream.Connecting -> CircularProgressIndicator(Modifier.size(28.dp), color = Color.White)
            is BotScreenStream.Lost -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(14.dp),
            ) {
                Text(stream.reason, color = Color.White, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                ConduitAccentButton(
                    label = tr("Reconnect"),
                    onClick = {
                        if (rendererCrashed) {
                            rendererCrashed = false
                            isZoomed = false
                            model.detach()
                            webViewKey++
                        } else {
                            scope.launch { model.attach() }
                        }
                    },
                    modifier = Modifier.heightIn(min = 44.dp),
                )
            }
            BotScreenStream.Live -> Unit
        }
        if (isZoomed) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(44.dp)
                    .clickable { resetZoom++ }
                    .semantics { contentDescription = tr("Show Whole Screen") },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    Icon(ConduitIcons.Collapse, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@SuppressLint("SourceLockedOrientationActivity")
@Composable
private fun BotScreenFullScreenOverlay(
    model: BotScreenModel,
    state: BotScreenUiState,
    aspectRatio: Float,
    botName: String,
    viewer: @Composable (Modifier) -> Unit,
    typeBar: @Composable (showSpacer: Boolean) -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    val isPhone = LocalConfiguration.current.smallestScreenWidthDp < 600
    var savedOrientation by rememberSaveable(botName) { mutableStateOf<Int?>(null) }
    var fullScreenTyping by rememberSaveable(botName) { mutableStateOf(false) }

    LaunchedEffect(state.iHold) { if (!state.iHold) fullScreenTyping = false }
    BackHandler(onBack = onExit)

    DisposableEffect(view, activity, isPhone) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: activity?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        if (isPhone && activity != null && savedOrientation == null) {
            savedOrientation = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
                savedOrientation?.let { prev -> activity?.requestedOrientation = prev }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).imePadding()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth > maxHeight
            val controls: @Composable () -> Unit = {
                FullScreenControls(model, state, wide, fullScreenTyping, { fullScreenTyping = !fullScreenTyping }, onExit)
            }
            if (wide) {
                Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) { viewer(Modifier.aspectRatio(aspectRatio)) }
                    controls()
                }
            } else {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { viewer(Modifier.aspectRatio(aspectRatio)) }
                    controls()
                }
            }
        }
        if (fullScreenTyping && state.iHold) {
            Column(Modifier.fillMaxWidth().background(ConduitColors.ComposerSurface).padding(ConduitSpacing.MD)) { typeBar(false) }
        }
    }
}

@Composable
private fun FullScreenControls(
    model: BotScreenModel,
    state: BotScreenUiState,
    wide: Boolean,
    fullScreenTyping: Boolean,
    onToggleTyping: () -> Unit,
    onExit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val buttons: @Composable () -> Unit = {
        FullScreenCircleButton(tr("Exit Full Screen"), ConduitIcons.Xmark, onClick = onExit)
        if (state.iHold) {
            FullScreenCircleButton(tr("Hand Back"), ConduitIcons.HandBack, enabled = !state.busy, tint = ConduitColors.Destructive) {
                Haptics.tap(view)
                scope.launch { model.handBack() }
            }
            FullScreenCircleButton(
                label = if (fullScreenTyping) tr("Hide Keyboard") else tr("Type on the screen"),
                icon = ConduitIcons.Keyboard,
                enabled = !state.busy,
                selected = fullScreenTyping,
                onClick = onToggleTyping,
            )
        } else {
            FullScreenCircleButton(tr("Take Over"), ConduitIcons.HandTap, enabled = !state.busy && state.stream == BotScreenStream.Live) {
                Haptics.tap(view)
                scope.launch { model.takeOver() }
            }
        }
    }
    if (wide) Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { buttons() }
    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
}

@Composable
private fun FullScreenCircleButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    tint: Color? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.45f
    val bg = when {
        selected -> Color.White.copy(alpha = alpha)
        tint != null -> tint.copy(alpha = alpha)
        else -> Color.White.copy(alpha = 0.18f * alpha)
    }
    val fg = (if (selected) Color.Black else Color.White).copy(alpha = alpha)
    Box(
        Modifier
            .size(44.dp)
            .conduitPressable(
                interactionSource = interactionSource,
                enabled = enabled,
                reduceMotion = reduceMotion,
            )
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = fg.copy(alpha = 0.16f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ScreenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(ConduitRadius.ReplyChip)
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(ConduitColors.ComposerSurface, shape)
            .border(1.dp, ConduitColors.ComposerStroke, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(placeholder, color = ConduitColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { if (value.isNotEmpty()) onSend() }),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = ConduitColors.TextPrimary),
            cursorBrush = SolidColor(ConduitColors.Accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Typing on the screen (iOS type bar): hidden by default; plus Return, Tab, Delete, Esc. */
@Composable
private fun TypeBar(
    model: BotScreenModel,
    typed: String,
    onTypedChange: (String) -> Unit,
    secret: Boolean,
    onToggleSecret: () -> Unit,
    showSpacer: Boolean = true,
) {
    fun sendTyped() {
        val text = typed
        onTypedChange("")
        if (text.isNotEmpty()) model.type(text)
    }
    Column(verticalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM)) {
            ScreenTextField(
                value = typed,
                onValueChange = onTypedChange,
                placeholder = tr("Type on the screen"),
                secret = secret,
                onSend = ::sendTyped,
                modifier = Modifier.weight(1f),
            )
            ConduitCircleButton(
                icon = if (secret) ConduitIcons.Eye else ConduitIcons.EyeOff,
                contentDescription = if (secret) tr("Show Typing") else tr("Hide Typing"),
                tint = ConduitColors.Accent,
                onClick = onToggleSecret,
            )
            ConduitAccentButton(
                label = tr("Send"),
                style = AccentButtonStyle.TONAL,
                enabled = typed.isNotEmpty(),
                onClick = ::sendTyped,
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ConduitSpacing.SM), modifier = Modifier.fillMaxWidth()) {
            listOf(
                BotScreenKey.Enter to tr("Return"),
                BotScreenKey.Tab to tr("Tab"),
                BotScreenKey.Backspace to tr("Delete"),
                BotScreenKey.Escape to tr("Esc"),
            ).forEach { (key, label) ->
                ConduitGlassControl(
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    cornerRadius = 14.dp,
                    onClick = { model.press(key) },
                ) {
                    Text(
                        text = label,
                        color = ConduitColors.TextPrimary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            tr("Tap the screen to click. What you type in this bar lands as you typed it, whatever your keyboard's layout."),
            color = ConduitColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        if (showSpacer) Spacer(Modifier.height(ConduitSpacing.MD))
    }
}

/**
 * The page that draws the screen: the bundled noVNC viewer inside [BotScreenZoomContainer],
 * with the iOS message-handler shim and Android WebView WebCodecs guard injected into `<head>`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BotScreenWebView(
    model: BotScreenModel,
    oneFingerPans: Boolean,
    resetZoom: Int,
    cornerRadiusPx: Float,
    onZoomChanged: (Boolean) -> Unit,
    onRenderProcessGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val page = remember(model) { WebBotScreenPage(model, scope) }
    var lastResetZoom by remember(page) { mutableIntStateOf(resetZoom) }

    DisposableEffect(owner, page) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                page.webView?.let {
                    it.onResume()
                    it.resumeTimers()
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val webView = WebView(ctx).apply {
                // Opaque black matches the screen frame and avoids transparent-WebView blanking inside Dialogs.
                setBackgroundColor(android.graphics.Color.BLACK)
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                settings.apply {
                    javaScriptEnabled = true
                    blockNetworkLoads = false
                    blockNetworkImage = false
                    loadsImagesAutomatically = true
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = true
                    setSupportZoom(false)
                    builtInZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = false
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?) = false
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                        val level = consoleMessage.messageLevel()
                        if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
                            Log.w(TAG, "viewer JS $level line ${consoleMessage.lineNumber()}: ${consoleMessage.message()}")
                            if (level == ConsoleMessage.MessageLevel.ERROR) page.recordError(consoleMessage.message())
                        }
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = botScreenResponse(request.url)
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        onRenderProcessGone()
                        page.renderProcessGone()
                        return true
                    }
                }
                addJavascriptInterface(page, JS_BRIDGE_NAME)
                page.webView = this
                onResume()
                resumeTimers()
                val raw = ctx.assets.open("botscreen/viewer.html").bufferedReader().use { it.readText() }
                loadDataWithBaseURL(BOT_SCREEN_BASE_URL, buildBotScreenHtml(raw), "text/html", "utf-8", null)
            }
            BotScreenZoomContainer(ctx, webView).apply {
                onViewportResized = { page.syncViewport() }
            }
        },
        update = { container ->
            container.oneFingerPans = oneFingerPans
            container.setCornerRadiusPx(cornerRadiusPx)
            container.onZoomChanged = onZoomChanged
            if (lastResetZoom != resetZoom) {
                lastResetZoom = resetZoom
                container.resetZoom()
            }
        },
        onRelease = { container ->
            val view = container.webView
            page.gone()
            container.onZoomChanged = null
            container.onViewportResized = null
            container.removeView(view)
            view.removeJavascriptInterface(JS_BRIDGE_NAME)
            view.stopLoading()
            view.destroy()
        },
    )
}

/**
 * Keeps the viewer offline: null lets a request load, anything else replaces it. `data:` URLs must
 * load, because WebView asks for the page itself that way, and they never reach the network.
 */
internal fun botScreenResponse(url: Uri): WebResourceResponse? = when {
    url.scheme == "data" -> null
    url.path == "/favicon.ico" -> WebResourceResponse("image/x-icon", null, 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    else -> WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}

/**
 * Injects the Android message-handler shim and disables `window.VideoDecoder` before noVNC's
 * module script runs its top-level H.264 probe, keeping `viewer.html` byte-for-byte identical to iOS.
 */
internal fun buildBotScreenHtml(rawHtml: String): String =
    rawHtml.replaceFirst("<head>", "<head><script>$BOT_SCREEN_SHIM</script>")

private const val TAG = "BotScreen"
private const val JS_BRIDGE_NAME = "ConduitBotScreen"
private const val BOT_SCREEN_BASE_URL = "https://appassets.androidplatform.net/"
private val mainHandler = Handler(Looper.getMainLooper())

internal const val BOT_SCREEN_SHIM =
    "window.webkit={messageHandlers:{screen:{postMessage:function(o){$JS_BRIDGE_NAME.post(JSON.stringify(o));}}}};" +
        "try{delete window.VideoDecoder;}catch(e){}" +
        "if(typeof window.VideoDecoder==='function'){try{window.VideoDecoder.isConfigSupported=function(){return Promise.resolve({supported:false});};}catch(e){}}" +
        "try{var d=Object.getOwnPropertyDescriptor(HTMLImageElement.prototype,'src');if(d&&d.set){Object.defineProperty(HTMLImageElement.prototype,'src',{configurable:true,enumerable:d.enumerable,get:d.get,set:function(v){if(typeof v==='string')v=v.replace(/^data:\\s+/i,'data:');d.set.call(this,v);}});}}catch(e){}" +
        "window.onerror=function(m,s,l){console.error('viewer error: '+m+(l?' @'+l:''));};" +
        "window.addEventListener('unhandledrejection',function(e){console.error('viewer rejection: '+(e&&e.reason&&e.reason.message||e&&e.reason||e));});"

private const val VIEWPORT_SYNC_JS =
    "(function(){window.dispatchEvent(new Event('resize'));" +
        "var s=document.getElementById('screen');if(!s)return;" +
        "var r=s.getBoundingClientRect(),c=s.querySelector('canvas');" +
        "if(r.width>0&&r.height>0&&c&&(c.style.width==='0px'||c.style.height==='0px')){" +
        "s.style.width=Math.max(1,Math.floor(r.width)-1)+'px';" +
        "requestAnimationFrame(function(){s.style.width='';});}})()"

internal class WebBotScreenPage(
    private val model: BotScreenModel,
    private val scope: CoroutineScope,
    private val postToMain: (Runnable) -> Unit = { mainHandler.post(it) },
    private val evalJs: (WebView, String) -> Unit = { view, script -> view.evaluateJavascript(script, null) },
) : BotScreenPage {
    @Volatile var webView: WebView? = null
    @Volatile private var ready = false
    @Volatile private var gone = false
    @Volatile private var pendingViewportSync = false
    @Volatile private var lastError: String? = null

    fun recordError(message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty() || trimmed.contains("Failed to load resource: the server responded with a status of 403")) return
        lastError = trimmed
    }

    fun syncViewport() {
        postToMain(Runnable {
            if (gone) return@Runnable
            if (ready) {
                pendingViewportSync = false
                webView?.let { evalJs(it, VIEWPORT_SYNC_JS) }
            } else {
                pendingViewportSync = true
            }
        })
    }

    fun gone(crashed: Boolean = false) {
        gone = true
        ready = false
        pendingViewportSync = false
        if (crashed) model.pageRenderProcessGone(this) else model.pageGone(this)
        webView = null
    }

    fun renderProcessGone() = gone(crashed = true)

    /** Called by the page on WebView's JavaBridge thread. */
    @JavascriptInterface
    fun post(json: String) {
        val message = try {
            BotScreenPageMessage.parse(Json.parseToJsonElement(json) as JsonObject)
        } catch (_: Exception) {
            null
        } ?: return
        postToMain(Runnable { if (!gone) received(message) })
    }

    private fun received(message: BotScreenPageMessage) {
        when (message) {
            BotScreenPageMessage.Ready -> {
                ready = true
                if (pendingViewportSync) {
                    pendingViewportSync = false
                    webView?.let { evalJs(it, VIEWPORT_SYNC_JS) }
                }
                scope.launch { if (!gone) model.pageReady(this@WebBotScreenPage) }
            }
            is BotScreenPageMessage.Send -> model.pageSent(message.base64, message.stream)
            is BotScreenPageMessage.Connected -> {
                model.pageConnected(message.stream)
                syncViewport()
            }
            is BotScreenPageMessage.Close -> model.pageClosedStream(message.stream)
            is BotScreenPageMessage.Failed -> model.pageFailed(message.reason, message.stream)
            is BotScreenPageMessage.Disconnected -> model.pageDisconnected(message.clean, message.stream, lastError)
        }
    }

    private fun call(script: String) {
        postToMain(Runnable { if (!gone && ready) webView?.let { evalJs(it, script) } })
    }

    override fun startStream(viewOnly: Boolean, tag: Int) {
        lastError = null
        call("conduitScreen.start({viewOnly: $viewOnly, stream: $tag})")
    }
    override fun streamOpened() = call("conduitScreen.opened()")
    override fun streamData(base64: String) = call("conduitScreen.data('$base64')")
    override fun streamClosed(code: Int) = call("conduitScreen.closed($code, '')")
    override fun stopStream() = call("conduitScreen.stop()")
    override fun setViewOnly(viewOnly: Boolean) = call("conduitScreen.setViewOnly($viewOnly)")
    override fun sendKeysyms(keysyms: List<Int>) = call("conduitScreen.keysyms([${keysyms.joinToString(",")}])")
}

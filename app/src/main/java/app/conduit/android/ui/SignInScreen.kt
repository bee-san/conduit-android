package app.conduit.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.conduit.android.computer.ComputerLink
import app.conduit.android.computer.ComputerLinkBus
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.net.CustomHeaderPolicy
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitBackdrop
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitGlassControl
import app.conduit.android.ui.theme.ConduitMotion
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConduitSpacing
import app.conduit.android.ui.theme.ConduitTopBar
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.ReadableContentWidth
import app.conduit.android.ui.theme.SettingsBadgeRow
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.rememberReduceMotion
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val InputShape = RoundedCornerShape(14.dp)

/**
 * Sign-in screen. URL → `GET /api/status` → three modes:
 * loopback / Password / Session token. Insecure warning on public http.
 */
@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    onSignedIn: () -> Unit,
    /**
     * Leave this attempt for the already-connected session (#149): non-null
     * when such a session sits under this screen in the back stack (Add
     * Dashboard, or a connect link while signed in), or when this entry was
     * restored alone while saved credentials remain. Null at the app's root
     * (fresh install, signed out), where Back exits the app.
     */
    onCancelToExistingSession: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmForget by remember { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    var certificateAddress by rememberSaveable { mutableStateOf<String?>(null) }
    var showExtraHeaders by rememberSaveable { mutableStateOf(false) }
    var showPassword by remember(state.step) { mutableStateOf(false) }
    var showToken by remember(state.step) { mutableStateOf(false) }

    val autofillManager = LocalAutofillManager.current
    LaunchedEffect(state.signedIn) {
        if (!state.signedIn) return@LaunchedEffect
        if (state.signedInWithPassword) autofillManager?.commit() else autofillManager?.cancel()
        onSignedIn()
    }

    // Browser sign-in (#125): the view model builds Hermes' native
    // authorize URL (from the dashboard address and discovery alone); this
    // screen only opens it — in a Custom Tab when one is available, else
    // the default browser. Returning to the app with no loopback callback
    // yet means the tab was closed: the view model cancels the wait.
    val signInContext = LocalContext.current
    val browserAuthorizeUrl = state.browserAuthorizeUrl
    LaunchedEffect(browserAuthorizeUrl) {
        if (browserAuthorizeUrl != null) {
            if (openInBrowserTab(signInContext, browserAuthorizeUrl)) {
                viewModel.onBrowserLaunched()
            } else {
                viewModel.onBrowserLaunchFailed()
            }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentAuthorizeUrl by rememberUpdatedState(browserAuthorizeUrl)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && currentAuthorizeUrl != null) {
                viewModel.onBrowserHostResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // First-run onboarding (iOS login screen's "Need help connecting?"): the
    // guided Connection Setup assistant, handing back to the address field.
    if (showSetup) {
        ConnectionSetupAssistant(
            onUseAddress = { result ->
                viewModel.applySetupAddress(result.serverURL, result.username, result.password)
                showSetup = false
            },
            onClose = { showSetup = false },
            fromSignIn = true,
        )
        return
    }

    certificateAddress?.let {
        ServerCertificateScreen(it, onBack = { certificateAddress = null })
        return
    }

    if (showDiagnostics) {
        DiagnosticsScreen(onBack = { showDiagnostics = false })
        return
    }

    if (showExtraHeaders) {
        CustomHeadersScreen(serverUrl = state.url, onClose = { showExtraHeaders = false })
        return
    }

    // A scanned sign-in code (iOS `DashboardCodeScanner`): a connect link
    // applies like a deep link; a plain address fills the field and checks
    // it, as the address step's Connect does.
    if (showScanner) {
        CodeScannerSheet(
            onCode = { text ->
                val link = ConnectLink.parse(text)
                val computer = ComputerLink.parse(text)
                when {
                    link != null -> {
                        viewModel.applyConnectLink(link)
                        showScanner = false
                        true
                    }
                    text.toHttpUrlOrNull() != null -> {
                        viewModel.onUrlChange(text)
                        viewModel.checkUrl()
                        showScanner = false
                        true
                    }
                    computer?.kind == ComputerLink.Kind.SignIn -> {
                        ComputerLinkBus.set(computer)
                        showScanner = false
                        true
                    }
                    else -> false
                }
            },
            onClose = { showScanner = false },
        )
        return
    }

    // Issue #104: a public-http sign-in attempt waits here; nothing (probe or
    // credentials) is sent until the user taps "Connect anyway".
    state.pendingInsecureHost?.let { host ->
        AlertDialog(
            onDismissRequest = viewModel::onCancelInsecure,
            title = { Text(tr("Unencrypted connection")) },
            text = {
                Text(
                    trf(
                        "%s is a public address reached over http://, so this connection is not encrypted. Your username, password, session token or Cloudflare secret, if entered, will be sent in cleartext and could be read or changed along the way.",
                        host,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::onConfirmInsecure) { Text(tr("Connect anyway")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onCancelInsecure) { Text(tr("Cancel")) }
            },
        )
    }

    if (confirmForget) {
        ConfirmationDialog(
            title = tr("Remove Dashboard?"),
            message = tr("This dashboard's saved sign-in and cookies will be deleted from this device."),
            confirmLabel = tr("Remove Dashboard"),
            dismissLabel = tr("Cancel"),
            isDestructive = true,
            onConfirm = {
                confirmForget = false
                viewModel.forgetDashboard()
            },
            onDismiss = { confirmForget = false },
        )
    }

    // The Cloudflare-edge WebView sign-in (#124): shown while the view
    // model waits for the sheet to report the harvested Access cookie.
    state.edgeBrowserUrl?.let { edgeUrl ->
        CloudflareEdgeSignInSheet(
            baseUrl = edgeUrl,
            onFinished = viewModel::onEdgeBrowserFinished,
            onCancel = viewModel::cancelEdgeBrowserSignIn,
            onUnavailable = viewModel::onEdgeWebViewUnavailable,
        )
    }

    // The legacy embedded-browser sign-in for older interactive providers.
    state.legacyBrowserUrl?.let { legacyUrl ->
        LegacyBrowserSignInSheet(
            baseUrl = legacyUrl,
            onSignedIn = viewModel::onLegacyBrowserFinished,
            onCancel = viewModel::cancelLegacyBrowserSignIn,
            onUnavailable = viewModel::onLegacyWebViewUnavailable,
        )
    }

    val isHttps = state.url.trim().startsWith("https://", ignoreCase = true)

    // System Back mirrors the visible back affordance (#149): later steps go
    // back to URL entry, and the URL step pops to the existing session when
    // there is one below. At the app's root the handler stays disabled, so
    // Back exits the app exactly as a fresh install's first screen should.
    val goBackToUrl = {
        autofillManager?.cancel()
        viewModel.backToUrl()
    }
    val cancelToExisting = onCancelToExistingSession?.let { cb ->
        {
            autofillManager?.cancel()
            cb()
        }
    }
    val backAction = signInBackAction(state.step, onCancelToExistingSession != null)
    BackHandler(enabled = backAction != SignInBackAction.ExitApp) {
        when (backAction) {
            SignInBackAction.BackToUrl -> goBackToUrl()
            SignInBackAction.ReturnToExistingSession -> cancelToExisting?.invoke()
            SignInBackAction.ExitApp -> Unit
        }
    }

    ConduitBackdrop(drifts = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
        ) {
            if (state.step != SignInStep.Url || state.hasRememberedDashboard ||
                onCancelToExistingSession != null
            ) {
                ConduitTopBar(
                    title = "",
                    onBack = when (backAction) {
                        SignInBackAction.BackToUrl -> goBackToUrl
                        SignInBackAction.ReturnToExistingSession -> cancelToExisting
                        SignInBackAction.ExitApp -> null
                    },
                    applyStatusBarsPadding = false,
                    actions = if (state.hasRememberedDashboard) {
                        {
                            ConduitGlassControl(
                                cornerRadius = ConduitRadius.ControlCapsule,
                                onClick = { confirmForget = true },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Layers,
                                        contentDescription = null,
                                        tint = ConduitColors.Accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = trf("Saved (%s)", 1),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ConduitColors.TextPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = ConduitSpacing.ScreenHorizontal, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ReadableContentWidth(maxWidth = 520.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        AuthHeroHeader(
                            icon = Icons.Rounded.Hub,
                            title = tr("Connect to Hermes"),
                            subtitle = tr("Enter your dashboard address or scan a QR code printed by Hermes."),
                        )

                        AddressCard(
                            state = state,
                            isHttps = isHttps,
                            onUrlChange = viewModel::onUrlChange,
                            onCheckUrl = viewModel::checkUrl,
                            onScanQr = { showScanner = true },
                            onRequestForget = { confirmForget = true },
                        )

                        if (state.insecureWarning) {
                            SettingsNoticeBanner(
                                message = tr("Insecure connection: this http:// address isn't on a private or Tailscale network."),
                                isError = false,
                            )
                        }

                        state.confirmHost?.let { host ->
                            SettingsNoticeBanner(
                                message = trf("Sign in to %s?", host),
                                isError = false,
                                trailing = {
                                    ConduitAccentButton(
                                        label = if (state.busy) tr("Connecting…") else tr("Connect"),
                                        icon = if (state.busy) null else Icons.AutoMirrored.Rounded.ArrowForward,
                                        onClick = viewModel::connectConfirmed,
                                        enabled = !state.busy,
                                        style = AccentButtonStyle.PRIMARY,
                                    )
                                },
                            )
                        }

                        state.error?.let { err ->
                            SettingsNoticeBanner(
                                message = err,
                                isError = true,
                                trailing = if (state.step == SignInStep.Url && !state.busy && state.url.isNotBlank()) {
                                    {
                                        TextButton(onClick = viewModel::checkUrl) {
                                            Text(tr("Try again"), color = ConduitColors.Accent)
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                            if (state.offersCertificateHelp) {
                                ActionButton(tr("Troubleshoot Connection"), ConduitColors.Accent) { certificateAddress = state.url }
                            }
                        }

                        when (state.step) {
                            SignInStep.Url -> {
                                CloudflareAccessSignInCard(
                                    cfClientId = state.cfClientId,
                                    cfClientSecret = state.cfClientSecret,
                                    onCfClientIdChange = viewModel::onCfClientIdChange,
                                    onCfClientSecretChange = viewModel::onCfClientSecretChange,
                                )
                                ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                                    SettingsBadgeRow(
                                        title = tr("Extra headers"),
                                        icon = Icons.AutoMirrored.Rounded.ListAlt,
                                        trailingValue = CustomHeaderPolicy.sendable(savedExtraHeaders(state.url).orEmpty()).size
                                            .takeIf { it > 0 }?.toString(),
                                        enabled = state.url.isNotBlank(),
                                        onClick = { showExtraHeaders = true },
                                    )
                                }
                            }
                            SignInStep.Password -> {
                                PasswordFormCard(
                                    username = state.username,
                                    password = state.password,
                                    showPassword = showPassword,
                                    busy = state.busy,
                                    canUseBiometrics = viewModel.canUseBiometrics,
                                    useBiometrics = state.useBiometrics,
                                    onUsernameChange = viewModel::onUsernameChange,
                                    onPasswordChange = viewModel::onPasswordChange,
                                    onToggleShowPassword = { showPassword = !showPassword },
                                    onUseBiometricsChange = viewModel::onUseBiometricsChange,
                                    onSubmit = viewModel::signInWithPassword,
                                    onBack = goBackToUrl,
                                    onSignInWithBrowser = if (state.browserOffer) viewModel::signInWithBrowser else null,
                                )
                            }
                            SignInStep.Browser -> {
                                BrowserSignInCard(
                                    busy = state.busy,
                                    legacy = state.browserLegacy,
                                    edge = state.browserEdge,
                                    awaitingBrowser = state.browserAuthorizeUrl != null,
                                    onSignInWithBrowser = viewModel::signInWithBrowser,
                                    onSignInWithEdge = viewModel::signInWithEdgeBrowser,
                                    onSignInWithLegacy = viewModel::signInWithLegacyBrowser,
                                    onCancel = when {
                                        state.browserEdge -> viewModel::cancelEdgeBrowserSignIn
                                        state.browserLegacy -> viewModel::cancelLegacyBrowserSignIn
                                        else -> viewModel::cancelBrowserSignIn
                                    },
                                    onBack = goBackToUrl,
                                )
                            }
                            SignInStep.Token -> {
                                SessionTokenCard(
                                    token = state.token,
                                    showToken = showToken,
                                    busy = state.busy,
                                    canUseBiometrics = viewModel.canUseBiometrics,
                                    useBiometrics = state.useBiometrics,
                                    onTokenChange = viewModel::onTokenChange,
                                    onToggleShowToken = { showToken = !showToken },
                                    onUseBiometricsChange = viewModel::onUseBiometricsChange,
                                    onSubmit = viewModel::signInWithToken,
                                    onBack = goBackToUrl,
                                )
                            }
                        }

                        ConnectionHelpCard(
                            onOpenSetup = { showSetup = true },
                            onOpenDiagnostics = { showDiagnostics = true },
                        )

                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

/**
 * Shared hero header (`64.dp` gradient circle + `32.dp` rounded icon + title +
 * subtitle) used by [SignInScreen].
 */
@Composable
internal fun AuthHeroHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    iconTint: Color = ConduitColors.Accent,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            iconTint.copy(alpha = 0.24f),
                            ConduitColors.Aura.copy(alpha = 0.16f),
                        ),
                    ),
                )
                .border(1.dp, iconTint.copy(alpha = 0.45f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = ConduitColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun AuthSectionCardTitle(
    icon: ImageVector,
    title: String,
    iconTint: Color = ConduitColors.Accent,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = ConduitColors.TextPrimary,
        )
    }
}

@Composable
internal fun CloudflareAccessSignInCard(
    cfClientId: String,
    cfClientSecret: String,
    onCfClientIdChange: (String) -> Unit,
    onCfClientSecretChange: (String) -> Unit,
) {
    // Optional Cloudflare Access service token (iOS login screen's section):
    // the secret stays on this device, bound to this dashboard's address.
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AuthSectionCardTitle(
                icon = Icons.Rounded.Key,
                title = tr("Cloudflare Access"),
            )
            Text(
                text = tr("Only for a dashboard behind Cloudflare Access. Create a service token in Cloudflare Zero Trust and paste its Client ID and secret; the secret stays on this device, bound to this dashboard's address."),
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
            )
            OutlinedTextField(
                value = cfClientId,
                onValueChange = onCfClientIdChange,
                label = { Text(tr("Cloudflare Client ID")) },
                singleLine = true,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )
            OutlinedTextField(
                value = cfClientSecret,
                onValueChange = onCfClientSecretChange,
                label = { Text(tr("Cloudflare Client Secret")) },
                singleLine = true,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )
        }
    }
}

@Composable
internal fun AddressCard(
    state: SignInUiState,
    isHttps: Boolean,
    onUrlChange: (String) -> Unit,
    onCheckUrl: () -> Unit,
    onScanQr: () -> Unit,
    onRequestForget: () -> Unit,
) {
    val isUrlStep = state.step == SignInStep.Url
    val scanQrContentDescription = tr("Scan a sign-in QR code")

    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = state.url,
                onValueChange = onUrlChange,
                label = { Text(tr("Dashboard address")) },
                placeholder = { Text(tr("https://hermes.example.com or http://100.x.y.z:9119")) },
                leadingIcon = {
                    Icon(
                        imageVector = if (isHttps) Icons.Rounded.Lock else Icons.Rounded.Dns,
                        contentDescription = null,
                        tint = if (isUrlStep) ConduitColors.Accent else ConduitColors.TextSecondary,
                    )
                },
                trailingIcon = if (isUrlStep && state.url.isNotEmpty()) {
                    {
                        IconButton(onClick = { onUrlChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = tr("Clear address"),
                                tint = ConduitColors.TextSecondary,
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                enabled = isUrlStep,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (isUrlStep && state.url.isNotBlank() && !state.busy) {
                            onCheckUrl()
                        }
                    },
                ),
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )

            // iOS keeps the dashboard (its address and username) through Sign
            // Out, and Remove Dashboard forgets it.
            if (state.hasRememberedDashboard) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ConduitColors.CardFill)
                        .border(0.5.dp, ConduitColors.CardStroke, RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = null,
                        tint = ConduitColors.Accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (state.username.isNotBlank()) {
                            trf("Saved dashboard · %s", state.username)
                        } else {
                            tr("Saved dashboard")
                        },
                        color = ConduitColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onRequestForget,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(tr("Remove Dashboard"), color = ConduitColors.Destructive)
                    }
                }
            }

            if (isUrlStep) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ConduitAccentButton(
                        label = if (state.busy) tr("Checking…") else tr("Continue"),
                        icon = if (state.busy) null else Icons.AutoMirrored.Rounded.ArrowForward,
                        onClick = onCheckUrl,
                        enabled = !state.busy && state.url.isNotBlank(),
                        style = AccentButtonStyle.PRIMARY,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = ConduitColors.Accent,
                        )
                    }
                }

                ConduitAccentButton(
                    label = tr("Scan QR code"),
                    icon = Icons.Rounded.QrCodeScanner,
                    onClick = onScanQr,
                    style = AccentButtonStyle.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = scanQrContentDescription },
                )
            }
        }
    }
}

@Composable
internal fun PasswordFormCard(
    username: String,
    password: String,
    showPassword: Boolean,
    busy: Boolean,
    canUseBiometrics: Boolean,
    useBiometrics: Boolean,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onToggleShowPassword: () -> Unit,
    onUseBiometricsChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onSignInWithBrowser: (() -> Unit)? = null,
) {
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AuthSectionCardTitle(icon = Icons.Rounded.Lock, title = tr("Password sign-in"))
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChange,
                label = { Text(tr("Username")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                    )
                },
                singleLine = true,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().semantics { contentType = LoginIdentifierContentType },
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text(tr("Password")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                    )
                },
                trailingIcon = {
                    IconButton(onClick = onToggleShowPassword) {
                        Icon(
                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showPassword) tr("Hide password") else tr("Show password"),
                            tint = ConduitColors.TextSecondary,
                        )
                    }
                },
                singleLine = true,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (!busy) onSubmit() },
                ),
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
            )
            if (canUseBiometrics) {
                ConduitSettingsCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 14.dp,
                ) {
                    BiometricRow(useBiometrics, onUseBiometricsChange)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConduitAccentButton(
                    label = if (busy) tr("Signing in…") else tr("Sign in"),
                    onClick = onSubmit,
                    enabled = !busy,
                    style = AccentButtonStyle.PRIMARY,
                    modifier = Modifier.weight(1f),
                )
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = ConduitColors.Accent,
                    )
                }
            }
            if (onSignInWithBrowser != null) {
                ConduitAccentButton(
                    label = tr("Sign in with browser"),
                    icon = Icons.Rounded.Language,
                    onClick = onSignInWithBrowser,
                    enabled = !busy,
                    style = AccentButtonStyle.TONAL,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ConduitAccentButton(
                label = tr("Back"),
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                onClick = onBack,
                enabled = !busy,
                style = AccentButtonStyle.TONAL,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BrowserSignInCard(
    busy: Boolean,
    legacy: Boolean,
    edge: Boolean,
    awaitingBrowser: Boolean,
    onSignInWithBrowser: () -> Unit,
    onSignInWithEdge: () -> Unit,
    onSignInWithLegacy: () -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AuthSectionCardTitle(icon = Icons.Rounded.Language, title = tr("Browser sign-in"))
            Text(
                text = when {
                    legacy -> tr("Sign in on your dashboard's own sign-in page here. Conduit will keep the session on this device.")
                    edge -> tr("This dashboard sits behind Cloudflare Access. Sign in through its sign-in page here, and Conduit will keep the session on this device.")
                    else -> tr("Conduit opens your browser to sign in. After you finish there, come back here and Conduit will connect.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = ConduitColors.TextSecondary,
            )
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = ConduitColors.Accent,
                    )
                    Text(
                        text = if (awaitingBrowser) {
                            tr("Waiting for the browser…")
                        } else {
                            tr("Finishing sign-in…")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = ConduitColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
                ConduitAccentButton(
                    label = tr("Cancel browser sign-in"),
                    onClick = onCancel,
                    style = AccentButtonStyle.TONAL,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                ConduitAccentButton(
                    label = when {
                        legacy -> tr("Sign in in Conduit")
                        edge -> tr("Sign in through Cloudflare")
                        else -> tr("Sign in with browser")
                    },
                    icon = Icons.Rounded.Language,
                    onClick = when {
                        legacy -> onSignInWithLegacy
                        edge -> onSignInWithEdge
                        else -> onSignInWithBrowser
                    },
                    style = AccentButtonStyle.PRIMARY,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ConduitAccentButton(
                label = tr("Back"),
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                onClick = onBack,
                enabled = !busy,
                style = AccentButtonStyle.TONAL,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun SessionTokenCard(
    token: String,
    showToken: Boolean,
    busy: Boolean,
    canUseBiometrics: Boolean,
    useBiometrics: Boolean,
    onTokenChange: (String) -> Unit,
    onToggleShowToken: () -> Unit,
    onUseBiometricsChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AuthSectionCardTitle(icon = Icons.Rounded.Key, title = tr("Session token"))
            OutlinedTextField(
                value = token,
                onValueChange = onTokenChange,
                label = { Text(tr("Session token")) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = ConduitColors.TextSecondary,
                    )
                },
                trailingIcon = {
                    IconButton(onClick = onToggleShowToken) {
                        Icon(
                            imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showToken) tr("Hide token") else tr("Show token"),
                            tint = ConduitColors.TextSecondary,
                        )
                    }
                },
                singleLine = true,
                shape = InputShape,
                colors = conduitTextFieldColors(),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!busy && token.isNotBlank()) {
                            onSubmit()
                        }
                    },
                ),
                modifier = Modifier.fillMaxWidth().noAutofill(),
            )
            if (canUseBiometrics) {
                ConduitSettingsCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 14.dp,
                ) {
                    BiometricRow(useBiometrics, onUseBiometricsChange)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConduitAccentButton(
                    label = if (busy) tr("Signing in…") else tr("Use token"),
                    icon = if (busy) null else Icons.Rounded.Key,
                    onClick = onSubmit,
                    enabled = !busy && token.isNotBlank(),
                    style = AccentButtonStyle.PRIMARY,
                    modifier = Modifier.weight(1f),
                )
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = ConduitColors.Accent,
                    )
                }
            }
            ConduitAccentButton(
                label = tr("Back"),
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                onClick = onBack,
                enabled = !busy,
                style = AccentButtonStyle.TONAL,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ConnectionHelpCard(
    onOpenSetup: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val context = LocalContext.current
    var copiedPrompt by remember { mutableStateOf(false) }

    ExpandableAuthSection(
        title = tr("Need help connecting?"),
        icon = Icons.AutoMirrored.Rounded.HelpOutline,
    ) {
        Text(
            text = tr(
                "Run `hermes dashboard` on your computer (port 9119), or `hermes webapp` (port 9120). " +
                    "With Tailscale on both devices, use the computer's 100.x address or its .ts.net name. " +
                    "On the same Wi-Fi, use its LAN address. Anywhere else, use an https:// address behind a reverse proxy.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = ConduitColors.TextSecondary,
        )
        ConduitAccentButton(
            label = tr("Open connection setup"),
            icon = Icons.AutoMirrored.Rounded.ArrowForward,
            onClick = onOpenSetup,
            style = AccentButtonStyle.PRIMARY,
            modifier = Modifier.fillMaxWidth(),
        )
        ConduitAccentButton(
            label = if (copiedPrompt) tr("Setup prompt copied") else tr("Copy Hermes setup prompt"),
            icon = if (copiedPrompt) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
            onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText(
                        tr("Hermes setup prompt"),
                        tr("Help me connect my Android phone running Conduit to this Hermes dashboard over Tailscale or HTTPS and print a QR code if available."),
                    ),
                )
                copiedPrompt = true
            },
            style = AccentButtonStyle.TONAL,
            modifier = Modifier.fillMaxWidth(),
        )
        ConduitAccentButton(
            label = tr("Diagnostics & logs"),
            icon = Icons.Rounded.BugReport,
            onClick = onOpenDiagnostics,
            style = AccentButtonStyle.TONAL,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ExpandableAuthSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = ConduitMotion.easeSpec(reduceMotion),
        label = "expandChevron",
    )

    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { open = !open }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ConduitColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (open) trf("Collapse %s", title) else trf("Expand %s", title),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(rotation),
                )
            }
            AnimatedVisibility(
                visible = open,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(thickness = 0.5.dp, color = ConduitColors.Divider)
                    content()
                }
            }
        }
    }
}

@Composable
private fun conduitTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = ConduitColors.TextPrimary,
    unfocusedTextColor = ConduitColors.TextPrimary,
    disabledTextColor = ConduitColors.TextSecondary,
    focusedBorderColor = ConduitColors.Accent,
    unfocusedBorderColor = ConduitColors.CardStroke,
    disabledBorderColor = ConduitColors.Divider,
    focusedLabelColor = ConduitColors.Accent,
    unfocusedLabelColor = ConduitColors.TextSecondary,
    disabledLabelColor = ConduitColors.TextSecondary,
    focusedPlaceholderColor = ConduitColors.TextSecondary.copy(alpha = 0.75f),
    unfocusedPlaceholderColor = ConduitColors.TextSecondary.copy(alpha = 0.75f),
    cursorColor = ConduitColors.Accent,
)

/** "Use biometrics" switch under the sign-in fields (iOS `login.biometric-toggle`). */
@Composable
internal fun BiometricRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsToggleRow(
        title = tr("Use biometrics"),
        subtitle = tr("Your fingerprint, face or screen lock unlocks the saved sign-in when Conduit opens."),
        checked = checked,
        onCheckedChange = onChange,
        icon = Icons.Rounded.Fingerprint,
        iconTint = ConduitColors.Accent,
    )
}

/** Opens [url] in a Custom Tab, else the default browser; false when neither takes it. */
internal fun openInBrowserTab(context: Context, url: String): Boolean = runCatching {
    CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
}.recoverCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}.isSuccess

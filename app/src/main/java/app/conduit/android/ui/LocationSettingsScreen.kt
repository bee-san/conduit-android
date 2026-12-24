package app.conduit.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.conduit.android.ConduitApp
import app.conduit.android.data.tr
import app.conduit.android.data.trf
import app.conduit.android.location.LocationFixProvider
import app.conduit.android.location.LocationPlaceKind
import app.conduit.android.location.LocationPrecision
import app.conduit.android.location.LocationSavedPlace
import app.conduit.android.location.LocationSharingSettings
import app.conduit.android.location.SyncPause
import app.conduit.android.ui.theme.AccentButtonStyle
import app.conduit.android.ui.theme.ConduitAccentButton
import app.conduit.android.ui.theme.ConduitColors
import app.conduit.android.ui.theme.ConduitDropdownMenu
import app.conduit.android.ui.theme.ConduitGlassSurface
import app.conduit.android.ui.theme.ConduitHairlineDivider
import app.conduit.android.ui.theme.ConduitRadius
import app.conduit.android.ui.theme.ConduitSettingsCard
import app.conduit.android.ui.theme.ConfirmationDialog
import app.conduit.android.ui.theme.SettingsNoticeBanner
import app.conduit.android.ui.theme.SettingsSegmentedBar
import app.conduit.android.ui.theme.SettingsStatusPill
import app.conduit.android.ui.theme.SettingsSubpageScaffold
import app.conduit.android.ui.theme.SettingsToggleRow
import app.conduit.android.ui.theme.settingsSearchAnchor
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** The words Settings > Location uses, after iOS `LocationSettingsText`. */
internal object LocationSettingsText {
    fun precisionTitle(p: LocationPrecision) = when (p) {
        LocationPrecision.PLACES -> tr("Places only")
        LocationPrecision.AREA -> tr("Area")
        LocationPrecision.PRECISE -> tr("Precise")
    }

    fun precisionDetail(p: LocationPrecision) = when (p) {
        LocationPrecision.PLACES -> tr("Hermes hears only which of your saved places you're at, and your phone's time zone.")
        LocationPrecision.AREA -> tr("Your neighbourhood and city, a position to about 1 km, and distances to your saved places.")
        LocationPrecision.PRECISE -> tr("Your position as your phone measures it, and distances to your saved places.")
    }

    fun kindTitle(k: LocationPlaceKind) = when (k) {
        LocationPlaceKind.HOME -> tr("Home")
        LocationPlaceKind.WORK -> tr("Work")
        LocationPlaceKind.GYM -> tr("Gym")
        LocationPlaceKind.SCHOOL -> tr("School")
        LocationPlaceKind.OTHER -> tr("Other")
    }

    fun retention(days: Int) = when (days) {
        0 -> tr("Latest only")
        1 -> tr("24 hours")
        7 -> tr("7 days")
        30 -> tr("30 days")
        else -> tr("1 year")
    }

    fun pause(p: SyncPause): String = when (p) {
        SyncPause.SignInRequired -> tr("Paused: sign in to this dashboard again. Location is sent again once you open Conduit.")
        SyncPause.PluginMissing -> tr("Paused: update the Conduit plugin on this host to share your location.")
        is SyncPause.PluginOff -> trf("Paused: %s", p.remedy)
        is SyncPause.Refused -> trf("Paused: the host refused location data (%s).", p.detail)
    }

    fun consent(profile: String, host: String) =
        trf("Conduit sends your location, at the detail you choose, to the %s profile on %s, sealed end to end. It never goes through Conduit's notification relay, and Conduit's developer can't see it.", profile, host)
}

/**
 * Settings > Location: section cards, `PrecisionSegmentedSelector`,
 * instant pause glass banner, `FilterChip` retention selector, saved places with private badge &
 * inline radius slider, read log, place rules, and Play-compliant prominent disclosure consent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as ConduitApp
    val controller = remember { app.locationController }
    val ui by controller.state.collectAsState()
    val config = ui.config
    val settings = config.settings

    LaunchedEffect(Unit) {
        controller.refreshEnvironment()
        controller.refreshHost()
    }

    // Coming back from this app's Settings page (the all-the-time permission lives there): permissions may have changed.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) controller.refreshEnvironment()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var consentFor by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<LocationSavedPlace?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    // Turning a layer on shows the consent first, then asks for the phone's permission.
    var wantedLayer by remember { mutableStateOf<String?>(null) }
    fun enable(layer: String) {
        if (layer == "talking") controller.setLayer(talking = true)
        if (layer == "background") controller.setLayer(background = true)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        controller.refreshEnvironment()
        val layer = wantedLayer
        wantedLayer = null
        if (layer != null && result.values.any { it }) enable(layer)
    }
    fun requestLayer(layer: String) {
        wantedLayer = layer
        consentFor = layer
    }

    // "All the time" location: Android 10 shows a dialog for it; from Android 11 the
    // system won't, so the row below sends the person to this app's Settings page.
    val backgroundPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        controller.refreshEnvironment()
    }
    fun openAppSettings() {
        context.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", context.packageName, null))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    val destination = config.binding ?: ui.destination
    val profile = destination?.profile ?: "default"
    val host = destination?.host.orEmpty()
    val isPaused = settings.isPaused(System.currentTimeMillis())

    BackHandler(onBack = onBack)
    SettingsSubpageScaffold(
        title = tr("Location for Hermes"),
        subtitle = config.binding?.let { trf("Sharing with %s on %s", it.profile, it.host) } ?: tr("Off by default"),
        onBack = onBack,
        actions = {
            SettingsStatusPill(
                label = when {
                    isPaused -> tr("Paused")
                    settings.isOn -> tr("Active")
                    else -> tr("Off")
                },
                color = when {
                    isPaused -> ConduitColors.Attention
                    settings.isOn -> ConduitColors.Success
                    else -> ConduitColors.TextSecondary
                },
            )
        },
    ) {
        // E2EE privacy summary card
        item(key = "loc-e2ee") {
            ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(ConduitColors.Accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = ConduitColors.Accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = tr("Sealed end to end"),
                            style = MaterialTheme.typography.titleSmall,
                            color = ConduitColors.TextPrimary,
                        )
                        Text(
                            text = LocationSettingsText.consent(profile, host.ifBlank { tr("your Hermes host") }),
                            style = MaterialTheme.typography.bodySmall,
                            color = ConduitColors.TextSecondary,
                        )
                        ui.sync.lastSentMillis?.let {
                            Text(
                                text = trf("Last sent %s", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))),
                                style = MaterialTheme.typography.labelSmall,
                                color = ConduitColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }

        if (ui.boundElsewhere) {
            item(key = "loc-bound-elsewhere") {
                SettingsNoticeBanner(
                    message = tr("Sharing is bound to another dashboard or profile than the one you're signed in to, so nothing is sent from here. Open that one, or delete the location data below to start over."),
                )
            }
        }

        ui.sync.pause?.let { pause ->
            item(key = "loc-sync-pause") {
                SettingsNoticeBanner(message = LocationSettingsText.pause(pause))
            }
        }

        ui.lastError?.let { err ->
            item(key = "loc-last-error") {
                SettingsNoticeBanner(message = err, isError = true)
            }
        }

        if (ui.access == LocationFixProvider.Access.NONE && settings.isOn) {
            item(key = "loc-access-off") {
                SettingsNoticeBanner(
                    message = tr("Location is off for Conduit on this phone."),
                    isError = true,
                    trailing = {
                        ConduitAccentButton(
                            label = tr("Open Settings"),
                            icon = Icons.Rounded.Settings,
                            style = AccentButtonStyle.TONAL,
                            onClick = ::openAppSettings,
                        )
                    },
                )
            }
        }

        // Instant Pause glass banner when paused
        if (isPaused) {
            item(key = "loc-paused-banner") {
                ConduitGlassSurface(
                    cornerRadius = ConduitRadius.Banner,
                    tint = ConduitColors.Attention.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(ConduitColors.Attention.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PauseCircle,
                                contentDescription = null,
                                tint = ConduitColors.Attention,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("Paused"),
                                style = MaterialTheme.typography.titleSmall,
                                color = ConduitColors.Attention,
                            )
                            Text(
                                text = if (settings.pausedUntilMillis == LocationSharingSettings.FOREVER) {
                                    tr("Paused until you turn it back on.")
                                } else {
                                    trf(
                                        "Paused until %s.",
                                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                            .format(Date(settings.pausedUntilMillis ?: 0)),
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ConduitColors.TextSecondary,
                            )
                        }
                        ConduitAccentButton(
                            label = tr("Resume"),
                            icon = Icons.Rounded.PlayArrow,
                            style = AccentButtonStyle.PRIMARY,
                            onClick = { controller.pause(null) },
                        )
                    }
                }
            }
        }

        // Layer 1: While talking
        item(key = "loc-talking") {
            LocationSectionCard(
                title = tr("While I'm talking to Hermes"),
                icon = Icons.Rounded.ChatBubbleOutline,
                tint = ConduitColors.Accent,
            ) {
                SettingsToggleRow(
                    title = tr("While I'm talking to Hermes"),
                    subtitle = tr("A position when you send a message or start a call."),
                    checked = settings.talking,
                    onCheckedChange = { on ->
                        if (on) requestLayer("talking") else controller.setLayer(talking = false)
                    },
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
                if (settings.talking) {
                    PrecisionSegmentedSelector(settings.talkingPrecision) {
                        controller.setPrecision(talking = it)
                    }
                }
            }
        }

        // Layer 2: In the background
        item(key = "loc-background") {
            LocationSectionCard(
                title = tr("In the background"),
                icon = Icons.Rounded.MyLocation,
                tint = ConduitColors.AuraText,
            ) {
                SettingsToggleRow(
                    title = tr("In the background"),
                    subtitle = tr("On Android this sends a position when you open Conduit. It doesn't follow you in the background or notice saved places yet; with location allowed all the time, Walking past can notice shops near you."),
                    checked = settings.background,
                    onCheckedChange = { on ->
                        if (on) requestLayer("background") else controller.setLayer(background = false)
                    },
                )
                if (settings.background) {
                    PrecisionSegmentedSelector(settings.backgroundPrecision) {
                        controller.setPrecision(background = it)
                    }
                }
                if (settings.background && settings.backgroundPrecision == LocationPrecision.PRECISE && !ui.backgroundGranted) {
                    SettingsNoticeBanner(
                        message = tr("Walking past notices shops near you only when Android lets Conduit use your location all the time. On the next screen, choose “Allow all the time” for location."),
                    )
                    ConduitAccentButton(
                        label = tr("Allow location all the time"),
                        icon = Icons.Rounded.MyLocation,
                        style = AccentButtonStyle.TONAL,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 30) {
                                openAppSettings()
                            } else {
                                backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Saved places (kind circles, Private pill, inline radius slider)
        item(key = "loc-places") {
            LocationSectionCard(
                title = tr("Saved places"),
                count = "${config.places.size}/${LocationSavedPlace.MAX_COUNT}",
                icon = Icons.Rounded.LocationOn,
                tint = ConduitColors.Accent,
            ) {
                if (config.places.isEmpty()) {
                    Footnote(tr("Hermes learns the names and which one you're at. Where a place is never leaves this phone. A private place is only ever heard as \"a private place\"."))
                } else {
                    config.places.forEachIndexed { idx, place ->
                        if (idx > 0) ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                        SavedPlaceRow(
                            place = place,
                            onEdit = { editing = place },
                            onRadiusChange = { radius -> controller.savePlace(place.copy(radius = radius)) },
                            onRemove = { controller.removePlace(place.id) },
                        )
                    }
                    Footnote(tr("Hermes learns the names and which one you're at. Where a place is never leaves this phone. A private place is only ever heard as \"a private place\"."))
                }
                if (config.places.size < LocationSavedPlace.MAX_COUNT) {
                    ConduitAccentButton(
                        label = tr("Add a place"),
                        icon = Icons.Rounded.AddLocationAlt,
                        style = AccentButtonStyle.TONAL,
                        onClick = {
                            editing = LocationSavedPlace(
                                name = "",
                                kind = LocationPlaceKind.HOME,
                                latitude = Double.NaN,
                                longitude = Double.NaN,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Instant Pause actions
        if (!isPaused) {
            item(key = "loc-pause") {
                LocationSectionCard(
                    title = tr("Pause"),
                    icon = Icons.Rounded.PauseCircle,
                    tint = ConduitColors.Attention,
                ) {
                    val hour = 60 * 60 * 1000L
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ConduitAccentButton(
                            label = tr("Pause for an hour"),
                            style = AccentButtonStyle.TONAL,
                            onClick = { controller.pause(System.currentTimeMillis() + hour) },
                            modifier = Modifier.weight(1f),
                        )
                        ConduitAccentButton(
                            label = tr("Pause until tomorrow"),
                            style = AccentButtonStyle.TONAL,
                            onClick = { controller.pause(System.currentTimeMillis() + 24 * hour) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    ConduitAccentButton(
                        label = tr("Pause until I turn it back on"),
                        style = AccentButtonStyle.TONAL,
                        onClick = { controller.pause(LocationSharingSettings.FOREVER) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Host retention (FilterChip FlowRow)
        item(key = "loc-retention") {
            LocationSectionCard(
                title = tr("History on the host"),
                icon = Icons.Rounded.History,
                tint = ConduitColors.TextSecondary,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LocationSharingSettings.RETENTION_CHOICES.forEach { days ->
                        FilterChip(
                            selected = settings.retentionDays == days,
                            onClick = { controller.setRetention(days) },
                            label = { Text(LocationSettingsText.retention(days)) },
                        )
                    }
                }
            }
        }

        // Other profiles
        item(key = "loc-other-profiles") {
            LocationSectionCard(
                title = tr("Other profiles"),
                icon = Icons.Rounded.Group,
                tint = ConduitColors.AuraText,
            ) {
                SettingsToggleRow(
                    title = tr("Other profiles"),
                    subtitle = trf(
                        "When this is on, other Hermes profiles on %s that are paired with this phone can read your location and ask for a fresh one. Place rules stay with %s.",
                        host.ifBlank { tr("this host") },
                        profile,
                    ),
                    checked = settings.otherProfiles,
                    onCheckedChange = { controller.setOtherProfiles(it) },
                )
            }
        }

        // Read log
        item(key = "loc-reads") {
            LocationSectionCard(
                title = tr("When Hermes read your location"),
                icon = Icons.Rounded.Visibility,
                tint = ConduitColors.TextSecondary,
            ) {
                ui.hostStatus?.let { Footnote(trf("Reads in the last 24 hours: %s", it.readsToday)) }
                if (ui.hostFailed) SettingsNoticeBanner(message = tr("Couldn't reach the host."))
                ui.reads.take(10).forEachIndexed { idx, read ->
                    if (idx > 0) ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = read.action.ifBlank { tr("Checked where you are") },
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConduitColors.TextPrimary,
                        )
                        Text(
                            text = listOfNotNull(read.sessionTitle, read.platform, read.at).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = ConduitColors.TextSecondary,
                        )
                    }
                }
            }
        }

        // Place rules
        if (ui.rules.isNotEmpty()) {
            item(key = "loc-rules") {
                LocationSectionCard(
                    title = tr("Place rules"),
                    icon = Icons.Rounded.NotificationsActive,
                    tint = ConduitColors.Scheduled,
                ) {
                    ui.rules.forEachIndexed { idx, rule ->
                        if (idx > 0) ConduitHairlineDivider(insetStart = 0.dp, insetEnd = 0.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = rule.what,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ConduitColors.TextPrimary,
                                )
                                val where = if (rule.isAnySavedPlace) tr("Any saved place") else rule.placeName ?: tr("A saved place")
                                val event = when (rule.event) {
                                    "arrive" -> tr("arrive")
                                    "leave" -> tr("leave")
                                    else -> tr("arrive or leave")
                                }
                                Footnote(
                                    listOfNotNull(where, event, rule.days, rule.hours).joinToString(" · ") +
                                        if (rule.calls) " · " + tr("Calls you") else "",
                                )
                            }
                            IconButton(onClick = { controller.deleteRule(rule.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = tr("Delete rule"),
                                    tint = ConduitColors.Destructive,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Delete location data
        item(key = "loc-delete") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ConduitAccentButton(
                    label = trf("Delete location data on %s", host.ifBlank { tr("the host") }),
                    icon = Icons.Rounded.LocationOff,
                    style = AccentButtonStyle.DESTRUCTIVE,
                    enabled = config.binding != null && !ui.busy,
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                Footnote(tr("Deletes what the host kept from this phone and turns sharing off."))
            }
        }
    }

    consentFor?.let {
        AlertDialog(
            onDismissRequest = { consentFor = null; wantedLayer = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = tr("Location for Hermes"),
                    style = MaterialTheme.typography.titleMedium,
                    color = ConduitColors.TextPrimary,
                )
            },
            text = {
                Text(
                    text = LocationSettingsText.consent(profile, host.ifBlank { tr("your Hermes host") }),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        consentFor = null
                        val l = wantedLayer
                        if (l != null) {
                            if (ui.access == LocationFixProvider.Access.NONE) {
                                permission.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ),
                                )
                            } else {
                                wantedLayer = null
                                enable(l)
                            }
                        }
                    },
                ) {
                    Text(tr("Turn on"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { consentFor = null; wantedLayer = null }) {
                    Text(tr("Not now"), color = ConduitColors.TextSecondary)
                }
            },
        )
    }

    if (confirmDelete) {
        ConfirmationDialog(
            title = trf("Delete location data on %s", host.ifBlank { tr("the host") }),
            message = tr("This phone's location history on the host is deleted and sharing turns off."),
            confirmLabel = tr("Delete"),
            isDestructive = true,
            onConfirm = {
                confirmDelete = false
                controller.deleteFromHost(everything = false)
            },
            onDismiss = { confirmDelete = false },
        )
    }

    editing?.let { place ->
        PlaceEditor(
            initial = place,
            canLocate = ui.access != LocationFixProvider.Access.NONE,
            onLocate = { controller.currentPosition() },
            onSave = { controller.savePlace(it); editing = null },
            onDelete = { controller.removePlace(it); editing = null },
            onCancel = { editing = null },
            isNew = config.places.none { it.id == place.id },
        )
    }
}

@Composable
private fun LocationSectionCard(
    title: String,
    icon: ImageVector,
    tint: Color,
    count: String? = null,
    content: @Composable () -> Unit,
) {
    ConduitSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().settingsSearchAnchor(title, markOutset = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ConduitColors.TextPrimary,
                    modifier = Modifier.semantics { heading() },
                )
                if (count != null) Text(count, style = MaterialTheme.typography.bodySmall, color = ConduitColors.TextSecondary)
            }
            content()
        }
    }
}

/** Segmented precision selector (`Places | Area | Precise`). */
@Composable
private fun PrecisionSegmentedSelector(current: LocationPrecision, onPick: (LocationPrecision) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSegmentedBar(
            options = LocationPrecision.entries,
            selectedOption = current,
            labelOf = { precision ->
                when (precision) {
                    LocationPrecision.PLACES -> tr("Places")
                    LocationPrecision.AREA -> tr("Area")
                    LocationPrecision.PRECISE -> tr("Precise")
                }
            },
            descriptionOf = { LocationSettingsText.precisionTitle(it) },
            onSelect = onPick,
        )
        Footnote(LocationSettingsText.precisionDetail(current))
    }
}

@Composable
private fun SavedPlaceRow(
    place: LocationSavedPlace,
    onEdit: () -> Unit,
    onRadiusChange: (Double) -> Unit,
    onRemove: () -> Unit,
) {
    val view = LocalView.current
    var sliderRadius by remember(place.id, place.radius) { mutableFloatStateOf(place.radius.toFloat()) }
    var showRadiusEditor by remember(place.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    showRadiusEditor = !showRadiusEditor
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val iconTint = if (place.isPrivate) ConduitColors.Scheduled else ConduitColors.Accent
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (place.isPrivate) Icons.Rounded.Lock else placeKindIcon(place.kind),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (place.isPrivate) tr("Private place") else place.name.ifBlank { tr("Saved place") },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ConduitColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (place.isPrivate) {
                        SettingsStatusPill(label = tr("Private"), color = ConduitColors.Scheduled)
                    }
                    Text(
                        text = trf("%s m", sliderRadius.roundToInt()),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = ConduitColors.TextTertiary,
                    )
                }
                Text(
                    text = LocationSettingsText.kindTitle(place.kind),
                    style = MaterialTheme.typography.bodySmall,
                    color = ConduitColors.TextSecondary,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = tr("Edit place"),
                    tint = ConduitColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = tr("Delete"),
                    tint = ConduitColors.Destructive,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        AnimatedVisibility(visible = showRadiusEditor) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ConduitColors.CardFill)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("Geofence radius"),
                        style = MaterialTheme.typography.labelMedium,
                        color = ConduitColors.TextSecondary,
                    )
                    Text(
                        text = trf("%s m", sliderRadius.roundToInt()),
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        color = ConduitColors.Accent,
                    )
                }
                Slider(
                    value = sliderRadius,
                    onValueChange = { sliderRadius = it },
                    onValueChangeFinished = {
                        onRadiusChange(
                            sliderRadius.toDouble().coerceIn(
                                LocationSavedPlace.MIN_RADIUS,
                                LocationSavedPlace.MAX_RADIUS,
                            ),
                        )
                    },
                    valueRange = LocationSavedPlace.MIN_RADIUS.toFloat()..LocationSavedPlace.MAX_RADIUS.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = ConduitColors.Accent,
                        activeTrackColor = ConduitColors.Accent,
                    ),
                )
            }
        }
    }
}

private fun placeKindIcon(kind: LocationPlaceKind): ImageVector = when (kind) {
    LocationPlaceKind.HOME -> Icons.Rounded.Home
    LocationPlaceKind.WORK -> Icons.Rounded.Work
    LocationPlaceKind.GYM -> Icons.Rounded.FitnessCenter
    LocationPlaceKind.SCHOOL -> Icons.Rounded.School
    LocationPlaceKind.OTHER -> Icons.Rounded.Explore
}

@Composable
private fun PlaceEditor(
    initial: LocationSavedPlace,
    isNew: Boolean,
    canLocate: Boolean,
    onLocate: suspend () -> app.conduit.android.location.LocationRawFix?,
    onSave: (LocationSavedPlace) -> Unit,
    onDelete: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var kind by remember { mutableStateOf(initial.kind) }
    var private by remember { mutableStateOf(initial.isPrivate) }
    var radius by remember { mutableFloatStateOf(initial.radius.toFloat()) }
    var lat by remember { mutableStateOf(initial.latitude) }
    var lon by remember { mutableStateOf(initial.longitude) }
    var finding by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val located = !lat.isNaN() && !lon.isNaN()

    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = if (isNew) tr("Add a place") else tr("Edit place"),
                style = MaterialTheme.typography.titleMedium,
                color = ConduitColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(LocationSavedPlace.MAX_NAME_LENGTH) },
                    label = { Text(tr("Name")) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                SharingChoiceRow(
                    title = tr("Kind"),
                    value = LocationSettingsText.kindTitle(kind),
                    choices = LocationPlaceKind.entries.map { LocationSettingsText.kindTitle(it) },
                ) { kind = LocationPlaceKind.entries[it] }
                SharingSwitchRow(tr("Private place"), private) { private = it }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = trf("Radius: %s m", radius.roundToInt()),
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                    )
                    Slider(
                        value = radius,
                        onValueChange = { radius = it },
                        valueRange = LocationSavedPlace.MIN_RADIUS.toFloat()..LocationSavedPlace.MAX_RADIUS.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = ConduitColors.Accent,
                            activeTrackColor = ConduitColors.Accent,
                        ),
                    )
                }
                ConduitAccentButton(
                    label = if (finding) tr("Finding you…") else tr("Use my current location"),
                    icon = Icons.Rounded.MyLocation,
                    style = AccentButtonStyle.TONAL,
                    enabled = canLocate && !finding,
                    onClick = {
                        finding = true
                        failed = false
                        scope.launch {
                            val fix = onLocate()
                            finding = false
                            if (fix == null) failed = true else {
                                lat = fix.latitude
                                lon = fix.longitude
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (located) {
                    Text(
                        text = "%.4f, %.4f".format(lat, lon),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = ConduitColors.TextSecondary,
                    )
                }
                if (failed) {
                    Text(
                        text = tr("Couldn't find your position."),
                        style = MaterialTheme.typography.bodySmall,
                        color = ConduitColors.Attention,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = located && name.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            kind = kind,
                            isPrivate = private,
                            radius = radius.toDouble(),
                            latitude = lat,
                            longitude = lon,
                        ),
                    )
                },
            ) {
                Text(tr("Save"), color = ConduitColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = { onDelete(initial.id) }) {
                        Text(tr("Delete"), color = ConduitColors.Destructive)
                    }
                }
                TextButton(onClick = onCancel) {
                    Text(tr("Cancel"), color = ConduitColors.TextSecondary)
                }
            }
        },
    )
}

@Composable
internal fun SharingSwitchRow(title: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingsToggleRow(
        title = title,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onChange,
    )
}

/** A row that opens a menu of [choices] and reports the index picked. */
@Composable
internal fun SharingChoiceRow(title: String, value: String, choices: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { open = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = ConduitColors.TextSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = ConduitColors.Accent,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ConduitColors.TextTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        ConduitDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEachIndexed { index, choice ->
                val isSelected = choice == value
                DropdownMenuItem(
                    text = {
                        Text(
                            text = choice,
                            color = if (isSelected) ConduitColors.Accent else ConduitColors.TextPrimary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = tr("Selected"),
                                tint = ConduitColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        onPick(index)
                    },
                )
            }
        }
    }
}

package app.conduit.android.data

import android.Manifest
import android.os.Build

/** A screen in Android's own settings where one kind of access is switched on or off. */
enum class PermissionAccessScreen {
    APP_SETTINGS, APP_NOTIFICATIONS, OVERLAY, EXACT_ALARMS, FULL_SCREEN_INTENT,
    UNKNOWN_APP_SOURCES, NOTIFICATION_ACCESS, DND_ACCESS, BATTERY,
}

/** How Settings > Permissions turns one thing on. */
sealed interface PermissionRule {
    /** Android's own prompt, for these permissions. */
    data class Ask(val permissions: List<String>) : PermissionRule

    /** "All the time" location, on top of location while using. */
    data class LocationAllTime(val canAsk: Boolean) : PermissionRule

    /** Notifications: a permission Android asks for on 13+, a switch in Android's settings before. */
    data object Notifications : PermissionRule

    /** A switch that lives in Android's settings. */
    data class Access(val screen: PermissionAccessScreen) : PermissionRule

    /** Health Connect's own permissions, through Settings > Health. */
    data object Health : PermissionRule

    /** Only a computer with adb can turn it on. */
    data class FromComputer(
        val commands: List<String>,
        /** The permission Android reports, for the ones `pm grant` turns on. */
        val checkPermission: String? = null,
        /** A command that shows whether it is on, for the ones the phone cannot check itself. */
        val checkCommand: String? = null,
    ) : PermissionRule
}

/** The heading a row sits under. */
enum class PermissionGroup { PHONE, ACCESS, COMPUTER }

/** One line of Settings > Permissions: something Conduit can do on this phone. */
data class PermissionRow(
    val id: String,
    val group: PermissionGroup,
    val title: String,
    val detail: String,
    val rule: PermissionRule,
)

/** What Settings > Permissions can say about one row. */
enum class PermissionState { ALLOWED, ALLOWED_ALL_TIME, FOREGROUND_ONLY, NOT_ALLOWED, WONT_ASK, NOT_CHECKABLE }

/** How a person turns a row on from this screen. */
sealed interface PermissionPrompt {
    data class Ask(val permissions: List<String>) : PermissionPrompt
    data class Open(val screen: PermissionAccessScreen) : PermissionPrompt
    data object Health : PermissionPrompt
}

/** What the phone reports about its permissions at one moment. */
data class PermissionSnapshot(
    val granted: Set<String> = emptySet(),
    /** Runtime permissions already asked for that Android will not ask about again. */
    val wontAsk: Set<String> = emptySet(),
    val access: Map<PermissionAccessScreen, Boolean> = emptyMap(),
    val notificationsOn: Boolean = true,
    /** Null until Health Connect has answered. */
    val healthAllowed: Boolean? = null,
)

/**
 * The things Settings > Permissions lists, one row per thing a person understands, and
 * what each one's state and button are. Android-only: iOS has no counterpart.
 */
object PermissionCatalog {
    const val CAMERA = "camera"
    const val MICROPHONE = "microphone"
    const val NOTIFICATIONS = "notifications"
    const val LOCATION = "location"
    const val LOCATION_ALL_TIME = "location-all-time"
    const val CONTACTS = "contacts"
    const val CALENDAR = "calendar"
    const val HEALTH = "health"
    const val OVERLAY = "overlay"
    const val CALLS = "calls"
    const val EXACT_ALARMS = "exact-alarms"
    const val READ_NOTIFICATIONS = "read-notifications"
    const val DO_NOT_DISTURB = "do-not-disturb"
    const val INSTALL_UPDATES = "install-updates"
    const val BACKGROUND = "background"

    private val LOCATION_PERMISSIONS = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun rows(sdkInt: Int): List<PermissionRow> = buildList {
        add(PermissionRow(CAMERA, PermissionGroup.PHONE, tr("Camera"), tr("Take photos for QR codes, pictures in chat and mini apps."), PermissionRule.Ask(listOf(Manifest.permission.CAMERA))))
        add(PermissionRow(MICROPHONE, PermissionGroup.PHONE, tr("Microphone"), tr("Hear you in voice chats, dictation and the wake phrase."), PermissionRule.Ask(listOf(Manifest.permission.RECORD_AUDIO))))
        add(PermissionRow(
            NOTIFICATIONS, PermissionGroup.PHONE, tr("Notifications"), tr("Show replies, reminders and calls from Hermes."),
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) PermissionRule.Notifications else PermissionRule.Access(PermissionAccessScreen.APP_NOTIFICATIONS),
        ))
        add(PermissionRow(LOCATION, PermissionGroup.PHONE, tr("Location"), tr("Share where you are while you use Conduit."), PermissionRule.Ask(LOCATION_PERMISSIONS)))
        if (sdkInt >= Build.VERSION_CODES.Q) {
            add(PermissionRow(
                LOCATION_ALL_TIME, PermissionGroup.PHONE, tr("Location all the time"), tr("Notice places near you for Walking past while Conduit is closed."),
                PermissionRule.LocationAllTime(canAsk = sdkInt < Build.VERSION_CODES.R),
            ))
        }
        add(PermissionRow(CONTACTS, PermissionGroup.PHONE, tr("Contacts"), tr("Pick people to share with Hermes, and let Hermes keep their details up to date."), PermissionRule.Ask(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS))))
        add(PermissionRow(CALENDAR, PermissionGroup.PHONE, tr("Calendar"), tr("Share your events and let Hermes add or change reminders."), PermissionRule.Ask(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))))
        add(PermissionRow(HEALTH, PermissionGroup.PHONE, tr("Health data"), tr("Share steps, heart rate, sleep and more from Health Connect."), PermissionRule.Health))
        add(PermissionRow(OVERLAY, PermissionGroup.ACCESS, tr("Show over other apps"), tr("Show the assistant bubble and messages from mini apps over other apps."), PermissionRule.Access(PermissionAccessScreen.OVERLAY)))
        add(PermissionRow(CALLS, PermissionGroup.ACCESS, tr("Calls from Hermes"), tr("Let a call from Hermes ring full screen while the phone is locked."), PermissionRule.Access(PermissionAccessScreen.FULL_SCREEN_INTENT)))
        add(PermissionRow(EXACT_ALARMS, PermissionGroup.ACCESS, tr("Alarms and reminders"), tr("Let Hermes set alarms and reminders for the exact time."), PermissionRule.Access(PermissionAccessScreen.EXACT_ALARMS)))
        add(PermissionRow(READ_NOTIFICATIONS, PermissionGroup.ACCESS, tr("Read notifications"), tr("Let mini apps you allow read notifications from other apps."), PermissionRule.Access(PermissionAccessScreen.NOTIFICATION_ACCESS)))
        add(PermissionRow(DO_NOT_DISTURB, PermissionGroup.ACCESS, tr("Change Do Not Disturb"), tr("Let mini apps you allow turn Do Not Disturb on or off."), PermissionRule.Access(PermissionAccessScreen.DND_ACCESS)))
        add(PermissionRow(INSTALL_UPDATES, PermissionGroup.ACCESS, tr("Install updates"), tr("Install Conduit updates you download from GitHub."), PermissionRule.Access(PermissionAccessScreen.UNKNOWN_APP_SOURCES)))
        add(PermissionRow(BACKGROUND, PermissionGroup.ACCESS, tr("Run in the background"), tr("Keep Conduit connected so calls and reminders arrive on time while Conduit is closed."), PermissionRule.Access(PermissionAccessScreen.BATTERY)))
    }

    /** Every permission the rows mention, for the phone to check. */
    fun permissionNames(rows: List<PermissionRow>): List<String> = rows.flatMap { row ->
        when (val rule = row.rule) {
            is PermissionRule.Ask -> rule.permissions
            is PermissionRule.LocationAllTime -> listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            PermissionRule.Notifications -> listOf(Manifest.permission.POST_NOTIFICATIONS)
            is PermissionRule.FromComputer -> listOfNotNull(rule.checkPermission)
            else -> emptyList()
        }
    }.distinct()

    fun stateOf(row: PermissionRow, snapshot: PermissionSnapshot): PermissionState = when (val rule = row.rule) {
        is PermissionRule.Ask -> when {
            // Android asks for a group's permissions together (contacts, calendar) and an approximate
            // location grants only the coarse one, so either permission makes the row usable.
            rule.permissions.any { it in snapshot.granted } -> PermissionState.ALLOWED
            rule.permissions.all { it in snapshot.wontAsk } -> PermissionState.WONT_ASK
            else -> PermissionState.NOT_ALLOWED
        }
        is PermissionRule.LocationAllTime -> when {
            Manifest.permission.ACCESS_BACKGROUND_LOCATION in snapshot.granted -> PermissionState.ALLOWED_ALL_TIME
            foregroundLocationGranted(snapshot) -> PermissionState.FOREGROUND_ONLY
            else -> PermissionState.NOT_ALLOWED
        }
        PermissionRule.Notifications -> when {
            Manifest.permission.POST_NOTIFICATIONS in snapshot.granted && snapshot.notificationsOn -> PermissionState.ALLOWED
            Manifest.permission.POST_NOTIFICATIONS in snapshot.wontAsk -> PermissionState.WONT_ASK
            else -> PermissionState.NOT_ALLOWED
        }
        is PermissionRule.Access -> if (snapshot.access[rule.screen] == true) PermissionState.ALLOWED else PermissionState.NOT_ALLOWED
        PermissionRule.Health -> if (snapshot.healthAllowed == true) PermissionState.ALLOWED else PermissionState.NOT_ALLOWED
        is PermissionRule.FromComputer -> when {
            rule.checkPermission == null -> PermissionState.NOT_CHECKABLE
            rule.checkPermission in snapshot.granted -> PermissionState.ALLOWED
            else -> PermissionState.NOT_ALLOWED
        }
    }

    /** How a person turns [row] on from here, or null when it already is on or only a computer can. */
    fun promptFor(row: PermissionRow, snapshot: PermissionSnapshot, state: PermissionState): PermissionPrompt? = when (val rule = row.rule) {
        is PermissionRule.Ask -> when (state) {
            PermissionState.ALLOWED -> null
            PermissionState.WONT_ASK -> PermissionPrompt.Open(PermissionAccessScreen.APP_SETTINGS)
            else -> PermissionPrompt.Ask(rule.permissions)
        }
        is PermissionRule.LocationAllTime -> when (state) {
            PermissionState.ALLOWED_ALL_TIME -> null
            else -> if (rule.canAsk) PermissionPrompt.Ask(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) else PermissionPrompt.Open(PermissionAccessScreen.APP_SETTINGS)
        }
        PermissionRule.Notifications -> when {
            state == PermissionState.ALLOWED -> null
            state == PermissionState.NOT_ALLOWED && Manifest.permission.POST_NOTIFICATIONS !in snapshot.granted -> PermissionPrompt.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS))
            else -> PermissionPrompt.Open(PermissionAccessScreen.APP_NOTIFICATIONS)
        }
        is PermissionRule.Access -> if (state == PermissionState.ALLOWED) null else PermissionPrompt.Open(rule.screen)
        PermissionRule.Health -> PermissionPrompt.Health
        is PermissionRule.FromComputer -> null
    }

    /** What a row's state reads as, in plain words. */
    fun stateText(state: PermissionState): String = when (state) {
        PermissionState.ALLOWED -> tr("Allowed")
        PermissionState.ALLOWED_ALL_TIME -> tr("Allowed all the time")
        PermissionState.FOREGROUND_ONLY -> tr("Only while the app is open")
        PermissionState.NOT_ALLOWED, PermissionState.WONT_ASK -> tr("Not allowed")
        PermissionState.NOT_CHECKABLE -> tr("Can't be checked on this phone")
    }

    private fun foregroundLocationGranted(snapshot: PermissionSnapshot): Boolean =
        Manifest.permission.ACCESS_FINE_LOCATION in snapshot.granted || Manifest.permission.ACCESS_COARSE_LOCATION in snapshot.granted
}

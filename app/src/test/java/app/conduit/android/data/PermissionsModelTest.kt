package app.conduit.android.data

import android.Manifest
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PermissionsModelTest {
    @Before fun setUp() { AppStrings.resolver = null }
    @After fun tearDown() { AppStrings.resolver = null }

    private fun row(id: String, sdk: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE) = PermissionCatalog.rows(sdk).first { it.id == id }

    @Test
    fun `one row asks for the reading and writing permissions of the same thing together`() {
        assertEquals(listOf(Manifest.permission.CAMERA), (row(PermissionCatalog.CAMERA).rule as PermissionRule.Ask).permissions)
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), (row(PermissionCatalog.MICROPHONE).rule as PermissionRule.Ask).permissions)
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            (row(PermissionCatalog.LOCATION).rule as PermissionRule.Ask).permissions,
        )
        assertEquals(
            listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
            (row(PermissionCatalog.CONTACTS).rule as PermissionRule.Ask).permissions,
        )
        assertEquals(
            listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            (row(PermissionCatalog.CALENDAR).rule as PermissionRule.Ask).permissions,
        )
    }

    @Test
    fun `every row has its own id and plain words`() {
        val rows = PermissionCatalog.rows(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertEquals(rows.size, rows.map { it.id }.toSet().size)
        assertTrue(rows.all { it.title.isNotBlank() && it.detail.isNotBlank() })
        assertTrue(rows.none { "android.permission" in it.title || "android.permission" in it.detail })
    }

    @Test
    fun `a row that asks for two permissions is on when Android grants either`() {
        val contacts = row(PermissionCatalog.CONTACTS)
        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(contacts, PermissionSnapshot()))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(contacts, PermissionSnapshot(granted = setOf(Manifest.permission.READ_CONTACTS))))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(contacts, PermissionSnapshot(granted = setOf(Manifest.permission.WRITE_CONTACTS))))
        assertEquals(
            PermissionState.WONT_ASK,
            PermissionCatalog.stateOf(
                contacts,
                PermissionSnapshot(wontAsk = setOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
            ),
        )
        assertEquals(
            PermissionState.NOT_ALLOWED,
            PermissionCatalog.stateOf(contacts, PermissionSnapshot(wontAsk = setOf(Manifest.permission.READ_CONTACTS))),
        )
        assertEquals(
            PermissionPrompt.Ask(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
            PermissionCatalog.promptFor(contacts, PermissionSnapshot(), PermissionState.NOT_ALLOWED),
        )
    }

    @Test
    fun `state words for allowed denied and permanent denial`() {
        val camera = row(PermissionCatalog.CAMERA)
        val granted = PermissionSnapshot(granted = setOf(Manifest.permission.CAMERA))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(camera, granted))
        assertEquals("Allowed", PermissionCatalog.stateText(PermissionState.ALLOWED))
        assertNull(PermissionCatalog.promptFor(camera, granted, PermissionState.ALLOWED))

        val denied = PermissionSnapshot()
        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(camera, denied))
        assertEquals("Not allowed", PermissionCatalog.stateText(PermissionState.NOT_ALLOWED))
        assertEquals(PermissionPrompt.Ask(listOf(Manifest.permission.CAMERA)), PermissionCatalog.promptFor(camera, denied, PermissionState.NOT_ALLOWED))

        val wontAsk = PermissionSnapshot(wontAsk = setOf(Manifest.permission.CAMERA))
        assertEquals(PermissionState.WONT_ASK, PermissionCatalog.stateOf(camera, wontAsk))
        assertEquals("Not allowed", PermissionCatalog.stateText(PermissionState.WONT_ASK))
        assertEquals(PermissionPrompt.Open(PermissionAccessScreen.APP_SETTINGS), PermissionCatalog.promptFor(camera, wontAsk, PermissionState.WONT_ASK))
    }

    @Test
    fun `location all the time appears only where android asks for it apart from location`() {
        assertTrue(PermissionCatalog.rows(Build.VERSION_CODES.P).none { it.id == PermissionCatalog.LOCATION_ALL_TIME })
        assertTrue(PermissionCatalog.rows(Build.VERSION_CODES.Q).any { it.id == PermissionCatalog.LOCATION_ALL_TIME })
    }

    @Test
    fun `location all the time reads as allowed all the time only while open or not allowed`() {
        val allTime = row(PermissionCatalog.LOCATION_ALL_TIME)
        val always = PermissionSnapshot(granted = setOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        assertEquals(PermissionState.ALLOWED_ALL_TIME, PermissionCatalog.stateOf(allTime, always))
        assertEquals("Allowed all the time", PermissionCatalog.stateText(PermissionState.ALLOWED_ALL_TIME))
        assertNull(PermissionCatalog.promptFor(allTime, always, PermissionState.ALLOWED_ALL_TIME))

        val whileOpen = PermissionSnapshot(granted = setOf(Manifest.permission.ACCESS_FINE_LOCATION))
        assertEquals(PermissionState.FOREGROUND_ONLY, PermissionCatalog.stateOf(allTime, whileOpen))
        assertEquals("Only while the app is open", PermissionCatalog.stateText(PermissionState.FOREGROUND_ONLY))
        // Android 11 and newer only offer "all the time" on this app's own settings page.
        assertEquals(PermissionPrompt.Open(PermissionAccessScreen.APP_SETTINGS), PermissionCatalog.promptFor(allTime, whileOpen, PermissionState.FOREGROUND_ONLY))
        // Android 10 still asks in a dialog.
        val askable = row(PermissionCatalog.LOCATION_ALL_TIME, sdk = Build.VERSION_CODES.Q)
        assertEquals(
            PermissionPrompt.Ask(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
            PermissionCatalog.promptFor(askable, whileOpen, PermissionState.FOREGROUND_ONLY),
        )

        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(allTime, PermissionSnapshot()))
    }

    @Test
    fun `notifications is a prompt on android 13 and a settings switch before`() {
        val modern = row(PermissionCatalog.NOTIFICATIONS, sdk = Build.VERSION_CODES.TIRAMISU)
        assertEquals(PermissionRule.Notifications, modern.rule)
        val granted = PermissionSnapshot(granted = setOf(Manifest.permission.POST_NOTIFICATIONS))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(modern, granted))
        assertEquals(
            PermissionPrompt.Ask(listOf(Manifest.permission.POST_NOTIFICATIONS)),
            PermissionCatalog.promptFor(modern, PermissionSnapshot(), PermissionState.NOT_ALLOWED),
        )
        // Granted, but the app's notifications are switched off in Android's settings.
        val off = PermissionSnapshot(granted = setOf(Manifest.permission.POST_NOTIFICATIONS), notificationsOn = false)
        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(modern, off))
        assertEquals(PermissionPrompt.Open(PermissionAccessScreen.APP_NOTIFICATIONS), PermissionCatalog.promptFor(modern, off, PermissionState.NOT_ALLOWED))

        val older = row(PermissionCatalog.NOTIFICATIONS, sdk = Build.VERSION_CODES.TIRAMISU - 1)
        assertEquals(PermissionRule.Access(PermissionAccessScreen.APP_NOTIFICATIONS), older.rule)
        assertEquals(
            PermissionState.ALLOWED,
            PermissionCatalog.stateOf(older, PermissionSnapshot(access = mapOf(PermissionAccessScreen.APP_NOTIFICATIONS to true))),
        )
    }

    @Test
    fun `special access rows open their android screen until switched on`() {
        val expected = mapOf(
            PermissionCatalog.OVERLAY to PermissionAccessScreen.OVERLAY,
            PermissionCatalog.CALLS to PermissionAccessScreen.FULL_SCREEN_INTENT,
            PermissionCatalog.EXACT_ALARMS to PermissionAccessScreen.EXACT_ALARMS,
            PermissionCatalog.READ_NOTIFICATIONS to PermissionAccessScreen.NOTIFICATION_ACCESS,
            PermissionCatalog.DO_NOT_DISTURB to PermissionAccessScreen.DND_ACCESS,
            PermissionCatalog.INSTALL_UPDATES to PermissionAccessScreen.UNKNOWN_APP_SOURCES,
            PermissionCatalog.BACKGROUND to PermissionAccessScreen.BATTERY,
        )
        for ((id, screen) in expected) {
            val special = row(id)
            assertEquals(PermissionRule.Access(screen), special.rule)
            assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(special, PermissionSnapshot()))
            assertEquals(PermissionPrompt.Open(screen), PermissionCatalog.promptFor(special, PermissionSnapshot(), PermissionState.NOT_ALLOWED))
            val allowed = PermissionSnapshot(access = mapOf(screen to true))
            assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(special, allowed))
            assertNull(PermissionCatalog.promptFor(special, allowed, PermissionState.ALLOWED))
        }
    }

    @Test
    fun `health goes to its settings page and reads allowed once granted`() {
        val health = row(PermissionCatalog.HEALTH)
        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(health, PermissionSnapshot(healthAllowed = null)))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(health, PermissionSnapshot(healthAllowed = true)))
        assertEquals(PermissionPrompt.Health, PermissionCatalog.promptFor(health, PermissionSnapshot(), PermissionState.NOT_ALLOWED))
    }

    @Test
    fun `a permission only a computer can grant says when it cannot be checked and when it can`() {
        val appop = PermissionRow(
            "usage", PermissionGroup.COMPUTER, "Usage access", "Let Hermes see which apps you use.",
            PermissionRule.FromComputer(listOf("adb shell appops set app.conduit.android GET_USAGE_STATS allow"), checkCommand = "adb shell appops get app.conduit.android GET_USAGE_STATS"),
        )
        assertEquals(PermissionState.NOT_CHECKABLE, PermissionCatalog.stateOf(appop, PermissionSnapshot()))
        assertEquals("Can't be checked on this phone", PermissionCatalog.stateText(PermissionState.NOT_CHECKABLE))
        assertNull(PermissionCatalog.promptFor(appop, PermissionSnapshot(), PermissionState.NOT_CHECKABLE))

        val secure = PermissionRow(
            "secure", PermissionGroup.COMPUTER, "System settings", "Let Hermes change a system setting.",
            PermissionRule.FromComputer(listOf("adb shell pm grant app.conduit.android android.permission.WRITE_SECURE_SETTINGS"), checkPermission = Manifest.permission.WRITE_SECURE_SETTINGS),
        )
        assertEquals(PermissionState.NOT_ALLOWED, PermissionCatalog.stateOf(secure, PermissionSnapshot()))
        assertEquals(PermissionState.ALLOWED, PermissionCatalog.stateOf(secure, PermissionSnapshot(granted = setOf(Manifest.permission.WRITE_SECURE_SETTINGS))))
        assertNull(PermissionCatalog.promptFor(secure, PermissionSnapshot(), PermissionState.NOT_ALLOWED))
        assertEquals(listOf(Manifest.permission.WRITE_SECURE_SETTINGS), PermissionCatalog.permissionNames(listOf(secure)))
    }

    @Test
    fun `the phone checks every permission the rows mention once`() {
        val names = PermissionCatalog.permissionNames(PermissionCatalog.rows(Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(names.size, names.toSet().size)
        assertTrue(Manifest.permission.CAMERA in names)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in names)
        assertTrue(Manifest.permission.ACCESS_BACKGROUND_LOCATION in names)
        assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in PermissionCatalog.permissionNames(PermissionCatalog.rows(Build.VERSION_CODES.P)))
    }
}

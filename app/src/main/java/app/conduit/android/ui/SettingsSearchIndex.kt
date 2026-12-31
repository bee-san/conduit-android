package app.conduit.android.ui

import app.conduit.android.data.*
import app.conduit.android.data.SettingsDestination.*

/** Search index catalog for Android Settings subpages, rows, picker choices, and profile config fields. */
object SettingsSearchIndexRegistry {

    fun pageFallbacks(): Map<SettingsDestination, String> = mapOf(
        VOICE to tr("Voice mode"),
        PULSE to tr("Pulse"),
        PHONE to tr("Sharing"),
        CREDENTIAL_VAULT to tr("Saved"),
        SHORTCUT_INBOX to tr("Shortcuts inbox"),
        SAVED_DASHBOARDS to tr("Saved Dashboards"),
    )

    fun cards(): List<SettingsSearchCard> = buildList {
        fun SettingsDestination.card(title: String, vararg rows: String, choices: Map<String, List<String>> = emptyMap()) =
            add(SettingsSearchCard(this, title, rows.toList(), choices))
        fun SettingsDestination.cards(vararg titles: String) = titles.forEach { card(it) }

        with(CHAT) {
            card(tr("Reply speed"), tr("Show reply speed"))
            card(tr("Text"), tr("Text size"), tr("Font style"), choices = mapOf(
                tr("Text size") to listOf(tr("Smallest"), tr("Smaller"), tr("Default"), tr("Larger"), tr("Largest")),
                tr("Font style") to listOf(tr("System"), tr("Serif"), tr("Monospace"), tr("Rounded")),
            ))
            card(tr("Typing"), tr("Return key sends"), tr("Autocorrect and capitalise sentences"))
            card(tr("Replies"), tr("Collapse long replies"), tr("Collapse replies longer than"))
            card(tr("Attachments"), tr("Attachment limit"))
            card(tr("Activity"), tr("Show tool steps as"), tr("Show scheduled-job reports in chat"), tr("Open reports in full"),
                choices = mapOf(tr("Show tool steps as") to listOf(tr("Summary"), tr("Detailed"), tr("Hidden"))))
            card(tr("Feedback"), tr("Haptic feedback"))
        }
        with(VOICE) {
            card(tr("Voice mode"), tr("Voice mode"), choices = mapOf(tr("Voice mode") to listOf(tr("Classic"), "Gemini Live", "GPT-Live", "Qwen Live", "Grok Live", "Local Live")))
            card(tr("Classic"), tr("Push to talk"), tr("Continuous Conversation"), tr("Pause before sending"), tr("Speaks with"))
            card(tr("GPT-Live"), tr("Calls from Hermes on the API key"), tr("Use Hermes personality"), tr("Voice"))
            card(tr("Speech server & Local Live"), tr("Your speech server"), tr("Hermes answers"))
            card(tr("Call audio & screen"), tr("Keep phone awake during voice conversations"), tr("Animate the call orb"))
            card(tr("Read Aloud"), tr("Read replies aloud"), tr("Speed"), tr("Speaks with"), tr("Hermes voice"))
            card(tr("Wake phrase"), tr("Listen for a wake phrase"), tr("Wake phrases"), tr("Start a new conversation"), tr("Listen while locked"), tr("Only while charging"))
            card(tr("Hermes and your settings"), tr("Let Hermes change settings"))
            card(tr("Dictation & voice messages"), tr("Engine"), tr("Voice message"), tr("Listens with"), tr("Custom words"), choices = mapOf(tr("Voice message") to listOf(tr("Same as dictation"))))
            card(tr("Ask Hermes About Screen"), tr("Ask Hermes About Screen"))
            card(tr("Digital assistant"))
            card(tr("Default assistant"), tr("Set as default assistant"))
            card(tr("Behavior"), tr("Bot / Profile"), tr("Pause before sending"), tr("Speak typed replies"), tr("Floating bubble"))
            card(tr("Screen context & lock screen"), tr("Offer screen context"), tr("Allow on lock screen"))
            card(tr("Preview"), tr("Try assistant overlay"))
        }
        with(CALLS) {
            cards(tr("Try a test call"), tr("Android call delivery"), tr("How to use calls"))
            card(tr("Calls from Hermes"), tr("Hermes can call me"), tr("Ring like a phone call"), tr("Ringtone"), tr("Answer automatically"),
                tr("Start on the speaker"), tr("Call when I ask"), tr("Hermes decides when to call"), tr("Call about approvals and questions"),
                tr("Wait while I'm at a screen"), tr("Time between calls"))
        }
        with(MODEL) {
            card(tr("Default model"), tr("Provider"), tr("Model"), tr("Reasoning"))
            card(tr("Fallback models"), tr("Add Fallback Model"), tr("Same as chats"))
            card(tr("Helper models"))
        }
        with(CAPABILITIES) {
            card(tr("Skills"), tr("Browse Skill Hub"), tr("Hub updates"))
            cards(tr("Tools"), tr("Connectors"), tr("Plugins"))
        }
        CREDENTIAL_VAULT.cards(tr("Saved"), tr("Password managers"))
        with(PULSE) {
            card(tr("Pulse"), tr("Enable Pulse"))
            card(tr("When Pulse speaks up"), tr("Daily reports"), tr("Hide private reminders on Lock Screen"))
            card(tr("Quiet times"), tr("Vacation quiet spell"), tr("Night"))
            card(tr("What Pulse reads & remembers"), tr("Memory"), tr("Deadlines from Shortcuts"), tr("Look things up first"), tr("Where you are"), tr("Walking past (Pulse Spots)"))
            card(tr("Behind the scenes"))
        }
        HEALTH.cards(tr("Sharing"), tr("What to share"), tr("History"), tr("Other profiles"))
        LOCATION.cards(tr("While I'm talking to Hermes"), tr("In the background"), tr("Saved places"), tr("Pause"), tr("History on the host"), tr("Other profiles"), tr("When Hermes read your location"), tr("Place rules"))
        with(PHONE) {
            cards(tr("Sharing"), tr("Saved reminders"))
            card(tr("Calendar"), tr("Reminders"), tr("Read only"), tr("Share notes, attendees and links"), tr("Share attendee emails"))
            card(tr("Changes from Hermes"), tr("Add without asking"))
            card(tr("Focus and phone status"), tr("Phone status"), tr("Focus"), tr("Hold calls from Hermes"), tr("Include with messages"))
            card(tr("Alarms and timers"), tr("Let Hermes set alarms and timers"), tr("Timers"))
            card(tr("People"), tr("Share the people you pick"), tr("Let Hermes edit contacts"))
            card(tr("Shortcuts"), tr("Let Hermes run shortcuts you list"), tr("Run without asking"))
            card(tr("Other profiles"), tr("Share with this host's other profiles"))
        }
        with(SHORTCUT_INBOX) {
            cards(tr("Shortcuts inbox"), tr("Logged"), tr("Delete"))
            card(tr("Broadcast access"), tr("Require broadcast token"))
        }
        SCREEN_QUESTION.cards(tr("Setup"), tr("How it works"))
        MINI_APPS.card(tr("On this phone"))
        BOT_DIRECTORY.card(tr("Who can find what"))
        with(APPEARANCE) {
            card(tr("Accent color"), tr("Accent color"), tr("Live Preview"), tr("Custom color"),
                choices = mapOf(tr("Accent color") to listOf(tr("Amber"), tr("Blue"), tr("Green"), tr("Teal"), tr("Purple"), tr("Pink"), tr("Custom"))))
            card(tr("Theme"), tr("Theme"), choices = mapOf(tr("Theme") to listOf(tr("Dark"), tr("Light"), tr("System"))))
            card(tr("Avatar shape"), tr("Avatar shape"), choices = mapOf(tr("Avatar shape") to listOf(tr("Squircle"), tr("Circle"))))
            card(tr("Chats"), tr("Show chat preview in session list"))
            card(tr("Moving background"), tr("Moving background"))
            card(tr("Tabs"), tr("Edit Tabs"))
            card(tr("App language"), tr("Language"))
        }
        with(NOTIFICATIONS) {
            card(tr("This phone"), tr("Notifications"))
            card(tr("Background delivery"), tr("Instant background delivery"), tr("Battery optimization"))
            card(tr("Turn progress"), tr("Turn progress notification"))
            cards(tr("Push transport"), tr("UnifiedPush distributors"), tr("Lock-screen privacy"), tr("App icon badge"),
                tr("Notification types"), tr("End-to-end encryption"), tr("Paired gateways"), tr("Advanced · Push relay"), tr("Android Notification Channels"))
        }
        with(PERMISSIONS) {
            card(
                tr("On this phone"),
                tr("On this phone"),
                tr("Camera"), tr("Microphone"), tr("Notifications"), tr("Location"), tr("Location all the time"),
                tr("Contacts"), tr("Calendar"), tr("Health data"),
                // Hidden words: "adb" should find the page where a permission only a computer can turn on shows its command.
                choices = mapOf(tr("On this phone") to listOf("adb")),
            )
            card(
                tr("Special access"),
                tr("Show over other apps"), tr("Calls from Hermes"), tr("Alarms and reminders"),
                tr("Read notifications"), tr("Change Do Not Disturb"), tr("Install updates"), tr("Run in the background"),
            )
        }
        APP_LANGUAGE.card(tr("App Language"), tr("System Default"))
        with(UPDATES) {
            cards(tr("What's new"), tr("App version"), tr("Release channel"))
            card(tr("Automatic updates"), tr("Auto-update"), tr("Only update on Wi-Fi"))
        }
        with(CONNECTION) {
            card(tr("Sign-in"), tr("Use biometrics"))
            card(tr("Connection"), tr("Server"), tr("Status"), tr("Reconnect"))
            card(tr("Pair a Computer"))
            card(tr("Cloudflare Access"), tr("Cloudflare Client ID"), tr("Cloudflare Client Secret"))
            card(tr("Extra headers"), tr("Add headers"), tr("Edit headers"))
        }
        with(SAVED_DASHBOARDS) {
            card(tr("Saved Dashboards"), tr("Add Dashboard"))
            card(tr("Combine Dashboards"))
        }
        with(HELP_PRIVACY) {
            card(tr("Hermes Conduit"), tr("Active profile"), tr("Version"))
            card(tr("Data handling"), tr("Delete Saved Chats"))
            card(tr("Links"), tr("Privacy policy"), tr("Support"), "GitHub")
            card(tr("Open source"), tr("License notices"), tr("Hermes Conduit for iOS"))
            card(tr("Disclaimer"))
        }
        CONDUIT_DESKTOP.cards(tr("Conduit for desktop"), tr("Pair a Computer"))
        DIAGNOSTICS.card(tr("Diagnostics"))
    }

    fun profileFieldResults(pageTitles: Map<SettingsDestination, String>, schema: ProfileConfigSchema): List<SettingsSearchResult> =
        ProfileSettingsPage.entries.flatMap { page ->
            val dest = when (page) {
                ProfileSettingsPage.CHAT -> CHAT
                ProfileSettingsPage.MODEL -> MODEL
                ProfileSettingsPage.MEMORY -> MEMORY
                ProfileSettingsPage.WORKSPACE -> WORKSPACE_SAFETY
                ProfileSettingsPage.ADVANCED -> ADVANCED
            }
            val title = pageTitles[dest] ?: return@flatMap emptyList()
            val extras = if (page == ProfileSettingsPage.CHAT) mapOf("display.personality" to ProfileSettings.builtInPersonalities) else emptyMap()
            val sections = listOfNotNull(page.fields.takeIf { it.isNotEmpty() }?.let { SettingsFieldCard(page.fieldsHeader, it, extras) }) +
                page.sections.map { SettingsFieldCard(it.title, it.fields) }
            SettingsSearchEngine.fieldResults(dest, title, sections, schema, ::tr)
        }

    fun buildResults(
        homeGroups: List<SettingsHomeGroup>,
        schema: ProfileConfigSchema,
        excludedCards: Set<Pair<SettingsDestination, String>> = emptySet(),
        excludedRows: Set<Pair<SettingsDestination, String>> = emptySet(),
    ): List<SettingsSearchResult> {
        val pageTitles = LinkedHashMap<SettingsDestination, String>()
        val homeResults = homeGroups.flatMap { group ->
            group.rows.filter { it.enabled }.map { row ->
                row.destination?.let { pageTitles.putIfAbsent(it, row.title) }
                SettingsSearchResult("home:${row.id}", row.title, listOf(group.title), row.destination, row.id, row.anchors, listOf(row.subtitle))
            }
        }
        return homeResults +
            SettingsSearchEngine.cardResults(cards(), pageTitles, pageFallbacks(), excludedCards, excludedRows) +
            profileFieldResults(pageTitles, schema)
    }
}

# Conduit for Android — Architecture

Conduit is a native Kotlin Android client (single-module app in `app/`, package `app.conduit.android`) for a Hermes Agent host. This repo
holds the phone app, the Node push relay in `relay/`, and tools in `tools/`. The Hermes dashboard and its `conduit_push` plugin run on the
host and are **not** in this repo; the app reaches them over the dashboard connection below. Paths are repo-relative.

See [`docs/FEATURES.md`](FEATURES.md) for user-facing features, [`docs/DEVELOPMENT.md`](DEVELOPMENT.md) for
build and tooling, and [`relay/README.md`](../relay/README.md) for the push relay runbook.

## Package map

| Package | Responsibility | Key files / classes |
|---|---|---|
| app entry (`app.conduit.android`) | Process wiring; single-activity Compose host | `ConduitApp.kt`, `MainActivity.kt` |
| `data/` | Dashboard client, chat state, stores, feature APIs | `Connection.kt`, `ChatReducer.kt`, `ChatCache.kt`, `LocalChatNoteStore.kt`, `DiagLog.kt`, `DashboardRegistry.kt`, `CredentialStore.kt`, `AppLock.kt` |
| `proto/` | Hermes wire JSON → models (parsers; `Parse.kt` imports `data.*`) | `Parse.kt`, `StreamEvent.kt`, `Cards.kt`, `Cards*` (`BoardCards.kt`, `ComposedCards.kt`, `DiffCards.kt`, `InfoCards.kt`, `MediaCards.kt`, `ReviewCards.kt`) |
| `net/` | HTTP, WebSocket RPC, sign-in, Cloudflare Access, extra proxy headers | `DashboardHttp.kt`, `RpcSocket.kt`, `DashboardAuth.kt`, `DashboardSignIn.kt`, `NativeOAuth.kt`, `CloudflareAccess.kt`, `CloudflareEdge.kt`, `CustomHeaders.kt` |
| `push/` | Pairing, 3 push transports, notifications, E2E | `PushTransport.kt`, `PushNotifier.kt`, `NotificationE2E.kt`, `RelayClient.kt`, `TokenProof.kt` |
| `voice/` | Classic voice loop, dictation, read-aloud, wake phrase, live transcription | `VoiceMode.kt`, `VoiceConversation.kt`, `HermesLiveTranscription.kt` |
| `voice/live/` | Streaming live-voice provider wires | `GeminiLiveProtocol.kt`, `QwenLiveProtocol.kt`, `GrokLiveProtocol.kt`, `LocalLiveProtocol.kt` |
| `assistant/` | Android default digital assistant (`VoiceInteractionService`), unbounded dictation overlay, screen context handoff, recognition proxy | `ConduitVoiceInteractionSession.kt` (also hosts `ConduitVoiceInteractionService` & `ConduitVoiceInteractionSessionService`), `ConduitRecognitionService.kt`, `AssistantActivity.kt`, `AssistantDictationController.kt`, `AssistantTurn.kt`, `AssistantBubble.kt`, `BubbleMicrophoneService.kt`, `AssistantSpeech.kt`, `AssistantSheet.kt`, `LiveTranscriptText.kt`, `AssistantTriggerAnimation.kt`, `AssistantContextStore.kt`, `AssistantPrefs.kt`, `AssistantRole.kt` |
| `calls/` | Hermes calls as Android Telecom calls | `ConduitCallManager.kt`, `ConduitConnectionService.kt`, `IncomingCalls.kt`, `CallPlan.kt` |
| `computer/` | Conduit for desktop: its codes, the sealed sign-in exchange, the one-time offer | `ComputerPairing.kt`, `ComputerMailbox.kt`, `DesktopOffer.kt`, `Bip39Words.kt` |
| `location/` | Sealed location sharing, spots/geofences | `LocationController.kt`, `LocationCrypto.kt`, `SealedHostClient.kt` |
| `health/` | Sealed Health Connect sharing | `HealthController.kt`, `HealthConnectSource.kt`, `HealthSyncEngine.kt`, `HealthSyncJobService.kt` |
| `phone/` | Sealed Calendar & Reminders sync, alarms, status/Focus, contacts, and shortcuts | `PhoneSyncCrypto.kt`, `PhoneSyncModels.kt`, `PhoneSyncEngine.kt`, `PhoneSyncController.kt`, `CalendarContractPhoneSource.kt`, `LocalRemindersPhoneSource.kt`, `AndroidPhoneAlarmSource.kt`, `AndroidPhoneStatusSource.kt`, `PhonePeople.kt`, `AndroidShortcutRunner.kt` |
| `launch/` | Shortcuts, indexed chat shortcuts, App Actions, widget, Quick Settings tiles, screen capture, share sheet, deep links, pending voice launches, sealed shortcut inbox | `AppShortcuts.kt`, `ChatShortcutIndexer.kt`, `ConduitActionActivity.kt`, `CallBotAction.kt`, `LauncherWidget.kt`, `AgentWidgetProvider.kt`, `AgentWidgetJobService.kt`, `AgentWidgetRefresh.kt`, `AgentWidgetChart.kt`, `MiniAppActivity.kt`, `ConduitTileService.kt`, `AskScreenTileService.kt`, `ScreenCaptureActivity.kt`, `ScreenCaptureService.kt`, `ScreenCaptureStride.kt`, `ScreenQuestion.kt`, `PendingVoiceLaunch.kt`, `ShortcutSender.kt`, `ShortcutSendRuntime.kt`, `ShareIntentReader.kt`, `ConduitBotLink.kt`, `ConduitSessionLink.kt`, `WidgetLaunchLink.kt`, `ShortcutInbox.kt`, `ShortcutInboxController.kt`, `LogToHermesReceiver.kt` |
| `update/` | GitHub Releases self-update | `AppUpdateController.kt`, `GitHubReleaseClient.kt`, `ApkInstaller.kt`, `UpdateCache.kt`, `UpdateNotifier.kt` |
| `ui/` | Compose screens, ViewModels, navigation (incl. `ConduitTheme`, `LockScreen`) | `AppNav.kt`, `ConduitTheme.kt`, `LockScreen.kt`, `ChatScreen.kt`, `ChatViewModel.kt`, `BotScreenView.kt`, `WebRender.kt`, `MarkdownContent.kt` |
| `ui/cards/` | Rich-card views (`conduit_show` output) | `CardFrame.kt`, `ComposedCard.kt`, `MapCard.kt`, `DiffCard.kt` |
| `ui/orbs/` | Procedural dotted working-state orbs (`thinking-orbs` port) | `OrbCore.kt`, `OrbModes.kt`, `ThinkingOrb.kt`, `ConduitOrb.kt` |
| `ui/render/` | Markdown parsing (parser/splitter Java-only; inline/highlighter use Compose types) | `MarkdownDocumentParser.kt`, `MarkdownSplitter.kt`, `InlineMarkdownParser.kt`, `CodeHighlighter.kt` |
| `ui/theme/` | Colors, surfaces, appearance settings | `ConduitColors.kt`, `Appearance.kt` (`AppearanceSettings`) |
| `ui/work/` | BotWork beside pane inside chat | `BotWorkPanel.kt`, `BotWorkBesidePane.kt`, `BotWorkQuestionCards.kt` |
| `relay/` | Node push relay (FCM fork; 16 ESM modules) | `relay/src/server.mjs` + 15 modules (see "Relay modules" below) |
| `tools/` | CI-parity checks, fixtures, pairing helper | `tools/check.sh`, `tools/capture-fixtures.mjs`, `tools/conduit-pair` |

## App entry and lifecycle

- **App entry** (`ConduitApp.kt`, `MainActivity.kt`, both in `app.conduit.android`). `ConduitApp` (`Application`) is the process wiring
  point. In `onCreate` it installs the redacted crash handler (`DiagLog.installCrashHandler`), then runs `AppLanguageController.init`, loads `AppearanceSettings`, publishes launcher shortcuts
  (`AppShortcuts.publish`), refreshes the launcher widget, and wires the debounced `ChatShortcutIndexer` (fed by
  `SessionsViewModel`, `BotsViewModel`, `connection.onBotRosterLoaded`, cleared on `onSignedOut`, `onDashboardChanged`, and biometric-locked sign-ins). It builds **one shared OkHttp client** for both REST and WebSockets
  (`pingInterval(25, TimeUnit.SECONDS)` for WebSocket pings, `readTimeout(0)` so a slow pong never drops the socket, and
  `CloudflareAccessInterceptor` and then `CustomHeadersInterceptor` attached; see "Dashboard transport" below). On that client it owns **one `Connection`**
  (`data/Connection.kt`, running on an application `CoroutineScope(SupervisorJob() + Dispatchers.Default)` and exposed to UI through
  `ui/ConduitConnection.kt`'s `ConnectionAdapter`), the encrypted stores (`EncryptedCredentialStore` behind `CredentialStore`,
  `DashboardRegistry` over `EncryptedRegistryStorage`, `CustomHeaderStore` over a second file of it, and `EncryptedPushStore` for push state), and the `AppLock` biometric gate
  state. It also wires the feature subsystems screens call: `ChatCache` (offline chat copy in `filesDir`, with `LocalChatNoteStore` scoped alongside it), `BotPictureStore`,
  `WorkspaceTextCache`, `BotWorkDiskCache`/`BotWorkStore`, `NeedsYouStore`, push (`PushService`, `PushNotifier`,
  `DirectHostPushWatcher`, `DirectWebSocketBridge`, `ChatOnScreenSync`), voice (`VoicePrefs`, `VoiceBackend` over
  `data/HermesVoiceApi.kt`, per-provider live token clients, `WakeController`, `ReadAloudController`), default-assistant state
  (`AssistantContextStore`, cleared on sign-out and dashboard switch, and device-local `AssistantPrefs`, whose profile pointer
  resets with the dashboard), sealed sharing
  (`LocationController`, `HealthController`, `PhoneSyncController`), the Log to Hermes sealed inbox (`ShortcutInboxController`, drained on connect
  and when the plugin reports `shortcut-inbox`, with `DashboardRegistry.onDashboardRemoved` forgetting a removed
  dashboard's inbox), and the updater (`AppUpdateController`). The manifest registers the exported
  `launch.LogToHermesReceiver` for `app.conduit.android.action.LOG_TO_HERMES`; it verifies the per-install broadcast token
  (on by default), marks caller-supplied `source` as unverified (pairing Android 14+'s `sentFromPackage` when available),
  enqueues with `goAsync()` and returns a fixed result enum immediately, triggers background drain on `appScope`, and never
  opens UI or a chat.
- **`MainActivity`** (`singleTop` in `AndroidManifest.xml`) is the single-activity Compose host. It calls `enableEdgeToEdge()`, then
  `setContent { ConduitTheme { … } }`: while `AppLock.locked` is set it shows the biometric **`LockScreen`** (`ui/LockScreen.kt`,
  prompt via `ui/BiometricAuth.kt`; unlock resumes the saved sign-in, sign-out clears it), otherwise it hosts **`AppNav`**
  (`ui/AppNav.kt`) plus `UpdateInstallPermissionDialog`. Intents go through `handleIntent` (on initial create and `onNewIntent`,
  skipping configuration-change recreations and Recents history relaunches and clearing consumed extras/URIs): deep
  links (`conduit://connect…` via `ui/ConnectLink.kt` and the app-wide `ui/ConnectLinkSheet.kt` overlay, `conduit://widget/v1/…` including
  `conduit://widget/v1/call?profile=…`, `conduit://new`, `conduit://session/<id>?profile=…`,
  `conduit://bot/<profile>`, with parsers and buses in `launch/`), Call a Bot intents (`app.conduit.android.action.CALL_BOT`
  with `extra_profile`, or `actions.intent.CREATE_CALL`; `CallBotAction`/`CallBotBus`), share-sheet intents
  (`launch/ShareIntentReader.kt` copies the files into a composer draft at once while the sender's read permission lasts),
  push-notification taps (`PushTapBus`, including answered-call extras that open the chat's voice), and answered-call notification
  dismissal. `AppNav` routes (patterns in `ui/AppNav.kt` and
  `ui/ChatStoredRoute.kt`): `signin`, `sessions`, `projects`, `pulse?settings={settings}`, `inbox`, `inbox/scheduled`,
  `inbox/reports?…`, `inbox/report?…`, `inbox/feed/new?…` and `inbox/feed/settings?…` (`ui/FeedsNav.kt`), `chat/new`,
  `chat/{stored}?profile={profile}`, `project-chat?cwd={cwd}&profile={profile}`, `workspace?path={path}&profile={profile}`,
  `artifacts?sessions={sessions}&folder={folder}&profile={profile}`, `bot-editor/{profile}`,
  `bot-work-settings/{profile}?name={name}`, `bot-work-watch-model/{profile}`, `bot-screen/{profile}`, `groups?room={room}`.
  Cold start lands on `sessions` when a sign-in is saved, else `signin`. `MainActivity` also declares the
  `android.app.shortcuts` metadata pointing at `res/xml/shortcuts.xml` (the `CREATE_MESSAGE` App Action).
  `launch/ConduitActionActivity.kt` is the exported `SEND_TO_HERMES` action host: it parses and sanitizes
  extras (`SendToHermesAction`), requires App Lock unlock when set, shows a confirmation screen with the
  verified (or explicitly unverified) target and full scrollable message with character count, then runs
  `ShortcutSender` in `ConduitActionViewModel` (so configuration changes during send do not duplicate the
  prompt; `launch/ShortcutSender.kt` also holds the models and `ShortcutChatStore` persisting named chat
  targets in `filesDir/shortcut-chats.json`) against the production `ShortcutSendBackend` in
  `launch/ShortcutSendRuntime.kt` (bound to `ConduitApp`/`Connection`) and returns the outcome in result extras.

## Packages

- **`data/`**. App logic and state, no UI: `Connection` is the dashboard client facade (WebSocket RPC plus plugin REST, reconnect,
  profiles, sessions, prompts, approvals; cold-launch `resumeSaved` dials immediately when a network path is usable, and session/catalog
  reads run chat and cron pages plus `SessionsViewModel` metadata calls in parallel, the chats showing without waiting for the metadata; `Connection.sessions` walks up to 25 pages of 200 chats and keeps
  that walk, so a change event reads the newest page alone while the host's total and the chats changed here say the rest still stands); `ChatReducer` (`data/ChatReducer.kt`) is the pure chat state machine; `ChatCache`
  (`data/ChatCache.kt`) is the offline copy of the chat list, opened chats, and normalized per-dashboard `bots.json` roster; `LocalChatNoteStore` (`data/LocalChatNoteStore.kt`)
  keeps device-local chat notes (Hermes in-chat notices) per dashboard in the same cache root; `CredentialVault` (`data/CredentialVault.kt`)
  is Settings > Passwords & logins over `vault.*`, each call pinned to its page's dashboard and profile, with typed secrets only in the
  form's view state and the last metadata list in `KeptVaults` in the same cache root; `SessionSource` names the app a chat
  came from, and `HiddenChatSources` keeps the ones the list leaves out per dashboard and profile, in step with the profile's
  `conduit-prefs` on the host through `BotOrderSync`; `DiagLog` (`data/DiagLog.kt`) keeps the
  in-memory 500-entry allow-listed diagnostics ring, per-chat host-turn read-outs (`hostRunning`, `lastHostEventAt`), redactor, and
  crash persistence across restarts (`filesDir/diagnostics/last-crash.log`); `CredentialStore`/`DashboardRegistry`
  keep encrypted saved sign-ins for multiple dashboards; `AppLock` (`data/AppLock.kt`) is the one-unlock-per-launch biometric gate a saved sign-in
  can require. Feature APIs/stores sit beside `Connection` and are reached through it or through `ConduitApp` wiring: Kanban
  (`KanbanApi`, `KanbanBoardAdmin`, `KanbanComposer`), Cron (`CronApi`, `CronBlueprint`, `CronPins`), Pulse (`PulseApi`), Groups/rooms
  + files + invites (`GroupsApi`, `RoomFiles`, `RoomInvites`), Artifacts (`ArtifactsApi`), Workspace files (`WorkspaceFiles`, `WorkspaceUpload`, `WorkspaceDocument`,
  `WorkspacePaths`, `WorkspaceTextCache`), BotWork (`BotWorkApi`, `BotWorkStore`, `BotWorkDiskCache`), SkillHub (`SkillHub.kt`),
  Connectors (`Connectors.kt`), hosted apps (`HostedApps.kt`: `HostedAppsApi` over the `connectors.*` JSON-RPCs, bound to the dashboard it was
  made for; `ui/HostedAppsViewModel.kt` runs a sign-in and gives up one left unfinished; `ui/HostedAppLogo.kt` loads logos with a client of
  its own that carries no sign-in), Capabilities/plugins (`Capabilities.kt`, `NotifierPluginCapabilities`), Profile/model config
  (`ProfileConfigApi`, `ModelDefaults`, `ModelExtras`, `ProviderSettingsApi`), indexed Settings search and landing state
  (`data/SettingsSearch.kt`: `SettingsDestination`, `SettingsSearchIndex`, `SettingsSearchEngine`, `SettingsLandingController`),
  `NeedsYou` (`NeedsYou.kt`: `NeedsYouApi`/`NeedsYouStore` over
  `GET /api/plugins/conduit_push/waiting`), scheduled-job Inbox (`HermesInbox.kt` pure state machine/decoders and app-scoped
  `HermesInboxStore.kt` over profile-scoped `inbox.list` / `inbox.read` JSON-RPCs plus `gateway.ready` `change_events` and
  `sessions.changed` coalescing), Inbox feeds (`Feeds.kt` models without sender tokens, list rules and `FeedsApi` over
  `/api/plugins/conduit_push/feeds`; app-scoped `FeedsStore.kt` reads every profile's feeds, binds each request to the
  dashboard it was opened on, and broadcasts read marks; `FeedIcons.kt` suggests each feed's icon and keeps chosen ones on the phone; `FeedDots.kt` keeps the two local choices for older plugins.
  On fresh listings the store carries a local critical-only choice to a feed still on `all`, once per dashboard
  session, retaining failed choices for the next session. The host's `dot_unread` counts toward the Inbox dot
  independently of the mailbox count. Only `by: "hermes"` identifies a report filed by Hermes),
  chat categories (`ChatCategories.kt` is the synced value, its merge and the Chats list's split; app-scoped `ChatCategoriesStore.kt` keeps a copy per
  dashboard and the copy last agreed on per profile, and merges over `/api/plugins/conduit_push/conduit-prefs`),
  Let Hermes change settings (`AgentSettings.kt` model and per-request decision; app-scoped, main-thread `AgentSettingsSync.kt` exchanges the
  list, answers and requests in one `PUT /api/plugins/conduit_push/conduit-settings` and holds what waits for the user or can be undone.
  The list itself is `voice/VoiceAgentSettings.kt`: to offer another setting, add an entry that writes through the setter its page uses, small
  only if a wrong value costs nothing. `ui/AgentSettingsUi.kt` draws the banners, review sheet and choice), plus `HermesVoiceApi` (`VoiceBackend`), `SpeechServerApi`, and `HermesCallsApi`.
- **`proto/`**. Wire-to-model parsers: `Parse` (`proto/Parse.kt`) turns dashboard JSON into session/message/bot/project models,
  `StreamEvent` (`proto/StreamEvent.kt`) is the parsed gateway event stream, and `Cards` (`proto/Cards.kt`, with `BoardCards.kt`,
  `ComposedCards.kt`, `DiffCards.kt`, `InfoCards.kt`, `MediaCards.kt`, `ReviewCards.kt`) normalizes `conduit_show` rich cards
  (`RichCard`) before drawing. `ToolSearchBridge` gives a resumed `tool_call` row the name and arguments of the tool it ran.
  Parsers are **not standalone**: `Parse.kt` imports `data.*` helpers (`tr`/`trf` localization,
  `AttachmentText`, `SessionAuthority`, `SplitPrompt`), so parsing depends on `data` localization/helpers.
- **`net/`**. Transport and sign-in: `DashboardHttp` (`net/DashboardHttp.kt`, dashboard REST + signed sockets), `RpcSocket`
  (`net/RpcSocket.kt`, JSON-RPC 2.0 over WebSocket), `DashboardAuth` (`net/DashboardAuth.kt`: `AuthMode`, provider discovery,
  ws-tickets), `DashboardSignIn` (`net/DashboardSignIn.kt`: `DashboardSignInDecision`), `NativeOAuth` (`net/NativeOAuth.kt`: native
  PKCE loopback, `NativeOAuthFlow`), `CloudflareAccess`/`CloudflareEdge` (`net/CloudflareAccess.kt`, `net/CloudflareEdge.kt`:
  Access service token, interactive edge cookie), `LegacyBrowserPolicy` (`net/LegacyBrowserPolicy.kt`: navigation boundary
  policy, sign-in path redirect detection, legacy session cookie sanitizer, passkey detector script).
- **`push/`**. Pairing, transport resolution, notification drawing, E2E envelopes (`NotificationE2E`, sealed `conduit_e2e`). All
  transports converge on `PushNotifier.handle` (`push/PushNotifier.kt`); entry points are `ConduitMessagingService` (FCM),
  `UnifiedPushReceiver`/`UnifiedPushRaiseService`/`UnifiedPushConnector` (UnifiedPush), and the Direct pieces
  (`DirectHostPushWatcher`, `DirectNotificationService`, `DirectPushJobService`, `DirectBootReceiver`), plus background
  outbox delivery (`OutboxDrainJobService`, `OutboxRetryReceiver`). See "Push transports" below
  and [`relay/README.md`](../relay/README.md) for the relay side.
- **`voice/`** + **`voice/live/`**. Classic turn-based loop, dictation, read-aloud, wake phrase; `VoiceMode` (`voice/VoiceMode.kt`)
  names Classic, Gemini Live, Qwen Live, GPT-Live, Grok Live, Local Live. Gemini/Qwen/Grok share one Gemini-shaped session via per-provider
  wire adapters in `voice/live/*Protocol.kt` (`DirectLiveProvider` covers those three); GPT-Live and Local Live have sessions of their own and are
  not `DirectLiveProvider`s. See "Voice providers" below.
- **`calls/`**. Hermes calls as real Android calls, incoming only: `ConduitCallManager` registers a self-managed `PhoneAccount` named
  "Hermes", `ConduitConnectionService` is the Telecom `ConnectionService` (its `onCreateOutgoingConnection` returns `null`),
  `IncomingCalls` draws the full-screen ringing notification (and rings as a notification when Telecom refuses), `CallPlan` is the
  pure ring/missed/busy/notify rule. See "Voice providers and calls" below.
- **`computer/`**. Sign-ins handed to and from Conduit for desktop. `ComputerPairing` holds what both apps must agree on (the desktop's
  `src/main/pairCrypto.ts`): X25519, HKDF-SHA256 and AES-256-GCM with the inbox in the associated data, and the four BIP39 words.
  `ComputerMailbox` speaks to the rooms mailbox the code names, not to the dashboard: Pair a Computer leaves one sealed envelope in the
  computer's inbox; Sign In from Your Computer makes an inbox of its own, signs each request to it (Ed25519), long-polls for the answer
  and deletes it. `ComputerLinkBus` carries a code from `MainActivity` or a scanner to its screen; the received dashboards sign in on the
  `signin` route, each with a `SignInViewModel` of its own.
- **`location/`**. Phone-to-Hermes location sharing: `LocationController`/`LocationSyncEngine` own settings and sync,
  `LocationFixProvider` reads fixes, `GeofenceSpotMonitor` watches saved spots (`PulseSpotWatcher` drives Pulse "Walking past"), and
  `LocationCrypto` (`SealingScheme`: X25519 + HKDF-SHA256 + ChaCha20-Poly1305) with `SealedHostClient` seals every batch to the bound
  dashboard/profile (`SharingStorage`).
- **`health/`**. Health Connect sharing on the same sealed machinery: `HealthConnectSource` reads Health Connect records,
  `HealthSyncEngine` batches chosen categories, `HealthController` drives settings/sync, and `HealthSyncJobService` runs a
  periodic `JobScheduler` pass (~15 min, 5 min flex) when signed in, unlocked, and Health Connect background access
  (`READ_HEALTH_DATA_IN_BACKGROUND`) plus all selected category read permissions are granted. Each pass pins its HTTP
  client (with a 30 s cancellable call timeout) and checkpoints to the bound dashboard/profile and aborts if the destination
  changes mid-pass. Sync also runs when Health settings asks and at app open (15-minute floor, `HealthController.MIN_GAP_MS`).
- **`phone/`**. Sealed Calendar, Reminders, and phone-services sync (`/api/plugins/conduit_push/phone/{status,key,ingest,exchange,wipe}`):
  `PhoneSyncCrypto` (`PhoneCrypto.scheme`) builds on `SealingScheme` with `conduit-phone-v1` labels and three HKDF-SHA256 keys
  (`ingest`, `exchangeRequest`, `exchangeAnswer`); `CalendarContractPhoneSource` reads/mutates Android `CalendarContract` calendars
  and recurring instances (UTC midnight all-day math, `this`/`future` span handling) and delegates reminders to
  `LocalRemindersPhoneSource` (encrypted local JSON store); four modular Android providers extend the same sync channel:
  `AndroidPhoneAlarmSource` + `ConduitAlarmReceiver` (delegating timers to Android's system Clock app via foreground-guarded
  `AlarmClock.ACTION_SET_TIMER` / `ACTION_SHOW_TIMERS` with `com.android.alarm.permission.SET_ALARM`, and scheduling Conduit-owned alarms
  via `AlarmManager.setAlarmClock` with reboot/timezone restoration in `DirectBootReceiver`),
  `AndroidPhoneStatusSource` + `PhoneFocusStore` + `FocusStateReceiver` (live DND, manual Focus, `IncomingCalls` call holding,
  and token-gated `SET_FOCUS` broadcast), `PhonePeopleStore` + `AndroidContactsPhoneSource` (`PickContact` + `ContactsContract.applyBatch`),
  and `AndroidShortcutRunner` (foreground-guarded allowlisted URI/intent runner with `conduit://shortcut-result/*` callback handling in
  `MainActivity`). `PhoneSyncEngine` performs incremental hash diffing, 5,000-item / 3 MB chunked uploads, idempotent receipt tracking,
  auto-add + Undo, change-failure reporting, and Pulse proposal pre-approval (`approveFromCard`); `PhoneSyncController` binds sync lifecycle, `phone.changes` push
  wakes, debounced `ContentObserver`, DND receiver, dashboard removal cleanup, and offline wipe retries. `ui/PhoneSettingsScreen.kt`
  and `ui/PhoneChangeOverlay.kt` render Settings > Calendar & phone and the app-wide confirmation/Undo/error overlay.
- **`launch/`**. Entry points outside the app chrome: `AppShortcuts` (New Chat, Talk, and the long-lived indexed chat shortcuts
  published through `ShortcutManagerCompat` with the `actions.intent.GET_THING` capability from `res/xml/shortcuts.xml`),
  `ChatShortcutIndexer.kt` (`ChatIndex` for deterministic `chat_<sha256>` ids, labels/routes, reserved bot slots, biometric-lock gating, preview-free, and `ChatShortcutIndexer`
  for the 2-second debounce and stale/sign-out/lock clearing), `ConduitActionActivity` +
  `SendToHermesAction` + `ShortcutSender`/`ShortcutSendRuntime` (the Send to Hermes App Action and external
  `SEND_TO_HERMES` action, confirmation-gated and App-Lock-aware; `ShortcutChatStore` persists up to 40 named-chat
  pointers in `filesDir/shortcut-chats.json`), `CallBotAction` (Call a Bot parsing, unique bot resolution, read-only `prepare`
  before `ui/CallBotConfirmDialog`, and post-confirmation profile switch for `conduit://widget/v1/call?profile=…`,
  `CALL_BOT`/`CREATE_CALL` intents and `res/xml/shortcuts.xml`; queued through `CallBotBus` with the same 30-second
  `PendingVoiceLaunch` TTL), `LauncherWidget` (`AppWidgetProvider` over `RemoteViews`), `ConduitTileService`
  (one-shot Quick Settings tile opening New Chat), `PendingVoiceLaunch` (the one-slot, 30-second-expiring pending voice mailbox with
  profile/dashboard ids, backing `VoiceLaunch`), `ShareIntentReader` (share-sheet files copied into a composer draft), deep-link
  parsers/buses (`ConduitBotLink` = `conduit://bot/<profile>`, `ConduitSessionLink` = `conduit://session/<id>?profile=…`,
  `WidgetLaunchLink` = `conduit://widget/v1/<action>…`, `VoiceSettingsLinkBus` = `conduit://settings/voice`, only from a chat, plus `conduit://new` and `conduit://connect…` handled in `MainActivity`),
  and the Log to Hermes inbox (`ShortcutInbox.kt`: `ShortcutInboxStorage`, `ShortcutBroadcastAuth`, `ShortcutEvent`, the
  OTP/magic-link filter, `ShortcutInboxCrypto` over `SealingScheme`, the encrypted queue and key store,
  `ShortcutInboxLocalState`, `ShortcutInboxGate`, `ShortcutInboxSender`, `ShortcutInboxBrowser`;
  `ShortcutInboxController.kt` for lifecycle/error mapping; `LogToHermesReceiver.kt` for the broadcast action),
  `ThingLookupBus` (`LaunchRequests.kt`) for the `GET_THING` `thingName` fallback when Assistant launches without a shortcut URI,
  and `ScreenQuestion.kt` (`ScreenQuestionPolicy`, `ScreenQuestionStore`, `PendingScreenshot`, `ScreenQuestionRequest`,
  `ParkedScreenQuestion`, owned by `ConduitApp.screenQuestions`, paired with lossless `AttachmentStaging.stageScreenshot`,
  `ScreenCaptureStride.kt`, single-frame `mediaProjection` foreground `ScreenCaptureService.kt`, transparent exported
  `ScreenCaptureActivity.kt` with `AskScreenIntent` security guards, `AskScreenTileService.kt`,
  `ui/ScreenQuestionViews.kt`, `ui/ScreenQuestionSettingsScreen.kt`, composer/voice pending-screenshot bridging, and
  live-voice `ask_thread` instructions).
- **`update/`**. Self-update from GitHub Releases: `AppUpdateController` coordinates checks (Stable/Pre-release channels), cached APK
  downloads (`UpdateCache`, `UpdateNotifier`), Data Saver/Wi-Fi-only constraints; `GitHubReleaseClient` fetches over an HTTPS-only
  host allowlist, honors ETags, and verifies SHA-256 before `ApkInstaller` runs. `ConduitApp` only triggers `onAppOpened()` and allows
  automatic install prompts (`canPromptForUpdates()`) while `MainActivity` is open and unlocked without `AssistantActivity` overlaid.
- **`ui/`**. Compose UI: `AppNav` (navigation host, routes above; calls `resolveWidgetLaunch` in `ui/WidgetLaunchRouting.kt` to
  switch a widget/shortcut link's saved dashboard and profile, including profile-scoped Talk links that match iOS's profile
  parameter on the voice intent, respecting saved credentials and the biometric lock), screens
  (`ChatScreen`, `BotsScreen`, `ProjectsScreen`, `SessionsScreen`, `PulseScreen`, `InboxScreen`, `FeedsMailbox`, `FeedReportsScreen`, `FeedReportScreen`, `FeedSettingsScreen`, `TasksScreen`, `WorkspaceScreen`,
  `PlacesScreen` (previews scoped to the current dashboard and profile in `SessionsViewModel`),
  `PagesScreen`, `ArtifactsScreen`, `ShortcutInboxScreen`, `SettingsHome` + `SettingsSearchIndex` + `SettingsLanding` for six-group Settings home
  and jump-to-section search landing, settings, sign-in, pairing), ViewModels (`ChatViewModel`, `BotsViewModel`,
  `SignInViewModel`, `WorkspaceEditsViewModel` for the Folder screen's drafts and changes, …), `MarkdownContent`, `LockScreen`, and `ConduitTheme` (`ConduitTheme` lives **directly in `ui/`** at
  `ui/ConduitTheme.kt`, not in `ui/theme/`).
- **`ui/cards/`**. Views for `proto` rich cards, dispatched by the exhaustive `when` over `RichCard` in `CardFrame.kt` (that `when`
  in `RichCardView` is the source of truth for kinds): board, callout, composed, contact, diff, info, map/place/places, media, review,
  status, and the rest.
- **`ui/render/`**. Markdown parsing for native Compose rendering: `MarkdownDocumentParser` (blocks) and `MarkdownSplitter` are
  Java-only (`java.util.Locale`, no Compose types), while `InlineMarkdownParser` and `CodeHighlighter` import
  `androidx.compose.ui.*` types (`Color`, `AnnotatedString`, `SpanStyle`). Only the parser/splitter are free of Compose types;
  `MarkdownContent.kt` (in `ui/`) assembles the blocks and hands math/diagram segments to the bundled WebView renderers.
  `LongText` holds the page sizes of long code, thoughts, tool results and tables, and splits code into one `Text` per 100 lines:
  laying out a single coloured `Text` takes time that grows with the square of its length.
- **`ui/theme/`**. Visual tokens/appearance: `ConduitColors` (dark default, light values), `AppearanceSettings` (persisted
  theme/accent/moving-background, loaded in `ConduitApp.onCreate` immediately after `AppLanguageController.init`, which runs first;
  `ConduitTheme` also keeps its system increased-contrast state current),
  surfaces/chrome/backdrop/badge/motion helpers. `ConduitTheme` itself lives in `ui/` (above).
- **`ui/work/`**. Bot-work beside pane inside chat: `BotWorkPanel`, `BotWorkBesidePane`, `BotWorkChatChrome`, question cards
  (`BotWorkQuestionCards.kt`), backed by `data/BotWorkStore` and its on-disk cache (`data/BotWorkDiskCache.kt`,
  `filesDir/bot-work-cache`).
- **`relay/`** (Node ≥ 22, ESM). Node push relay forked from the upstream APNs notifier and retargeted to Android FCM/UnifiedPush;
  see [`relay/README.md`](../relay/README.md) for registration, pairing, env, and runbooks, and "Relay modules" below for the full
  `relay/src/` inventory. Tests are `node --test` in `relay/test/`.
- **`tools/`**. `tools/check.sh` runs the CI gates (see `./tools/check.sh --help` for subsets); `tools/ci/check_repo.py` and
  `tools/l10n/` hold the Python checks; `tools/capture-fixtures.mjs` records redacted dashboard traffic (see its header; `--plan2`
  writes `fixtures/plan2/`). **Warning:** `tools/conduit-pair` defaults to a personal tailnet URL and a personal username, so
  `--url`/`--user` are effectively mandatory.

## Dashboard transport, auth, and wire parsing

One active dashboard + profile at a time (`Connection` in `data/Connection.kt`; saved sign-ins in `data/DashboardRegistry.kt`).
Combine Dashboards (`data/CombinedDashboards.kt`) keeps up to three more beside it: a `KeptDashboard` each, with its own
`Connection`, `KeptCredentialStore`, `CloudflareAccessCell`, voice backend, `NeedsYouStore` and `BotWorkStore`. Screens read the whole group from
`CombinedDashboards.group`; one opened in place for another dashboard has a `far/{dashboard}/` route (`dashboardComposable` in
`ui/AppNav.kt`) and `LocalFarDashboard` set, which keeps the app-wide stores of the dashboard on screen out of it.

- **Chat over WebSocket JSON-RPC 2.0** (`net/RpcSocket.kt`): the socket URL is `/api/ws?token=…` or `?ticket=…` (built in
  `net/DashboardAuth.kt`). Client requests are `{jsonrpc,id,method,params}`, and `event` notifications arrive on the same socket
  (the first frame is `gateway.ready`, where the app advertises `client.capabilities {server_requests:true}` and reads back authority
  facts such as `session_authority`). **Server requests** (non-`event` method + string id, used for approvals, clarify, and private-input
  prompts `sudo` / `secret` / `vault.unlock_prompt` / `vault.save_login` / `vault.code`) go to `serverRequestHandler` and are answered on
  the same socket (`Connection.onServerRequest` → `Parse.approval`/`Parse.clarify`/`InputPromptActivity.fromServerRequest`, answered via
  `approval.respond`/`clarify.respond`/`clarify.lock` or the request's `{value}` result frame). Private-input cards are live-only (replayed
  from `session.resume`'s `open_requests`, excluded from `ChatCache`, with typed secrets kept only in `InputPromptCard` view state).
  Connect cards are ordinary events, not server requests: `connection.request` opens one and each `connection.update` carries the whole
  operation again (`ConnectionActivity.over` drops older frames by `seq`), answered with `connection.respond`, `connectors.connect
  {reconnect}` or `connectors.operation.wake` through `Connection.answerConnection`. They are live-only too, restored from
  `session.resume`'s `pending_connection`. A chat's goal, loop and heartbeat (`ui/SessionControls.kt`, drawn by `SessionControlDock`)
  are read with `session.control.read` after every resume and `/goal` or `/loop`, replaced by each `session.control.update`, and changed
  with `session.control {action}`. When an action's `dispatch` has the type `send`, its `message` is a turn the client has to submit:
  Hermes marks a resumed goal active but starts nothing itself.
- **Everything else is REST** via `net/DashboardHttp.kt`: core `/api/...` routes, the host plugin's
  `/api/plugins/conduit_push/*` routes through `Connection.dashboardPluginRequest` (its profile parameter adapts to advertised plugin
  capabilities: `?profile=` vs `?conduit_profile=`, omitted for `default`), and signed audio sockets via `Connection.openAudioSocket`
  for Hermes speech and live-voice relays (`/api/audio/transcribe-stream`, `/api/audio/speak-stream`, the speech server's speak
  socket, and Grok/Local Live plugin sockets).
- **Bots' names and pictures.** Every `profiles.list` read goes out on `Connection.botRosters`, so a change one screen hears of reaches all
  of them (`BotsViewModel`, `ChatViewModel`; `ConduitApp` through `onBotRosterLoaded`). `ConduitApp` reads it again when the app comes to
  the front, Bots Home as it shows and with its group chats' 30 s round. After each read `Connection.recheckPictures` asks
  `GET /api/plugins/conduit_push/profiles/avatars` for each picture's revision (`data/BotPictureRevisions.kt`; without that route the
  roster's `ui_meta_revisions`) and sends the roster once more if one moved. `BotPictureStore` keeps the revision beside the bytes and
  downloads a picture again only when the two differ.
- **Where a message was sent from.** `Connection.send` and `sendQueued` first `POST /api/plugins/conduit_push/turn-surface` (chat id,
  SHA-256 of the exact text, `android`, `typed` or `spoken`, and `heard` when Read replies aloud will read the reply) when the plugin
  reports `turn-surface-android` (0.338.0). The send waits at most 600 ms for it, and a send that was refused or never left posts `turn-surface/discard`
  (`data/TurnSurface.kt`). Shortcuts, the widget's refresh and mini apps (`sendPromptResult`) report nothing.
- **Attachments use both.** OkHttp closes a socket asked to send a message over 16 MB, so `ChatViewModel.stageUploads` inlines files up
  to `AttachmentSizeLimit.INLINE_MAXIMUM_MEGABYTES` in `file.attach` and hands larger ones to `Connection.uploadFile`: a multipart
  `POST /api/files/upload-stream` into the profile's `attachments/` folder, then `file.attach` with that `path`. Hermes answers
  `uploaded: true` when it made its own copy (the upload is then deleted) and `false` when it refers to the upload in place.
- **Sign-in** is decided once from `GET /api/auth/providers` (`net/DashboardAuth.kt` discovery + `net/DashboardSignIn.kt` →
  `DashboardSignInDecision`, seven cases: `Password`, `PasswordOrBrowser`, `Browser`, `LegacyBrowser`, `SessionTokenOnly`,
  `InteractiveRequired`, and `NoSignInMethod` when a recognizable Hermes names no usable sign-in method, surfaced as an auth error).
  `AuthMode` (`net/DashboardAuth.kt`) carries it: `Token` (pre-issued, header `X-Hermes-Session-Token`, ws `?token=`; loopback uses
  `mode = null` and scrapes `__HERMES_SESSION_TOKEN__` from `GET /` fresh per connect), `Password` (`POST /auth/password-login`
  cookies → `POST /api/auth/ws-ticket`; `Connection` caches the discovered provider and session cookies in memory for the active
  dashboard credentials so reconnects and side sockets mint tickets in 1 RTT, falling back to login — and re-probing providers if
  refused — on auth rejection while clearing the cache on sign-out, dashboard switch, or credential change), `Bearer` (native PKCE via `net/NativeOAuth.kt` loopback callback,
  `POST /auth/native/token`, refreshed at `/auth/native/refresh`; the bearer then mints the ws-ticket), or `CookieSession`
  (sanitized dashboard-origin cookies harvested by `ui/LegacyBrowserSignInSheet.kt` from an embedded WebView sign-in sheet;
  sent as `Cookie` on REST and used to mint `/api/auth/ws-ticket`, with rotated `Set-Cookie` persisted per dashboard in
  `EncryptedCredentialStore`/`DashboardRegistry`, and `DashboardHttp` treating 401 as session expiry rather than retrying login).
  The embedded sheet loads `<normalizedBaseUrl>/login`, enforces `AuthWebViewNavigationPolicy` (`net/LegacyBrowserPolicy.kt`),
  detects passkey requests via an Android `WebMessageListener` + document-start script (showing a dismissible notice; no credential
  data is read), and clears WebView cookies before launch and on sign-out/removal. `SignInViewModel` lazily resolves the
  `PasswordOrBrowser` browser choice with `DashboardAuth.supportsNativeOAuth()` → Custom Tabs/PKCE or the legacy sheet.
  Behind Cloudflare Access,
  `CloudflareAccessInterceptor` (wired in `ConduitApp`, credentials in `CloudflareAccessHolder`) adds the per-origin service token
  and/or harvested `CF_Authorization` cookie (`net/CloudflareEdge.kt`) to both REST and the socket upgrade. Credentials stay
  encrypted on-device; a saved sign-in may require the biometric lock (`data/AppLock.kt`).
- **Extra headers** for any other reverse proxy live in `CustomHeaderStore` (`net/CustomHeaders.kt`): by exact HTTPS origin, in the
  encrypted file `conduit_headers`, kept on Sign Out and dropped by `DashboardRegistry.onDashboardRemoved` unless another saved dashboard
  has the same origin. The screens open that file off the main thread (`savedExtraHeaders`); a request that comes first opens it
  itself or waits. `CustomHeadersInterceptor` puts them on every request of the shared client to that origin, the socket upgrades
  included, and never replaces a header the request already has. It runs after `CloudflareAccessInterceptor`, so the Access token wins.
  `RelayClient` takes the interceptor off its copy of the client. OkHttp and WebView both keep such headers on a redirect to another
  origin, so `DashboardAuth`, `DashboardHttp` and `RpcSocket` follow redirects only within the origin (`SameOriginRedirectInterceptor`),
  and the sign-in WebViews (`ui/SignInPageHeaders.kt`) send them on the first request only and load a redirect off the origin again
  without them. A native browser sign-in needs `Authorization` for its own bearer: when an extra header takes that name and Hermes offers
  its session token, `SignInViewModel` asks for the token instead. A socket upgrade answered 401 or 403 fails with
  `SocketSignInRefusedException`, which the token form shows as a refused token, naming the proxy too when it takes `Authorization`.
  A 401 or 403 while looking the dashboard up (`/api/status`, `/api/auth/providers`) is `AuthError.AccessDenied`, not a wrong password:
  no sign-in was sent, so something in front of Hermes refused it. The reconnect loop keeps trying on it.
- **TLS trust** is Android's alone, for OkHttp, the socket and the WebViews: `res/xml/network_security_config.xml` lists the system's
  certificates and the ones the user installed, and permits cleartext. No code accepts a certificate Android refuses.
  `readServerCertificate` (`data/ServerCertificate.kt`, behind `ui/ServerCertificateScreen.kt`) reads the chain a server presents through a
  trust manager that refuses every one, so its connection ends in the handshake, then runs Android's check on that chain again with the
  server's root as the only trusted certificate to see whether installing it would help.
- **Wire parsing** lives in `proto/` as above: `Parse.kt` (sessions, messages, approvals, clarify, usage), `StreamEvent.kt` (the
  gateway event stream fed to `ChatReducer`), and `Cards*` (rich-card normalization). Because `Parse.kt` imports `data.*`, these
  parsers are coupled to `data` localization/helpers, not standalone.

## Push transports

`push/PushTransport.kt` (`PushTransportResolver`): explicit preferences (`AUTO`/`DIRECT`/`UNIFIED_PUSH`/`FCM`) override; under
**Automatic** the app picks **FCM only when Firebase is available AND a relay URL is configured**, else **UnifiedPush when a
distributor has been chosen**, else **Direct** (so notifications work on day one with no relay URL and no Firebase config). All three
converge on `PushNotifier.handle` (`push/PushNotifier.kt`), where sealed payloads (`conduit_e2e`, `push/NotificationE2E.kt`) are opened.
The transport in between sees routing fields only.

- **FCM relay**: Hermes → `relay/` (`relay/src/server.mjs`, `relay/src/fcm.mjs`) → `ConduitMessagingService`
  (`push/ConduitMessagingService.kt`, a `FirebaseMessagingService`) → `PushNotifier`; registration via `push/RelayClient.kt` /
  `push/TokenProof.kt`. See [`relay/README.md`](../relay/README.md).
- **UnifiedPush**: on-device distributor (ntfy, NextPush, Sunup); the relay POSTs to its endpoint (`relay/src/unifiedpush.mjs`) and
  `push/UnifiedPushReceiver.kt` (with `UnifiedPushRaiseService`, the exported AND_3 service letting distributors bind during Doze,
  and `UnifiedPushConnector` managing the selected
  distributor/endpoint) feeds `PushNotifier`.
- **Direct Connection**: no relay or Google services; `DirectHostPushWatcher` (`push/DirectHostPushWatcher.kt`) polls the signed-in
  dashboard's plugin feeds (foreground loop, `DirectNotificationService` foreground service, `DirectPushJobService` JobScheduler
  sweep, `DirectBootReceiver` re-arming after reboot, `DirectWebSocketBridge` for instant alerts) and hands alerts to `PushNotifier`.
  With the socket connected in the background, full sweeps run every 5 minutes. Regular 20–30 second rings ticks refresh
  expired `GET /calls` status only for previously enabled profiles. Disabled or failed refreshes stop ticks for that profile
  until the next sweep. Status refreshes run independently so a slow response cannot hold up other profiles or the next sweep.
  Rings ticks pause during failure backoff. Direct refreshes unknown capabilities on cold wakes.
  `/waiting` reads `?profile=` even on hosts advertising `dashboard-profiles`, while `/workstreams`
  uses `?conduit_profile=` on those hosts. Both omit the parameter for `default`.
  Inbox feeds are polled last, per profile, only when the plugin reports `feeds`, and on their own every minute
  (`directFeedsPollIntervalMs`) while the full sweep waits 5, for profiles that have had a report: `GET /feeds/reports?limit=1` against a
  persisted per-dashboard, per-profile cursor, then the newest 20 unread (and critical ones past a full page) and the feeds' settings
  only when something new was filed. `DirectPollMemory` keeps the relay and Direct Connection from both announcing a report.
  A `feed.report` tap carries ids (`FeedReportTap`); `ui/FeedTapRouting.kt` resolves the dashboard before the report opens.
  Full sweep summaries (armed, profiles polled, last sweep time, result, and redacted error) report to `DiagLog` for Diagnostics.
- **Encrypted chat outbox (`data/ChatOutbox.kt`, `data/OutboxDrainController.kt`, `push/OutboxDrainJobService.kt`, `push/OutboxRetryReceiver.kt`)**:
  `HeldSends` persists waiting messages synchronously via checked `SharedPreferences.Editor.commit()` in `AndroidOutboxStorage`
  (`SharingStorage("conduit_chat_outbox")`, rolling back in-memory mutations if disk persistence fails — except revocation via
  `clear()`/`clearDashboard()`, which always revokes in memory, cancels scheduling, purges or rewrites any retained unmigrated
  `held-sends.json` plaintext file, falls back to `removeSync` on `clear()`, and records a pending disk purge to replay on
  recovery — recovering failed post-RPC settlement writes without repeating acknowledged RPCs, deferring `rekey()` while either
  session key is actively claimed by a drain or has a `Sending` entry and waking waiting screens via `rekeyWaiters` on destination
  `releaseDrain()`, and migrating legacy plaintext `held-sends.json` once behind an atomic `legacy_migrated` marker — rolling back
  unmigrated legacy entries on commit failure and retrying on I/O read errors — before best-effort deletion) with stable
  `submission_id` values (preserved across all online-to-held fallback paths and retries), `OutboxStatus` (`Pending`, `Sending`,
  `Failed`), crash recovery (`Sending` → `Pending` with `possiblySent = true`), a live-enforced 7-day TTL (enforced on
  read/selection even if disk prune fails), and a 200-entry cap.
  `OutboxDrainController` serializes drains across `SocketState.Open`, `connection.reconnected`, `connection.onSignedIn` (after
  socket ownership commits), `NetworkCallback.onAvailable`, `appLock.locked` unlock transitions, `OutboxDrainJobService`
  (`JobScheduler` job `42108`, persisted across reboot via `DirectBootReceiver`, armed while the active dashboard has `Pending` or
  in-flight `Sending` work, healthy credentials, and App Lock unlocked), and `OutboxRetryReceiver` (persisting `Failed` →
  `Pending`, cancelling the notification, re-arming `JobScheduler`, and kicking `drainNow()` without `goAsync()`).
  Drains fail closed when signed out, defer under App Lock or terminal authentication errors (`BadCredentials` / `SessionExpired`)
  without restarting the rejected sign-in, wake reconnects safely via `Connection.ensureConnecting` (serialized with `signOut()`),
  pin `resume`/`send` RPCs to the committed dashboard socket generation (`Connection.openSocketGeneration`, `RpcSocket.call(...,
  expectedGeneration)`) and explicit entry profile, reconcile `possiblySent` entries by confirmed `submission_id` match via
  `HeldSends.reconcileArrived` (marking ambiguous text-only matches without `submission_id` proof as `Failed` with in-chat
  Retry/Dismiss and off-screen failure notification rather than auto-resending or leaving them stuck `Pending`), skip open chats
  (re-arming when closed), mark `Sending` before send RPCs, and post privacy-aware tagged failure notifications (`outbox:<entryId>`,
  id `54000`, unique Retry URI) via `PushNotifier.postOutboxFailure` (cleared by tag-preserving `clearForChat`/`clearForWorkstream`,
  dashboard switch, and Sign Out).
  `connection.onSignedOut` leaves held entries intact so `switchDashboard()` preserves other dashboards' queues; Sign Out calls
  `HeldSends.clear()`, removing a dashboard calls `HeldSends.clearDashboard(url)`, and replacing saved credentials at the same
  dashboard URL with a different account identity fires `connection.onDashboardCredentialsReplaced` to require durable revocation
  of that dashboard's outbox and failure notifications before committing replacement credentials or exposing the new socket.

Switching the resolved transport (saving a relay URL or a runtime Firebase config, or changing the transport preference) runs
`PushService.reconcileActiveTransport()`: while notifications are on it registers/disarms/retires whatever the new transport
needs, so the UI never claims FCM while Direct is still armed with no relay registration (or the reverse). Clearing a runtime
Firebase config deletes the relay registration and the FCM token *before* the stored config is dropped, then reconciles.
`FirebaseRuntime.ensureInitialized` owns the default Firebase app (the manifest removes `FirebaseInitProvider`): a valid stored
config wins over a baked-in `google-services.json`, clearing it goes back to the baked one, and the app is replaced whenever that
choice changes. `isAvailable()` is a pure predicate that initializes nothing. `ConduitApp` calls
`PushService.reconcileFcmToken()` when the app first comes to the foreground, so a token rotation whose background relay update
failed is re-sent instead of stranding the relay on the old token. Firebase reports a new token through `onNewToken` while the
settings path is still asking for it, so FCM token sends take turns; token-proof challenge pushes go out at FCM `HIGH` priority
(see `relay/src/fcm.mjs`) so Doze cannot defer them past the client's 30-second wait. "Pair all bots" reads the bot roster from
`Connection.profilesForBackground()` (`profiles.list`, then `GET /api/profiles`, then Kanban's
`/api/plugins/kanban/profiles`) with the same HTTP routes as a fallback in `PushService`, and surfaces roster-read failures
instead of silently pairing only the viewed bot.

**Selective auto-dismissal, conversation grouping, and on-screen suppression:** `PushNotifier` suppresses incoming push and Direct Connection alerts
for the active dashboard while the main Conduit app (`MainActivity`) is open and unlocked in the foreground (matching iOS
foreground suppression; incoming calls, phone-sync wakes, test notifications, other dashboards' alerts, and the
`AssistantActivity` overlay over other apps remain unaffected). In the background, `PushNotifier` collapses non-waiting
conversation alerts (`response.ready`, `turn.failed`, `background_task.finished`) into one stable notification ID per
conversation (`NotificationTracker.conversationKeyFor`) using Android's `NotificationCompat.MessagingStyle` to stack up to 8
recent messages (recovered from `NotificationManager.activeNotifications` across process restarts and respecting lock-screen
privacy): each bot's canonical Bot Chat and all of its workstreams share one `bot:<profile>` conversation key and badge key,
standalone chats share one `chat:<profile>:<session>` key (matching session aliases across active entries), and group rooms
share one `room:<roomId>` group conversation key, while actionable waiting alerts stay separate. It stamps every delivered alert (plus `approval-not-sent`,
Pulse quiet-retry, and `IncomingCalls` missed-call notifications) with structured tracking extras (`type`, `dashboardId`,
`profile`, all known session ID aliases, `roomId`, `workRef`/`workRefs`, `conversationKey`, `waitId`, `waitKind`) alongside in-memory `NotificationTracker`
records. Every targeted clear (`clearForChat`, `clearApproval`, `clearClarify`, `clearQuestion`, `clearForWorkstream`,
`clearForRoom`, `clearForPulse`) scopes to the active dashboard and reconciles/hydrates surviving entries from Android's
`NotificationManager.activeNotifications` so notifications posted before process death dismiss accurately across all three
transports. `VisibleChat` tracks the active chat (including canonical Bot Chat aliases and `workRef`), the wide-screen
`BotWorkBesidePane` (suppressing only non-waiting pushes since it does not render approval/clarify cards), an assistant
overlay slot that shadows the base chat while the overlay is active (suppressing only non-waiting reply pushes so
clarify, private-input, and `phone.changes` waiting alerts still wake the phone), and any open `GroupRoomScreen` independently (with
dashboard and owner guards) so incoming pushes never interrupt the surface currently on screen. `ChatOnScreenSync` layers the
same overlay claim over the base host hold, queues every superseded claim for sequential `hold_s = 0` release before renewing the next hold, and restores or releases the base hold when the overlay clears.

**Ongoing turn-progress notifications:** `LiveTurnController` (`push/LiveTurnController.kt`) paired with the pure JVM reducer,
17-category tool classifier, 2-second urgent-bypass throttle, and two-strike `session.active_list` absence reconciler
(`push/LiveTurnProgress.kt`) drives ongoing notifications on the dedicated low-importance `turn_progress` channel
(`PushNotifier.CHANNEL_TURN_PROGRESS`, no badge) directly from `Connection.events` and `Connection.activeSessions`. While
`MainActivity` is open and unlocked in the foreground, turns remain tracked in memory without posting (and drop quietly if
they finish on screen), publishing immediately when Conduit moves to the background and hiding ongoing notifications again on
foreground return. On cold
restart `LiveTurnController.adoptExisting()` adopts recent active turn notifications and cancels stale ongoing (>15 min) or
expired finished (>5 min) notifications to prevent zombie chronometers.

## Voice providers and calls

`voice/VoiceMode.kt` has Classic plus five live modes: Gemini Live, Qwen Live, GPT-Live, Grok Live, and Local Live (Hermes-turns only; Local
Live's agent mode is not ported). Credentials for hosted live providers are minted by the Hermes host plugin and never held on the
phone (`ConduitApp`).

- **Classic**: `voice/VoiceConversation.kt` over `data/HermesVoiceApi.kt` (`VoiceBackend`). Classic voice turns send `voice_turn: true` in `prompt.submit` (typed turns and other voice modes keep their existing routing). Live transcription is built:
  `voice/HermesLiveTranscription.kt` streams to `/api/audio/transcribe-stream` (`PATH`, via `VoiceBackend.openLiveTranscription` /
  `Connection.openAudioSocket`). Streaming speech is built too: `voice/HermesSpeechStream.kt` speaks over `/api/audio/speak-stream`,
  `voice/SpeechServerSpeechStream.kt` speaks through the user's speech server over
  `/api/plugins/conduit_push/local-live/socket?mode=speak`, and `voice/FallbackSpeechStream.kt` drops back to one-shot
  `/api/audio/speak` and then on-device `TextToSpeech` before any audio played. `voice/ReplySpeaker.kt` plays streamed PCM16 through
  `voice/PcmStreamPlayer.kt` (`AudioTrack` with live speed, pause/resume, bounded PCM queue, and clean drain), encoded fallback clips through
  `MediaPlayer`, and phone speech through `TextToSpeech`; `voice/VoicePrefs.kt` stores `VoiceSpeechOutput` (`This phone`, `Hermes`,
  `Speech server`). Streaming speech sockets require `wss://` (or loopback) via `DashboardHttp.openSocket(..., requireSecure = true)`
  while existing display and live-relay sockets preserve private-network HTTP; speech-server sentences are buffered within a bounded
  PCM verification budget before playback. Audio sockets use OkHttp 10 s pings (`DashboardHttp.openSocket(..., pingIntervalMs)`) and a
  20 s idle timer (60 s after audio on Hermes).
- **Gemini Live** (`voice/live/GeminiLiveProtocol.kt`), **Qwen Live** (`voice/live/QwenLiveProtocol.kt`), **Grok Live**
  (`voice/live/GrokLiveProtocol.kt`, via host relay): all three are `DirectLiveProvider` values (`Gemini`/`Qwen`/`Grok`, defined in
  `QwenLiveProtocol.kt`) sharing one Gemini-shaped session (`voice/live/GeminiLiveSession.kt` +
  `GeminiLiveConversationController.kt`); each provider has a `LiveWire` adapter translating its wire to and from the shared frames
  (Gemini native; `QwenLiveAdapter` for DashScope; `GrokLiveAdapter` for the host-relayed xAI socket).
- **GPT-Live** (`voice/live/GptLive*.kt`): WebRTC straight to OpenAI. `GptLiveClient` sends the phone's SDP offer to the host plugin
  (`/api/plugins/conduit_push/gpt-live/session`), which holds the ChatGPT sign-in or API key and returns the answer; an answer that
  names another payer than the one asked for is refused. Audio travels as WebRTC tracks and events on the `oai-events` data channel.
  `GptLiveProtocol` decodes both event sets (Codex's frameless one and GA, whose missing `turn.done` its `TurnAssembler` makes),
  `GptLiveSession` runs one session with its start and reconnect timeouts, and `GptLiveConversationController` runs the call: it sends
  delegations to the chat once the user has spoken, says replies when nobody speaks, and opens a new session after a drop. Only `GptLivePeer.kt` touches
  WebRTC, behind the `GptLivePeer` interface, so the rest is tested with a fake peer. `GptLiveAudioRoute` picks a headset or the
  loudspeaker, except in Telecom calls, which Android routes.
- **Provider consent** (`voice/VoicePrefs.kt` `liveConsent`, `ui/LiveVoiceConsentViews.kt`): the controller refuses to start for a
  provider the user hasn't allowed, before it asks the host for a credential, and the call screen shows the question in place of the call.
  `VoiceMode.voiceGoesTo` names the `LiveVoiceProvider` to ask for: a `DirectLiveProvider`, or `GptLiveProvider`.
- **Photos on a call** (`ui/CallCamera.kt`): `addCallPhoto` stages the photo as the chat's pending picture (`ScreenQuestionStore`, kind
  `PHOTO`), then `GeminiLiveConversationController.sharePhoto` sends Gemini or Qwen a `LiveVoicePhotoFrame` copy as `realtimeInput.video`
  (Qwen's adapter makes it `input_image_buffer.append`) and queues a quiet note saying whether the model saw it. GPT-Live
  gets only the note that Hermes has the photo.
- **Local Live** (`voice/live/LocalLiveProtocol.kt`, via host relay to the user's own speech server): runs its own session
  (`LocalLiveSession`/`LocalLiveTurnRunner`) and is not a `DirectLiveProvider` (no provider token or Gemini-shaped wire).
- **Speech recognition & wake** (`voice/SpeechRecognizers.kt`, `voice/DictationFormatter.kt`, `voice/AndroidDictationDriver.kt`, `voice/VoiceListener.kt`, `voice/PcmRecorder.kt`, `voice/WakeController.kt`): `SpeechRecognizers.makerPlan` prefers the system default (when it is not Conduit's own proxy) and fast explicit installed recognizers (e.g., Google App) ahead of `createOnDeviceSpeechRecognizer` (`AiAiSpeechRecognitionService`) and fallback services (`com.google.android.as`, `com.google.android.tts`). `SpeechRecognizers.buildIntent` passes
  `Int` silence/length extras for all `SpeechRecognizerProfile` modes (`Dictation` 10 s, `VoiceTurn` 1.2 s / 1.5 s min, `VoiceTurnManual` 60 s, `Wake` 25 s) so
  Google's `RecognitionService` honors them, enables `EXTRA_ENABLE_FORMATTING` (`FORMATTING_OPTIMIZE_LATENCY`) for dictation and voice turns on API 33+,
  and configures `EXTRA_SEGMENTED_SESSION` for multi-utterance profiles (`Dictation`, `VoiceTurnManual`, `Wake`) while keeping hands-free `VoiceTurn` in fast single-utterance mode (backed by bounded post-`onEndOfSpeech`/post-segment settle and partial-idle stop timers in `VoiceListener`, where a longer `TurnPause` makes the partial-idle timer alone end the turn and restarts a recognizer that stops sooner, `DictationTranscript.receiveSegment` accumulating segments,
  `SpeechRecognizers.pickFormattedHypothesis` preferring same-word punctuated hypotheses, `SpeechRecognizers.extractPartialText` merging `RESULTS_RECOGNITION` + `UNSTABLE_TEXT`,
  and `DictationFormatter` applying an on-device punctuation/capitalization/custom-word cleanup pass on finalized Android segments and turns).
  Hermes STT shares `HermesLiveFeed` (`/api/audio/transcribe-stream` with WAV upload fallback) across both `ComposerDictationService` (10 s silence, 300 ms manual-stop tail) and `VoiceListener` (1.25 s of silence unless a longer `TurnPause` is chosen, which Classic and the assistant each store for themselves, 300 ms PTT release tail) with RMS level metering in `PcmRecorder`.
  Dictation and Classic voice gate ready cues on `onReadyForSpeech` (with a ready-timeout failover). `WakeController` gates
  foreground eligibility on resumed activity state (`onActivityResumed`/`onActivityPaused`) plus `MainActivity.onTopResumedActivityChanged`
  on Android 10+ so wake yields when another app takes focus in split-screen/multi-window (falling back to pause/resume on
  API 26–28). It also pauses for `ReadAloudController` before speech is requested, waits out any pending stop-chime mute tail
  before starting playback, and resumes when reading stops, finishes, or fails (leaving existing user mutes untouched via
  `SpeechCueGate`). It defers arming and yields while `AudioManager.AudioPlaybackCallback` / `activePlaybackConfigurations` reports
  active `USAGE_MEDIA` or `USAGE_GAME` playback (re-arming when playback stops, matching iOS's default policy without
  registering the callback off screen or while ineligible). While Conduit remains the focused foreground window (e.g.
  Bluetooth/hardware media controls or pulling down the notification shade without pausing the activity), Android provides
  no public API to intercept another app's `requestAudioFocus` ahead of `SpeechRecognizer`. It holds `SpeechCueSuppressor`
  across the active listening loop (releasing only when wake stops or runs out of makers), proactively
  stops each 25 s segment 600 ms before expiry (`stopListening`), and derives its stall watchdog from the profile (re-armed on
  `onBeginningOfSpeech`).
- **Wake phrase on a locked phone** (`voice/wake/`, `ui/LockedWakeRows.kt`, #590): `LockedWake` decides when to listen,
  `LockedWakeService` (a `microphone` foreground service) does it, and only then runs. Being the default assistant is what makes
  it possible: Android binds `ConduitVoiceInteractionService`, also after a restart, and exempts its app from the limits on
  starting microphone services from the background. `onReady` attaches, `onShutdown` detaches. The system's hotword detector
  (`AlwaysOnHotwordDetector`) is for preinstalled apps only.
  - *Listening.* `PcmRecorder` (`keepsAudio = false`) → `SpeechFeatures` (Kaldi's log mel energies) → `LiteRtWakeModel` (a 3.3M
    parameter streaming speech model in `assets/wake`, 320 ms a step) → `PhraseSearch` (sherpa-onnx's keyword search). Phrases are
    text, split into the model's word pieces by `WakePhraseTokens`; nothing is trained. `tools/wake/convert.py` makes the assets from
    sherpa-onnx's model and checks them against ONNX Runtime, whose own library is five times the size of LiteRT.
  - *Tuning.* `BOOST` and `THRESHOLD` in `WakePhraseSpotter` come from 200 synthetic voices per phrase and 15.9 hours of LibriSpeech:
    no false alarm, and "Hey Hermes" heard 76% of the time in quiet and 60% with noise 10 dB below it. A lower threshold gains
    2 points at most; a higher boost loses more in noise than it gains.
  - *Giving way.* It stops for calls, media, other recordings, `WakeController.isPaused` and a live voice screen, and rests five
    minutes when the microphone gives no sound at all, as Android's microphone switch does.
  - *After the phrase.* `showSession` opens `AssistantActivity` with `EXTRA_WAKE`. That never sets `lockScreenMode`, whatever **Allow on
    lock screen** says, because anyone nearby can say the phrase: the screen turns on, Android asks to unlock, and only then is
    there a chat. App Lock follows as usual.
  - *The notification* is on a default-importance channel without sound, as Android leaves silent ones off the lock screen.

**Calls** (`calls/`): Hermes calls arrive as Android Telecom calls. `ConduitCallManager` registers one self-managed `PhoneAccount`
labelled **"Hermes"** (`CAPABILITY_SELF_MANAGED`). `ConduitConnectionService` (a Telecom `ConnectionService`) creates the incoming
connection and is **incoming-only** (`onCreateOutgoingConnection` returns `null`). The ringing full-screen intent is separate from
Answer. The timer checks the current ring and the bot's auto-answer setting. A single-use answer token binds the matching chat's
voice handoff to the answered call, and notification Answer/body taps for real calls (Telecom and fallback) launch
`MainActivity` directly rather than through a broadcast trampoline. Android keyguard and App Lock remain in effect.
The handoff can wait through a reconnect, and a disconnect or closing the voice screen clears it. A Telecom-initiated
answer (car/Bluetooth, system UI, or auto-answer) ends the call if launching the chat throws or fails to open within
5 seconds (covering silent BAL aborts such as `START_ABORTED`), and duplicate Telecom Answer requests keep that watchdog armed
until handoff or disconnect. After handoff, waiting for the answered chat's resume is bounded at 30 seconds so a stalled resume
cannot pin the active-call slot indefinitely. Live Telecom notification answer tokens are preserved past the 45-second alarm
cutoff and dropped when their connection finishes.
Classic voice waits up to 1.5 seconds for the same Telecom call's initial route (`requestCallEndpointChange` on API 34+,
`setAudioRoute` with `onCallAudioStateChanged` on API 26–33). While an active Telecom call
is registered, `PcmRecorder` prefers `VOICE_COMMUNICATION` and ignores 1-LSB noise in dead-input detection, and on-device `TextToSpeech`
uses the same `AudioAttributes` usage as streamed/encoded playback. If Telecom refuses the connection
(`onCreateIncomingConnectionFailed`) or ringing is otherwise unavailable, `IncomingCalls` falls back to its full-screen ringing
notification and still requests voice on answer (while the process is alive). `CallPlan`
(`calls/CallPlan.kt`, pure) decides `Ring` / `Missed` (too old: >90 s) / `Busy` (already in a call) / `Notify` (ring off).
An unanswered ring becomes a missed call after 45 seconds through an in-process timer; the inexact alarm behind it covers a
process that is gone or asleep. A call can name its chat by several ids, and answering it or tapping its missed call tries each.
`ConduitCallManager.hasActiveCall` guards Call a Bot (`CallBotAction`, `res/xml/shortcuts.xml`, `android.app.shortcuts` on
`MainActivity`) against starting a second active call; Call a Bot opens an in-app voice conversation rather than an outgoing Telecom call.

## Default digital assistant (Android)

`assistant/` makes Conduit selectable as Android's Digital assistant app on API 26–36. The manifest registers
`ConduitVoiceInteractionService` (permission-gated by `BIND_VOICE_INTERACTION`, metadata `res/xml/voice_interaction_service.xml`),
the headless `ConduitVoiceInteractionSessionService`, and `ConduitRecognitionService` (metadata `res/xml/recognition_service.xml`),
plus the translucent `AssistantActivity` (`ACTION_ASSIST`/`ACTION_VOICE_COMMAND`, `excludeFromRecents`,
`Theme.Conduit.AssistantOverlay`). All components share the app's single process, so they reuse the one `OkHttpClient`,
`Connection`, `AppLock`, `CredentialStore`, `VoicePrefs`, and `ChatViewModel` stack.

- **Hybrid session → activity.** `ConduitVoiceInteractionSession` calls `setUiEnabled(false)` in `onPrepareShow`, starts a
  one-slot token in `AssistantContextStore` (30 s unconsumed TTL, extended to 5 min while the overlay stays open, no Intent
  extras), and launches `AssistantActivity` immediately via `startAssistantActivity`. It stays alive briefly (4 s ceiling,
  finishing early once expected callbacks arrive) to receive `onHandleAssist(AssistState)` / `onHandleScreenshot(Bitmap?)`,
  skipping Conduit's own overlay and preserving focused-window preference without dropping multi-window fallbacks, then
  extracts screen context into RAM with `AssistContextExtractor` (skipping hidden, password, PIN, OTP/card autofill fields;
  `http`/`https` URLs only; 100,000-char cap). `AssistantContextStore` recycles held Bitmaps on replacement/expiry/dismiss and
  is cleared on sign-out, dashboard change, and overlay close. `onLockscreenShown()` and `ACTION_SCREEN_OFF` stop voice
  capture immediately and dismiss the overlay.
- **Delegate recognition service.** AOSP requires a `recognitionService` in the voice-interaction metadata. `ConduitRecognitionService`
  forwards one listening session to the highest-priority *other* installed `RecognitionService` (same ordering and self-exclusion
  as `SpeechRecognizers.makers()`, which also skips `"system default"` when `Settings.Secure.voice_recognition_service` names
  Conduit) and fails cleanly with `ERROR_CLIENT` when none exists, preventing recursion and keeping system dictation working.
- **Overlay and gating.** `AssistantActivity` enforces sign-in, App Lock, and Keyguard policy before creating a `ChatViewModel`:
  signed-out shows an Open Conduit gate; biometric-app-locked shows an Unlock gate; Keyguard is dismissed unless *Allow on lock
  screen* is on and App Lock is off, in which case `setShowWhenLocked(true)` (API 27+, window flag on 26) allows a voice-only new
  chat with no history, profile switcher, or screen context. The Compose overlay (`AssistantSheet.kt`, `LiveTranscriptText.kt`, `AssistantTriggerAnimation.kt`)
  renders an unbounded fade-to-black bottom gradient (leaving the upper screen transparent to dismiss) with a 540 ms
  non-blocking full-screen prismatic wave transition (AGSL `RuntimeShader` on API 33+ with a Canvas path fallback on API 26–32,
  unified `AssistantTriggerMotion` replaying per `launchGeneration` and collapsing to a gentle fade under Reduce Motion), opt-in
  **Screenshot** and **Screen text** buttons above a soft-edge-fading Conduit conversation stream (with per-word fade-in live
  transcript spans via `WordFadeTracker`/`LiveTranscriptText` and isolated orb mic-level reads) and a centered `LiquidOrb`
  flanked by Mic mute/unmute and **Live** buttons. Voice mode runs a dictation loop (`AssistantDictationController`) over
  `VoiceListener` (auto-muting the mic while Hermes speaks and auto-unmuting on completion, and stopping
  capture while the activity is stopped). One `AssistantSpeech` per chat owns the `ReplySpeaker` for both voice and keyboard
  mode, so the reply it holds, playing or paused, outlives the dictation loop: it ends when it finishes, when new words are
  sent, or when the overlay closes. `AssistantTurn` follows a sent turn to the end of its reply for both modes, outside Compose, as
  composition stops with the activity, and passes its words on as they are written (`ReplyPieces`, shared with Classic). A card
  (`VoiceChatPort.waitsForUser`) ends the part being read, so the loop can listen for the answer; later words start a new part.
  Words over a running turn wait for it to end, or go to the server's queue if the overlay closes first. When unlocked, `AssistantSheet.kt` also renders pending `PhoneChangeCard`,
  `PhoneAutoAddedBanner`, and `PhoneChangeErrorBanner` (awaiting a non-queuing `PhoneSyncController.checkPendingChanges()` on open, turn end, and while a turn is busy
  when phone sync accepts changes and no phone prompt is visible, pausing while prompts are shown and keeping committed native mutations plus receipt recording cancellation-safe in `PhoneSyncEngine.applyNow`) and chat `ApprovalCard` inline inside a bounded scrollable stage above the pinned orb or keyboard composer; `AssistantConfirmation.kt`
  matches unambiguous spoken or typed confirm/deny phrases (including card-specific verbs and explicit approval scopes, without mapping generic affirmatives to persistent grants or guessing between simultaneous cards), binds keyboard confirmation drafts to the card visible when typing began (via `nextDraftConfirmationKey` / `matchAssistantConfirmation`, while keeping **Stop** available alongside **Send** during busy turns), and binds approval answers to the rendered `Approval` identity via `ChatViewModel.answerApproval(expected, choice)` (returning `Boolean` so stale or replaced cards trigger retry feedback instead of silent consumption or leaking into chat). Unrelated speech while busy queues through `chat.queue(...)` without burning silence retries, and `AssistantDictationController.setConfirmationKey` wakes the mic during blocked turns, restarts capture on card-to-card transitions, preserves active `Listening`/`Transcribing` captures on blank replies, and keeps the active `VoiceTurnWatcher` alive (unless manually muted). Swiping up
  deep-links `conduit://session/<id>?profile=<profile>` (or `conduit://new?profile=<profile>` when an empty chat uses a non-active profile, else `conduit://new`, without switching shared credentials) and hands any held `ReplySpeaker` (playing or paused) directly to `ReadAloudController.adopt(...)` without interrupting audio while keeping wake listening held until playback ends or stops (a half-written reply is told to finish there, and "Read replies aloud" does not start it again); tapping **Live** adds a `VoiceLaunch.request`
  handoff into `VoiceConversationSheet` (all six voice modes), dismissing Keyguard first on the lock screen. Opt-in screen text
  wraps prompts via `ScreenContextPromptBuilder`; opt-in screenshots are copied safely from RAM, JPEG-compressed (quality 85,
  1920 px long edge) into `AttachmentStaging` only on submit, and await `ChatViewModel.awaitOpen()` before upload. While started,
  `AssistantActivity` tracks the chat's session IDs, registers an overlay claim in `VisibleChat` and `ChatOnScreenSync`, clears
  delivered non-waiting notifications for that chat, and marks the chat on screen; closing, screen-off, a new launch, or opening
  in Conduit releases the claim. While started in `AssistantGate.Ready`, `AssistantActivity` also sets `FLAG_KEEP_SCREEN_ON`
  on its window so the display does not dim or sleep automatically during voice or keyboard turns, clearing it when leaving
  `Ready`, stopping, or closing the overlay. Settings live in `ui/AssistantSettingsScreen.kt` (Settings > Voice > Digital assistant), which
  also surfaces Android's `assist_structure_enabled` / `assist_screenshot_enabled` toggles via `AssistantRole.systemScreenAccess`.

- **Leaving with a reply.** `AssistantActivity.onStop` keeps the chat when a reply is held or on its way (never a lock-screen
  chat): the activity goes to the back of the task stack instead of finishing, dictation refuses to listen (`leave`/`comeBack`),
  the screen capture is dropped, and `voice/ReplyPlayback` learns the state. The same instance comes back, so nothing about the
  chat is saved or handed around; if Android destroys it, the reply ends with it. Android files the assistant button's activity
  in a task of its own type, so a plain start from elsewhere makes a second instance: that one brings the first forward
  (`EXTRA_RETURN`) or closes it. `AssistantActivity.endMinimised` ends a chat out of sight on sign-out, dashboard or profile
  change, App Lock and `VoiceLaunch.onCall`. The manifest handles size, fold and dark-mode changes, as a rebuild would end the
  reply; `AppLanguageController.wrap` therefore overrides only the locale.
- **Floating bubble.** `AssistantBubble.kt` is one small `TYPE_APPLICATION_OVERLAY` window of plain views, as a Compose
  window would need a lifecycle of its own. `AssistantActivity.syncBubble` shows it only while the chat is out of sight, the
  setting is on and Android's permission is given; a hold brings the waiting task forward. Minimizing shows it at
  once, for the overlay to shrink into, and counts as out of sight before Android stops the activity. After a swipe up, `ReadAloudController.handBack` returns the speaker it
  adopted: a new assistant then opens the stored chat instead of a fresh one. The picture comes from
  `NotificationAvatarCache` and is drawn once; only the ring redraws, and only while thinking, speaking or hearing a voice with motion allowed.
  Android hides the window on the lock screen and wherever an app refuses overlays.
- **Talking from the bubble.** `AssistantActivity.bubbleTapped` runs `AssistantDictationController.talk`: one capture while away,
  which `listen()` still refuses everywhere else. The keyboard view has a controller too, active only for this. Android silences
  the microphone of an app out of sight, and `SpeechRecognizer` refuses such a caller with `ERROR_INSUFFICIENT_PERMISSIONS`,
  so each capture runs under `BubbleMicrophoneService`, a `microphone` foreground service. An app may start one from the
  background only in a few cases, among them a visible window, which the tapped bubble is; being the default assistant isn't
  needed. The service checks `OPSTR_RECORD_AUDIO` before anything listens, as a refusal is an exception only from Android 14.
  Refused, or if the recognizer fails, the assistant opens. `syncReply` stops the service with the capture and keeps a reply that
  arrives meanwhile paused.
- **Reply playback.** `voice/ReplyPlayback.kt` is the one owner in front of the assistant's reply and `ReadAloudController`:
  audio focus, one voice at a time, and the state that
  `voice/ReplyMediaService.kt` shows. After a temporary focus loss, only an explicit handoff of the same
  paused reply carries the pending resume to a new source. The service is a `mediaPlayback` foreground service with a platform `MediaSession`; it starts
  while the overlay is still visible, stops itself when there is nothing to control or the chat waits for the person, and puts
  only the bot's name (or "Read Aloud") in its metadata. If Android refuses it, the reply plays on without controls.

## Rendering, BotWork, and sealed phone data

- **Rich cards**: `ui/cards/CardFrame.kt` dispatches every `proto.RichCard` through one exhaustive `when` in `RichCardView`, which
  is the source of truth for card kinds (board, callout, composed, contact, diff, info, map/place/places, media, review, status, …).
  Adding a kind means a `RichCard` subtype in `proto/Cards*`, a branch here, and a view in `ui/cards/`.
- **Markdown / math / diagrams**: `ui/render/` parses blocks (`MarkdownDocumentParser`, `MarkdownSplitter`, Java-only) and inline
  spans (`InlineMarkdownParser`, `CodeHighlighter`, Compose types); `ui/MarkdownContent.kt` renders them, loading bundled KaTeX
  (`app/src/main/assets/katex/`) for math and Mermaid (`app/src/main/assets/mermaid/`) for diagrams through the sandboxed
  `ui/WebRender.kt` host. Versions and licenses for all bundled assets are in
  [`app/src/main/assets/THIRD_PARTY.md`](../app/src/main/assets/THIRD_PARTY.md).
- **`::preview` sandboxing**: Hermes' `::preview{file="…"}` HTML pages render in `ui/HTMLPreviewBlock.kt` (with document assembly in
  `data/HtmlPreviewDocument.kt`) inside the same locked-down WebView. JavaScript runs (charts need it), but file/content access,
  DOM storage, multiple windows, zoom, and network subresource loads are off, third-party cookies are refused, and all navigation is
  blocked except http(s) taps opened via `ACTION_VIEW`. The only JS bridge exposed is the height-only `ConduitBridge`
  (`reportHeight`). In-page, `window.hermes.send` exists only so widget buttons do not throw; it resolves `{ok:false,…undelivered}`.
  Conduit takes no prompt from the page and delivers nothing back.
- **Interactive cards**: a composed card with `state` or `code` runs through `ui/cards/CardProgram.kt` (time limits, restarts, saving
  to `/boards/card-state`) in `ui/cards/CardRuntime.kt`: one hidden WebView, a Web Worker per card, and `assets/cards/runtime.js`,
  copied unchanged from iOS. `proto/CardCode.kt` takes only a card's bound values from the worker's answer, which is untrusted.
- **Published pages**: `::page{id="…"}` and `ui/PagesScreen.kt` draw pages from the plugin's `/pages` routes (`data/Pages.kt`) in that
  same preview WebView, plus one more bridge, `ConduitPageStorage`, behind `window.hermes.storage`. It reaches only that page's own data:
  the page id is fixed by the app, and `PagesApi` checks each key against the host's rule before it joins a signed-in request's path.
  Pages are kept per profile, so the list reads one `PageStore` for the profile in use and one for each other bot of the roster
  (`pageStores`, `listPages`). A store that can't be read keeps the rows it showed.
- **Bot Screen (noVNC)**: `app/src/main/assets/botscreen/viewer.html` (bundled noVNC 1.7.0 page, unchanged from iOS) is loaded by
  `ui/BotScreenView.kt`'s `BotScreenWebView` inside `ui/BotScreenZoomContainer.kt` (sharp frame-resizing pinch zoom, pan, and native
  rounded outline clipping) under an offline `shouldInterceptRequest` sandbox (`https://appassets.androidplatform.net/`) that lets only
  `data:` URLs load, since WebView asks for the page itself that way. An injected
  `<head>` shim defines `window.webkit.messageHandlers.screen.postMessage`, disables Android WebView's `VideoDecoder` H.264 probe so
  noVNC renders reliably via 2D canvas, and normalizes leading whitespace on `data:` Tight/JPEG image URIs via
  `HTMLImageElement.prototype.src`. `data/Connection.kt` routes live `display.*` events and `display.install.sudo` server requests
  (plus `session.resume` `open_requests` replay and `request.cancel` cleanup), while `data/BotScreenModel.kt` owns coalesced RFB
  streaming (`BotScreenStreamBuffer`, 64 KB chunks), unclean-disconnect reporting, install/image-switch state, and process-scoped
  `viewerId` / owed hand-back retry (`[1s, 3s, 9s]`). See [`app/src/main/assets/THIRD_PARTY.md`](../app/src/main/assets/THIRD_PARTY.md).
- **BotWork beside pane**: `ui/work/` (`BotWorkPanel`, `BotWorkBesidePane`, `BotWorkChatChrome`, `BotWorkQuestionCards`) shows a
  bot's workstreams beside its chat, backed by `data/BotWorkStore` (reactive store), `data/BotWorkDiskCache` (raw plugin JSON cached
  under `filesDir/bot-work-cache`, dashboard-scoped), and the `bot-work-settings` / `bot-work-watch-model` routes.
- **Sealed phone data (`location/`, `health/`, `phone/`)**: all three packages share the `SealingScheme` host-sealed X25519 +
  HKDF-SHA256 + ChaCha20-Poly1305 channel (each with its own salt, kid label, AAD tag, and stored key). `location/LocationCrypto.kt`
  (`SealingScheme`/`LocationCrypto`, and `HealthCrypto` in the same file for health) and `phone/PhoneSyncCrypto.kt` (`PhoneCrypto`,
  adding bidirectional `exchange-request` / `exchange-answer` AAD) seal every batch directly to the bound dashboard/profile;
  `SealedHostClient` in `location/SealedHostClient.kt` handles key agreement and conflict helpers. Location adds spots and geofences
  (`GeofenceSpotMonitor`, `LocationSpots`, `PulseSpotWatcher`); health adds Health Connect category groups
  (`HealthConnectSource`, `HealthSampleBuckets`); `phone/` adds Calendar (`CalendarContract`), local encrypted Reminders, confirmation
  cards, and Pulse Add/Undo receipts. Nothing sealed is sent anywhere but the bound host.
- **Log to Hermes sealed inbox (`launch/ShortcutInbox.kt`)**: `ShortcutInboxCrypto` agrees its own X25519 key per dashboard
  and profile with the plugin (`POST /api/plugins/conduit_push/inbox/key`), derives separate ingest and answer keys with
  HKDF-SHA256 under `conduit-inbox-v1` labels, and seals batches and list replies with ChaCha20-Poly1305. Associated data
  binds the kid, device id, and batch id for ingest and `req=` (not `batch=`) for list answers; the key id is the first 32
  hex digits of SHA-256 over `conduit-inbox-kid\n` plus the device and host public keys. `ShortcutEventFilter` keeps
  sign-in codes and magic links on the phone; `ShortcutInboxQueue` stores at most 50 events per scope for 30 days in
  `AndroidShortcutInboxStorage` (`EncryptedSharedPreferences` with keystore-reset fallback); `ShortcutInboxKeyStore` stores
  the agreed key there too; `ShortcutInboxLocalState` mirrors waiting/key state for Settings without disk reads during
  composition; `ShortcutInboxGate` (`Mutex`) serializes sends, key agreements, lists, and deletes; `ShortcutBroadcastAuth`
  holds the per-install broadcast token and default-on gate checked in constant time with `MessageDigest.isEqual`.
  `ShortcutInboxController` performs the `shortcut-inbox` capability check (one bounded refresh when unknown and unkeyed),
  fast enqueue (`enqueueShortcutEvent`), background drains (`drainShortcutInbox`), 404/409 error mapping, and
  `forgetDashboard`; `LogToHermesReceiver` handles `app.conduit.android.action.LOG_TO_HERMES`, returning a fixed result enum
  (`logged`/`queued`/`skipped_code`/`error`) right after enqueue; `ShortcutInboxBrowser` backs `ui/ShortcutInboxScreen.kt`.
  Requests go through `Connection.dashboardPluginRequest` with `profile`/`conduit_profile` selected by
  `usesConduitProfileParam`.
- **`launch/` and `update/`**: `launch/` handles shortcuts, the Send to Hermes App Action (`res/xml/shortcuts.xml`,
  `SEND_TO_HERMES`, confirmation UI, `ShortcutSender`), Call a Bot (`res/xml/shortcuts.xml` and `CallBotAction`), widget,
  Quick Settings tile, share sheet, deep links (`conduit://connect…`, `conduit://widget/v1/…` including `call`,
  `conduit://new`, `conduit://session/…`, `conduit://bot/…`), and the Log to Hermes sealed inbox above; `update/` handles GitHub
  Releases self-update with an HTTPS-host allowlist, ETag caching, Stable/Pre-release channels, Wi-Fi-only and Data Saver policy,
  and SHA-256 verification before install.

## Relay modules (`relay/src/`)

The relay is a standalone Node ≥ 22 ESM service (no Gradle module, no npm runtime dependencies). Full env, runbook, and pairing docs
are in [`relay/README.md`](../relay/README.md). All 16 modules in `relay/src/`:

| Module | Role |
|---|---|
| `server.mjs` | HTTP entry point and routing: boot gating (`PUBLIC_URL`/`DATA_PATH`/`APNS_TOPIC` required), `/`, `/healthz`, `GET /v1/meta` (version + capabilities), token challenges, installations/gateways/pairings, `POST /v1/events`, decisions (`/v1/decisions/{id}(/respond)`), rings, maps token, crash reports, watch routes; picks FCM or UnifiedPush delivery. |
| `fcm.mjs` | FCM HTTP v1 client: data-only messages (`message.data` carries the sealed payload; the app decrypts and draws), OAuth token caching, 10 s send bound, 4 KB payload cap. Selected by `FCM_SERVICE_ACCOUNT_PATH`. |
| `unifiedpush.mjs` | UnifiedPush delivery to distributor endpoints (ntfy, NextPush, Sunup): endpoint SSRF validation (cloud-metadata hosts always blocked; private/LAN only with `UNIFIEDPUSH_ALLOW_PRIVATE=1`) and Web Push sealing. Enabled by `UNIFIEDPUSH_ENABLED=1`. |
| `apns.mjs` | Retained upstream APNs HTTP/2 client (kept session, ping/idle-close, 10 s send bound). Only used when Apple credentials are configured instead of FCM/UnifiedPush; the Android app never receives APNs pushes. |
| `store.mjs` | Persistence: installations, gateways, pairings, pending/retained decisions at `DATA_PATH` (versioned JSON, atomic writes/exclusive temp files); decision/card sanitizing and notification preferences. |
| `limits.mjs` | Capacity backstops: `DEFAULT_STORE_LIMITS` plus every `RELAY_*` env override (installations, events/minute, calls/installation/day, …) parsed and named at boot. |
| `token-proof.mjs` | Device-token possession proof: one-time nonce challenges pushed to the registering token (`RELAY_TOKEN_PROOF=required|optional`); in-memory only. |
| `event-ledger.mjs` | In-memory 24 h dedupe of accepted event IDs (`EventLedger`); restart loses at most one duplicate, bounds forget old IDs instead of rejecting events. |
| `rings.mjs` | Call-ring rendezvous for iOS/Watch parity: ring sessions, settle/control routes and short waits so devices answering the same call stop each other's ringing. Nothing persisted. |
| `live-activities.mjs` | iOS Lock Screen Live Activity registration/progress forwarding (`POST /v1/live-activity` → `liveactivity` push with coarse phase/counts only). Retained for upstream parity; Android drives its ongoing `turn_progress` notification on-device from the live socket (FCM/UnifiedPush relay forwarding for killed processes is a future follow-up). Nothing persisted. |
| `maps-tokens.mjs` | Apple Maps brokering: trades the relay's Maps key (signed JWT) for a short-lived Maps Server API token at `POST /v1/maps/token`; paired hosts then call Maps themselves, so the relay never sees a lookup. |
| `crash-reports.mjs` | Token-gated crash/freeze report intake (`/v1/crash-reports`, per-address + global budgets, size cap, file storage with age/count retention). Takes nothing and advertises no capability unless `CRASH_REPORTS_TOKEN` (≥32 chars) is configured. |
| `watch-audio.mjs` | Watch-call audio bridge: minimal RFC 6455 WebSocket rendezvous copying sealed binary frames between host and Watch (`/v1/watch-audio/{grant}/host|watch`); the relay cannot read them. Retained for Watch/iOS parity. |
| `watch-tools.mjs` | Watch "wrist-down" tool grants: sealed tool calls posted by the Watch, long-polled and answered by the host plugin (`watch-tools-v1`); in-memory only. Retained for Watch/iOS parity. |
| `storage-status.mjs` | Operator CLI (`npm run storage:status`): prints installation total/active/inactive vs. capacity from the data file (argv path or `DATA_PATH`). |
| `storage-prune-inactive.mjs` | Operator CLI (`npm run storage:prune-inactive`): prunes inactive installations past 30-day retention from the data file (argv path or `DATA_PATH`). |

Relay tests are `node --test` in `relay/test/` (`npm test` in `relay/`; no network or Firebase needed).

## Wire-protocol documentation

[`docs/protocol/plan2.md`](protocol/plan2.md) is the only wire-protocol document in this repo: Plan 2 chat (attachments, reactions,
slash commands, steer/queue, `session.mutate`/`session.title`, clarify, context breakdown, compression, usage events, projects, read
state, card arrival, `::preview`, diff/review cards, picture URLs), recorded against a live dashboard with fixtures in
`app/src/test/resources/fixtures/plan2/`. Plans 3–9 have **no** `planN.md` protocol doc; their wire formats live in code
(`proto/`, `push/NotificationE2E.kt`, relay pairing/token-proof in `push/` + `relay/src/*.mjs`, voice wires in
`voice/live/*Protocol.kt`, sealed location/health in `location/LocationCrypto.kt`) and in
[`docs/superpowers/ROADMAP.md`](superpowers/ROADMAP.md) / [`docs/superpowers/TODO.md`](superpowers/TODO.md) notes.
`tools/capture-fixtures.mjs` is the capture path for documenting them as Plan 2 was.

## Related documents

- [`docs/protocol/plan2.md`](protocol/plan2.md) — Plan 2 wire protocol (above).
- [`docs/FEATURES.md`](FEATURES.md) — user-facing feature list.
- [`docs/DEVELOPMENT.md`](DEVELOPMENT.md) — build/setup/development guide.
- [`relay/README.md`](../relay/README.md) — relay env, runbooks (PC + Docker), pairing, tests.
- [`docs/PORT-AUDIT.md`](PORT-AUDIT.md) — dated Android-vs-iOS parity audit with `file:line` evidence.
- [`app/src/main/assets/THIRD_PARTY.md`](../app/src/main/assets/THIRD_PARTY.md) — bundled KaTeX/Mermaid/noVNC versions and licenses.


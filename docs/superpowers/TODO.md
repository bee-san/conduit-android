# TODO — current work (v0.2.10)

Master builds as v0.2.10 (`versionCode 14` in `app/build.gradle.kts`). Plans 1–9 are largely built. See [ROADMAP](ROADMAP.md) for the status of each plan.

Older notes were removed as stale. They described unbuilt cloud-sandbox copies and a push decision that is already shipped. Push now works three ways (FCM relay fork in `relay/`, UnifiedPush, Direct Connection). See `app/src/main/java/app/conduit/android/push/PushTransport.kt`.

## Still to do

- **GPT-Live on a phone.** Built and unit-tested with a fake peer, but no call has been made on a device yet. Check: a call on each payer, the loudspeaker and a Bluetooth headset, echo while the model speaks, switching from Wi-Fi to mobile data, and a call Hermes places.
- **Outgoing calls.** Hermes calls ring through Telecom (`calls/ConduitConnectionService.kt`). The app does not place outgoing Telecom calls. Call a Bot starts an in-app voice conversation instead.
- **On-device checks.** Recent slices still need phone verification passes. The README "Project status" section says the same.

## Backlog restored 2026-12-13 — verify before picking up

Restored 2026-12-13 from the pre-rewrite TODO (`git show 024dcb49d099065e47f542d25ac494c1433a08ac:docs/superpowers/TODO.md`, the commit before the rewrite). Only still-missing "Not ported" detail and phone-check risks were restored. Lines now built (for example Local Live, Cloudflare Access, browser/OAuth sign-in, device-only Chat settings, Branch/Retry/Pin) and pure history (branch names, uncompiled flags, test counts) were not restored. Verify each item in code before picking it up; this section is a backlog source, not a verified gap list. Verified gaps live in [PORT-AUDIT](../PORT-AUDIT.md).

### Voice (Plan 4)

- **Live-call tools beyond `ask_thread` and `end_conversation`.** Jobs (`start_job`, `list_jobs`, `interrupt_job`, ask first), `show_on_screen`, approvals and questions by voice, `find_chat` / `open_chat` / `read_chat`, `recall_memory`, and the Hermes web search tool.
- **Call photo texts without a translation.** "Photos you take during a call go to %s too." (the consent question and Settings > Voice, for Gemini and Qwen) and "Switch camera" show in English in every language, as iOS has neither. The generated [report](L10N-untranslated.md) doesn't list missing `tr()` texts.
- **Live style settings.** Voice picker, tone, greeting, and extra instructions for live calls.
- **Call saves: what is left.** Saved calls, Resume call, the call bar and calls with the phone locked are built (see [FEATURES](../FEATURES.md)). Jobs filed under their call, the side chat's recap, the card in a call's own chat that leads back to its first chat, a reconnect that goes on as the same call, and a call that goes on across a profile switch are not.
- **Wake phrase when locked.** Wake-phrase listening while the phone is locked / Conduit is off screen is not ported; listening is in-app while Conduit is on screen.
- **Voice messages (hold-to-record bar).** Composer hold-to-record voice messages are not ported.
- **Lock-screen Now Playing for Read Aloud.** No media session / Now Playing surface yet (`voice/ReadAloudController.kt` KDoc notes the iOS Now Playing control is not built).
- **GPT-Live extras.** Background jobs, approvals and questions by voice, finding chats, web lookups, Hermes' memory, a spoken greeting, tone and extra instructions, and holding the call while another app has the audio.

### Phone, widgets and sharing (Plan 9)

- **Sort it out / Remember it share actions.** The two share actions are not ported. Picking an existing chat when sharing is also outstanding.
- **Widget labels and resume title.** The launcher widget has no workspace/profile labels and no resume-last-chat title; both need iOS' widget snapshot.
- **Bots / Pulse / Usage widgets.** Only the open / New Chat / Talk launcher widget exists. The Bots, Pulse, and Usage widgets are not ported.
- **`conduit://new` link.** Entry handling exists in `MainActivity.kt` (scheme `conduit`, host `new` opens New Chat). Verify its depth against iOS before treating the link as done; the pre-rewrite TODO listed the link itself as not ported.
- **Assistant App Actions.** Chat indexing (`GET_THING` shortcuts and `thingName` fallback), Send to Hermes (`CREATE_MESSAGE`, `ConduitActionActivity`), Log to Hermes (`LogToHermesReceiver`, Settings > Shortcuts inbox), Call a Bot (`CREATE_CALL`, `CallBotAction`), Ask Hermes about screen (`AskScreenTileService`, `ScreenCaptureService`, `ScreenCaptureActivity`, `ScreenQuestion.kt`, `ScreenQuestionSettingsScreen`), and **Conduit as Android's default digital assistant** (`assistant/` `VoiceInteractionService`/session/unbounded dictation overlay, `ACTION_ASSIST`/`ACTION_VOICE_COMMAND`, `AssistantDictationController` + **Live** handoff into all six voice modes, swipe-up open in Conduit, opt-in screen text/screenshot context above chat, lock-screen policy, delegating recognition proxy, Settings > Voice > Digital assistant) are built. Ask about the screen is also reachable through the system assistant gesture via `onHandleAssist`/`onHandleScreenshot`.
- **Combined dashboards.** The merged multi-dashboard view is not built. Badge colours and the saved-dashboard badge exist (`ui/theme/ConduitBadges.kt`, used in `ui/SettingsInfoScreens.kt`); no merged view was found on 2026-12-13.
- **Last used marker.** No "last used" marker on saved dashboards.

### Bots and Bot Screen (Plan 6)

- **Bot Screen extras.** Built (in-app install with sudo prompt, sandbox image switch, "Who is using it", pinch zoom, rotatable full screen, and owed hand-back retry).

### Skills, tools, models and plugins

- **Installed-skill detail pages and bulk switches.** Installed-skill/toolset detail pages and bulk Turn All On/Off are not ported (hub skill detail is built; see [FEATURES](../FEATURES.md)).
- **Connector editor, OAuth and Add Server.** Connector editor page (JSON/form), in-app OAuth sign-in, Add Server by hand, and saved keys are not ported. See also the verified connector entry in [PORT-AUDIT](../PORT-AUDIT.md).
- **Plugin settings and catalog detail.** Plugin settings pages, the catalog detail page with screenshots, and plugin sign-in commands are not ported. Restarting the gateway from the app is also outstanding.
- **Hosted apps.** `HostedAppsViews` equivalent is not ported, including Browse Apps from a chat's connect card.
- **Image generation model and Ultrafast.** The image generation model choice and the Ultrafast choice are not ported; iOS' model chooser page is replaced by menus.
- **Background review extras.** Background review on/off switch and intervals, and a slot's own endpoint field, were listed as not ported.

### Appearance and connection setup

- **App icon choice — deliberately skipped (rationale preserved).** iOS ships two icons (`Light.appiconset`, `AlternateIcons`) and both are the creator's Conduit-chan artwork, which must not be committed here. The Android launcher icon stays as is.
- **Connection Setup assistant sub-gaps.** The address form and staged connection test + Review are built (`data/ConnectionSetupDraft.kt`, `data/ConnectionSetupTest.kt`, `ui/ConnectionSetupAssistant.kt`); iOS' Repair mode, Cloudflare Access page and client certificates (mTLS) are not built yet.

### Risks and phone checks

- **Sealing tested only against an in-test host.** Location/Health sealing was checked against a test host that derives the key the way iOS does (labels from `LocationCrypto.swift` / `HealthSyncCrypto.swift`), not against the real notifier. First real-host test: turn Location on with a host running the Conduit plugin and confirm `/location/status` reports stored; same for Health.
- **Wake-loop battery watch.** The wake loop restarts `SpeechRecognizer` every few seconds, which may beep or drain battery on some phones. Turn the switch off if so.
- **Default-assistant phone checks.** Verify on a physical phone (API 26–36): selecting Conduit in Settings > Digital assistant app on both release and debug packages, power-button/Home-long-press/corner-swipe/headset invocation, unbounded fade-to-black gradient + live dictation partials + auto-mute/auto-unmute around Hermes TTS, swipe-up open in Conduit and **Live** call handoff, `ACTION_ASSIST` screen-text and screenshot delivery on a real app, `FLAG_SECURE` yielding no screenshot, system dictation still working through the delegating `ConduitRecognitionService`, App Lock Unlock gate, lock-screen permission toggle (on/off), and Keyguard dismissal from swipe-up/**Live**.
- **Light-mode colour checks.** Many hardcoded `Color.White` / `Color(0xFF…)` values remain (mostly chat bubbles and cards). Check Light mode screen by screen, especially `ReviewCard` and `InfoCardViews`.
- **Off-cable Tailscale test.** Install Tailscale on the phone (same account), scan the `tools/conduit-pair` QR, and sign in to the dashboard over Tailscale with no cable attached.
- **Link-cut phone test.** Re-run on the current build: Reconnecting banner shows, the chat does not jump to the top, and Stop stays available while Hermes writes.
- **Photos on a call phone checks.** The microphone stays live while the call's Camera is open, photos are upright from both cameras in portrait and landscape, and Gemini Live and Qwen Live answer about a photo from their own copy.
- **Live voice phone checks.** Host plugin routes answer as iOS reads them (Gemini / Qwen / Grok), first-audio latency, echo on the speaker (`AcousticEchoCanceler` ignored on some phones — use headphones), a long call across a GoAway reconnect, push-to-talk slide-off cancel, and whether the plugin's `/api/audio/transcribe` takes `data_url` + `mime_type` as iOS sends it.

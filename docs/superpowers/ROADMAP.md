# Conduit for Android — Roadmap

Native Kotlin port of Hermes Conduit (iOS source: github.com/kaishi00/hermes-conduit; reference clone: `<hermes-conduit checkout>`, a local checkout of the upstream iOS repo).
Scope (user, 2026-12-01): the whole phone app. Only cuts: Apple Watch / Wear OS and CarPlay / Android Auto.

Each plan is written in full when its turn comes, against the real interfaces the earlier plans produced.
iOS size in brackets (Swift lines, views + services) to show weight; a Kotlin port runs smaller.

Status as of v0.2.10 (`versionCode 14` in `app/build.gradle.kts`): master builds, and plans 1–9 are largely built. The Status column gives the honest short answer per plan (Built or Partial). Remaining gaps: see [TODO](TODO.md) ("Still to do" plus the restored backlog section) and [PORT-AUDIT](../PORT-AUDIT.md) (verified gaps, plus the "Unverified since 2026-12-09" appendix).

| # | Plan | Covers (iOS README "Chat", "Voice", "Tasks, bots and groups", "Your phone") | Depends on | Status (v0.2.10) |
|---|------|------|------|------|
| 1 | Foundation and chat core | Sign-in (password), socket, sessions list, chat with streaming Markdown, tool steps, approvals, stop, profiles, reconnect | — | Built |
| 2 | Chat complete | Attachments (photo/camera/file, `image.attach_bytes`), quote/react/copy, steer/queue, slash commands, clarify forms, branch/pin/archive/delete/Done, projects, context meter + compress, math/Mermaid/`::preview` HTML (WebView), rich cards: map/place/travel/media/contact/diff/review [~10k cards], offline cache, read sync, full-screen picture viewer | 1 | Built |
| 3 | Notifications and pairing | Notifier plugin pairing (BIP39 words, E2E keys), approval/reply/failure notifications with actions, reply-from-notification | 2 | Built |
| 4 | Voice | Live voice: Gemini Live, Qwen Live, GPT-Live, Grok Live, Local Live; echo cancellation + barge-in (`VOICE_COMMUNICATION` source, AEC); jobs by voice; photo mid-call; calls saved as chats; call bar; dictation (on-device/Hermes/own STT), wake phrase, Read Aloud [~40k] | 1 | Partial — `speak-stream`, live-call tools missing; see [PORT-AUDIT](../PORT-AUDIT.md) gaps |
| 5 | Calls | Hermes calls you: self-managed `ConnectionService` (Telecom), ringtones per bot, auto-answer, speaker start, call a bot from the app | 3, 4 | Partial — incoming Telecom and the parameterised Call a Bot App Action (in-app voice) built, outgoing Telecom calls absent; see [PORT-AUDIT](../PORT-AUDIT.md) |
| 6 | Bots | Bots Home (portraits, categories, drag order, starter faces, animated avatars), Bot Chats, bot model/skills/tools/MCP setup, image generation, @mentions, bot screen (noVNC in WebView, takeover) [~21k] | 2 | Partial — animated avatars missing; MCP flows and Bot Screen extras unverified; see [PORT-AUDIT](../PORT-AUDIT.md) gaps + appendix |
| 7 | Group chats and Multiplayer | Rooms, @mentions, room files, approvals, purpose/notes, lead bot, turn limit, linked rooms with friends' Conduits, invites [~21k] | 6 | Partial — linked-room creation and per-room pictures missing; see [PORT-AUDIT](../PORT-AUDIT.md) gaps |
| 8 | Tasks, jobs, Pulse, files | Kanban board, scheduled jobs (run/edit/mute), Pulse cards, Artifacts browser + Saved, workspace/project folder browser and editor [~25k] | 2 | Partial — workspace Move, Upload, Copy and search missing; Tasks board editor and Scheduled-jobs extras unverified since 2026-12-09; see [PORT-AUDIT](../PORT-AUDIT.md) appendix |
| 9 | Phone features | Share sheet target, home-screen widgets (classic RemoteViews, `launch/LauncherWidget.kt`), app shortcuts + Quick Settings tile + `conduit://new` deep links, Assistant app actions (Siri equivalent), location + place rules + travel times, Health Connect sync, phone tools, multiple / combined dashboards, OAuth browser sign-in, Cloudflare Access, app lock (biometric) | 3 | Partial — Quick Settings tiles (New Chat & Ask about screen), chat indexing (`GET_THING`), Send to Hermes (`CREATE_MESSAGE`), Log to Hermes sealed inbox, Call a Bot (`CREATE_CALL`/`CALL_BOT`/`conduit://widget/v1/call`), and Ask Hermes About Screen (`MediaProjection` capture + waiting-screenshot bridge + Settings setup) are built; combined dashboards absent; `conduit://new` handled at the MainActivity entry, verify vs iOS; see [PORT-AUDIT](../PORT-AUDIT.md) gaps + appendix |

The order was 1 → 2 → 3 first, then the rest. All nine plans are now on master in v0.2.10. The order above is history, not pending work.

## Push transport: decided and shipped

Push ships three ways. The choice lives in `PushTransportResolver` in `app/src/main/java/app/conduit/android/push/PushTransport.kt`. Under Automatic, the app picks Firebase (FCM) when Firebase is set up and a relay URL is configured, else UnifiedPush when a distributor is selected, else Direct Connection.

- **FCM relay fork.** `relay/` in this repo is a fork of the upstream notifier relay. It sends pushes through Firebase Cloud Messaging (HTTP v1) instead of APNs. See `relay/README.md`.
- **UnifiedPush.** Pushes arrive through an installed distributor such as ntfy, NextPush, or Sunup. No Firebase is needed.
- **Direct Connection.** The phone connects straight to the Hermes host. No relay and no Google services are needed, so notifications work with no extra setup.

This section used to list an open A/B decision. That decision is closed: all three paths shipped, and Plan 3 and Plan 5 are no longer blocked on it.

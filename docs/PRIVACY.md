# Conduit for Android: Privacy Policy

*DRAFT, last updated: 2026-12-24. Publisher action required before publishing: review this draft. This is not legal advice, and it is not final until that review is done.*

Conduit for Android ("the app") is an independent, open-source client for a
Hermes server that **you** run or have access to. It is not affiliated with or
endorsed by Nous Research. It is based on Hermes Conduit for iOS by kaishi00 (MIT License).

## What the developer collects

Nothing. The developer runs no server that receives your conversations,
account details or usage data, and the app contains no advertising or analytics
or crash-reporting service.

## Where your data goes

- **Your Hermes server.** You enter the address of your dashboard (for example a
  home or Tailscale address) and sign in. Your messages, attachments, voice
  recordings you choose to send, and your replies travel between the app and
  that server, which is controlled by you or whoever runs it. How that server
  handles data is outside this app's control. Addresses starting with `https://`
  are encrypted in transit; the app also allows `http://` for private networks
  and warns you when an `http://` address is not on a private network.
- **Voice settings Hermes can change.** If your server's Conduit plugin supports it, the app sends the current values of the settings listed under Let Hermes change settings in [FEATURES.md](FEATURES.md), with your phone's model name, so Hermes can explain and change them.
- **Models and providers.** Anything you send is passed on by your Hermes server to the model providers it is configured to use, under their policies. Live voice calls are the exception, see below.
- **Speech.** Dictation uses your phone's own speech recognition service (which
  may be provided by Google or another vendor under their policy) or, if you pick it, your Hermes server. Read Aloud uses your phone's text-to-speech or your Hermes server. If you set Conduit as your default digital assistant, its recognition service delegates to another installed speech recognizer rather than recording on its own; microphone access is still only used when you start a voice conversation.
- **Live voice providers (only if you choose one and allow it).** During a Gemini Live, Qwen Live, GPT-Live or Grok Live call, your microphone audio, the transcript, and the context and tool results Hermes adds go to Google, Alibaba Cloud, OpenAI or xAI, under their terms and privacy policies. Grok Live runs through your Hermes server. The other calls go straight from your phone to the provider, which also sees your IP address: GPT-Live over WebRTC, on the ChatGPT sign-in or OpenAI API key of your Hermes server. After a lost connection, the app sends the recent words of a GPT-Live call through your Hermes server to OpenAI, so that the new session knows them. If you turn on **Use Hermes personality** for GPT-Live, the profile's SOUL.md goes to OpenAI too. A photo you take on a Gemini Live or Qwen Live call goes to that provider too. With a Qwen Token Plan, GPT-Live or Grok Live it goes only to your Hermes server (and to the model providers it uses). The app asks once for each provider before the first call and sends nothing until you tap **Allow**; you can take it back in Settings > Voice.
- **Assistant screen context (only if you turn it on and opt in for a turn).** When Conduit is your default digital assistant, Android may pass the current app's visible text and a screenshot to the assistant session only when **Offer screen context** is on (and you are signed in, unlocked, and not on the lock screen). Unsent captures stay in memory only; nothing is written to disk or sent until you turn on **Screenshot** or **Screen text** for that turn and submit. An opted-in screenshot is then briefly staged as a temporary attachment file (deleted immediately if upload fails) and uploaded to your Hermes server like any other message (and to the model providers it uses). In **extracted screen text**, password/PIN/OTP and payment fields and hidden views are skipped when apps mark their input type or autofill hints, only `http`/`https` URLs are kept, and text is capped at 100,000 characters. **Screenshots are not redacted** and may contain visible sensitive content. Submitted screen text becomes part of the saved conversation and on-device transcript cache and follows normal conversation retention (and the model providers your server uses). Screen context is never offered on the lock screen, and the overlay is disabled by App Lock until you unlock and by the lock-screen policy unless you enable **Allow on lock screen** with App Lock off.

- **Location (only if you turn it on in Settings > Location).** While you talk to Hermes, or when you open the app, Conduit can send your phone's position, at the detail you choose (saved places only, your area, or precise), to the Hermes profile you picked. It is encrypted on your phone before it is sent and goes only to your Hermes server (never to the developer or the notification relay). If you also turn on background sharing at Precise, or Walking past in Pulse, the app asks Android for background location so it can notice when you walk past a kind of shop Pulse asked it to watch while the app is closed; those entries are reported to your Hermes server the same way. You can pause it, choose how long the server keeps it, and delete it from the server in the same screen. Saved places' coordinates stay on your phone.
- **Health data (only if you turn it on in Settings > Health).** Conduit reads the groups you choose (such as steps, heart rate, sleep, workouts, weight — including older history when you choose a history window in that screen) from Health Connect, with your permission in Health Connect, and sends them, encrypted on your phone, to your bound Hermes profile and server only. If you also grant Health Connect's background-read permission (`READ_HEALTH_DATA_IN_BACKGROUND`), a periodic background job syncs new readings for your selected groups roughly every 15 minutes while Conduit is closed (when signed in, unlocked, and all required category read permissions are still granted). It is never sent to the developer, never used for advertising and never sold. Turn it off in the same screen, optionally deleting what the server holds.
- **Conduit for desktop (only when you pair a computer or sign in from one).** The sign-ins you choose, with the Cloudflare Access token and extra headers their proxies need, are encrypted on the sending device for the receiving one, and pass through the mailbox server named in the computer's QR code (chosen by Conduit for desktop, not run by this app's developer). That server cannot read them; it sees your IP address and the time.
- **App logos (Settings > Skills & tools > Connectors, and connect cards in a chat).** The logos of the apps Hermes can connect load from the address in the app catalog, or from `logos.composio.dev`. That server sees your IP address and which logos were asked for, never your sign-in or conversations.
- **App updates (GitHub Releases).** To check for newer Android releases, Conduit sends HTTPS requests to GitHub (`api.github.com`, `github.com`, and `*.githubusercontent.com` asset hosts, for `Hermes-Conduit-Android/conduit-android`). No personal account or conversation data is sent — only standard HTTP request metadata (such as your IP address and app version). You can configure auto-updates, Wi-Fi-only downloads, and the Stable / Pre-release channel in **Settings > Updates**.

## Stored on your device

Your sign-in credentials (in Android Keystore-protected storage), saved chat
lists and copies of recent conversations, your settings (including the
device-local default-assistant choices), and pictures you chose
for bots. This is kept so the app opens quickly and is excluded from cloud
backup. Unsent assistant screen context and screenshots stay in memory only (apart from a temporary staged attachment when you opt in and submit a screenshot, deleted if upload fails). Submitted screen text becomes part of the saved conversation and transcript cache and follows normal conversation retention. You can erase saved chats under **Settings > Help & privacy > Delete
Saved Chats**, sign out of a dashboard to remove its credentials, or uninstall
the app to remove everything. **Extra headers** you set for a reverse proxy
are stored encrypted too, but signing out keeps them: they are deleted when
you remove the dashboard, unless another saved dashboard is on the same server.
The last list from **Passwords & logins** (labels, sites and login names, never
a password, card number or address) is kept with your saved chats and erased
with them.
**Chat categories**, their names and which chats are in them, also stay on the
phone after you sign out and are deleted when you remove the dashboard.
So is the order you set with **Reorder pinned chats** (chat ids, no text).
The category display choice and the names used to remember open folders
and folded sections stay on this phone across dashboards and never sync.
So does the order you give the sections in **Places**.

## Notifications

If you turn on notifications, you pick how they reach the phone in **Settings > Notifications**. There are three ways, and the developer operates none of them and receives nothing from any of them:

- **Firebase (FCM) via your relay.** The app registers an anonymous Firebase Cloud Messaging token with the notification relay you pair it with — your own instance of a relay you run yourself. When pairing encryption is set up, notification contents are encrypted on your Hermes server so that the relay and Google cannot read them; pairings or hosts without that encryption send plaintext notifications, which the relay and Google can read. The relay and Google see that a notification was sent and its timing.
- **UnifiedPush via a distributor app you choose** (such as ntfy, NextPush or Sunup). You install and pick the distributor, and the app registers the endpoint that distributor issues with your relay — so UnifiedPush delivery also needs a relay URL set; until both the distributor endpoint and a relay URL are ready, Direct Connection covers delivery instead. The distributor sees that endpoint and when pushes are sent to it, and how it handles payloads follows its own privacy policy. When pairing encryption is set up, notification contents are sealed on your Hermes server before they are sent, as with FCM above.
- **Direct Connection straight to your Hermes host.** No relay and no Google services are involved. The app connects directly to your Hermes server: when live background connection is on, a foreground service can keep that connection live in the background (with its persistent notification) so replies, Bot Chat updates, approvals, questions, calls, Pulse and rooms can arrive promptly; the service never starts while the app is already backgrounded, so opening the app may be needed first, and a periodic background poller checks again roughly every 15 minutes if the service is not running. Direct Connection is restored after a reboot or an app update. Everything travels only between your phone and your Hermes server, at the cost of the app working in the background.

The default, **Automatic**, uses FCM only when Firebase is present on the phone *and* you have set a relay URL; otherwise it uses UnifiedPush if you have chosen a distributor; otherwise it uses Direct Connection, so notifications work without a relay or Firebase from day one. Turn notifications off in Settings > Notifications to stop delivery and delete the registration.

## Permissions

- **Internet / network state:** to reach your server.
- **Microphone:** only when you use dictation, voice conversation, or the default assistant's voice overlay, or tap the assistant's floating bubble to talk, or if you turn on **Listen while locked** for the wake phrase.
- **Microphone in the background (`FOREGROUND_SERVICE_MICROPHONE`):** declared for all installs; used only for two things. After you tap the assistant's floating bubble, so it can hear you while another app is open: it listens for one turn and stops when you finish speaking, tap again, close the bubble, or the screen turns off or locks. The ring around the bubble shows when it listens, and Android shows its own microphone indicator (Android 12 and newer). And for the wake phrase with the screen off or the phone locked, if you turn on **Listen while locked** (off by default) and Conduit is your default digital assistant: the phone itself listens for the phrase, no sound leaves it or is saved, and a notification with a Stop button shows all the while. After the phrase the phone asks to be unlocked before a conversation starts.
- **Audio settings (`MODIFY_AUDIO_SETTINGS`):** granted at install; used only during a Classic or GPT-Live call, to play it through the loudspeaker or a headset instead of the earpiece, or through the earpiece if you choose that in Classic.
- **Default digital assistant (`BIND_VOICE_INTERACTION`):** declared on Conduit's assistant services so Android's digital-assistant role can bind them; selected only when you choose Conduit as the Digital assistant app. This is not a device permission the user grants and does not grant Conduit access to your screen or microphone by itself. On the lock screen the overlay appears only if you turn on **Allow on lock screen** and App Lock is off; otherwise Keyguard is dismissed first.
- **Notifications:** to show alerts if you enable them.
- **Background service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_REMOTE_MESSAGING`):** declared for all installs; used only for Direct Connection when you enable it, so the app can keep its direct connection to your Hermes server alive in the background (with a persistent notification) and show replies and calls promptly, without a relay or Google services.
- **Media playback service (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`):** declared for all installs; used only while a reply you asked for is being read aloud or is on its way, so it carries on with the phone locked or another app open. Its media controls show the bot's name, or "Read Aloud", and never the reply. The microphone stays off while the assistant is out of sight, unless you tap its floating bubble to talk or turned on **Listen while locked** (above).
- **Display over other apps (`SYSTEM_ALERT_WINDOW`):** declared for all installs; off until you turn on **Floating bubble** and allow it in Android's settings. Used only for the assistant's bubble, which shows the bot's picture and whether it is listening, thinking, speaking or needs you, never the reply. It doesn't read other apps' screens.
- **Restart after reboot (`RECEIVE_BOOT_COMPLETED`):** declared for all installs; used only to restore Direct Connection notifications after the phone restarts or the app is updated.
- **Calls from Hermes (`MANAGE_OWN_CALLS`, `USE_FULL_SCREEN_INTENT`):** declared for all installs; used only if you use calls from Hermes (Settings > Calls from Hermes). `MANAGE_OWN_CALLS` lets Conduit handle a call from Hermes as a real phone call of its own through Android's call system; `USE_FULL_SCREEN_INTENT` lets an incoming Hermes call ring full-screen when Android grants full-screen intent (which it may refuse, e.g. on Android 14+), so you can see and answer it. Ringing alone leaves the microphone off. An Answer uses a single-use token to open voice in the matching chat once the phone is unlocked and App Lock allows access. Voice requires microphone permission.
- **Location (approximate and precise):** only after you turn on Settings > Location. The background-location permission is asked for only when background sharing at Precise (or Pulse Walking past) is on, so geofences can report shops you walk past; nothing is tracked while those are off.
- **Health Connect (read only, per group, plus optional history and background read):** only after you turn on Settings > Health and allow each in Health Connect. `READ_HEALTH_DATA_HISTORY` backs history windows older than 30 days, and `READ_HEALTH_DATA_IN_BACKGROUND` backs optional periodic background sync while Conduit is closed.
- **Camera:** in a chat, the app opens your phone's camera app to take a picture. The Camera button on a voice call uses the camera directly, only while its screen is open; a photo goes nowhere until you tap **Use**. The QR scanner of the sign-in screen and Pair a Computer uses the camera on-device to read a code you point it at; its images never leave the phone.
- **Install unknown apps (`REQUEST_INSTALL_PACKAGES`):** used only when you install a verified GitHub Release update downloaded by Conduit (Settings > Updates).

## Children

The app is not directed to children under 13 and does not knowingly collect data from them.

## Changes and contact

Changes are published in this file in the project repository, with the date above.
Questions: join the project Discord server at https://discord.gg/JCJCSqnktV and ask staff directly there, or open an issue at https://github.com/twbluenaxela/conduit-android/issues.

# Play Console declarations — ready-to-paste answers

Prepared 2026-12-10, updated 2026-12-17 for the default digital assistant, against the merged manifest and consent copy in code.
Bracketed `[FILL]` items are publisher-only (demo credentials, video
uploads). Re-check the merged-release manifest before submitting if
permissions change.

## 1. Sensitive permission declarations

### Background location (`ACCESS_BACKGROUND_LOCATION`)

**Core feature.** Conduit can watch, in the background, for the kinds of
shops Pulse asked the phone to watch ("Walking past", Settings > Pulse),
and — when the user turns on background sharing at Precise in
Settings > Location — report the phone's position while the app is
closed. Entries go only to the user's own Hermes server, sealed end to
end. Nothing is requested or sent while these are off.

**Prominent disclosure (shown before the system permission dialog).**
Turning a location layer on first shows, word for word:

> Conduit sends your location, at the detail you choose, to the %s profile
> on %s, sealed end to end. It never goes through Conduit's notification
> relay, and Conduit's developer can't see it.

Background location is then requested through Android's app-settings
detour (the only path Android 11+ allows). The Walking past switch in
Settings > Pulse carries its own explanatory copy before enabling.
Screenshots for the declaration: [FILL: consent dialog, Settings >
Location with Precise + background on, Pulse Walking past switch on,
system "Allow all the time" dialog].

**Demo video:** [FILL: screen-record enabling Location → Precise →
background opt-in → system permission → walking past a watched shop →
entry appearing in the Hermes chat]. No video, no approval — record it
before submitting.

If the video or review is a problem, the v1 alternative is removing
`ACCESS_BACKGROUND_LOCATION` and the Walking past feature; foreground
location (coarse/fine) needs no declaration.

### Health Connect (`android.permission.health.READ_*`, 24 permissions)

**Declaration data types** (each is read only for the groups the user
turns on in Settings > Health, after the in-app consent below *and*
Health Connect's own per-group permission):

- Steps, floors climbed, distance, active calories burned (Activity)
- Heart rate, resting heart rate, heart-rate variability, blood
  pressure, oxygen saturation, respiratory rate, VO2 max,
  body/basal temperature, blood glucose, hydration, nutrition
  (Heart / Vitals / Fitness)
- Sleep stages and sessions (Sleep)
- Exercise sessions / workouts (Workouts)
- Weight, height, body fat, lean body mass (Body measurements)
- `READ_HEALTH_DATA_HISTORY`: backs the user-chosen history window
  (e.g. "last 365 days") in Settings > Health > History.
- `READ_HEALTH_DATA_IN_BACKGROUND`: lets the periodic `JobScheduler`
  sync in Settings > Health deliver new readings while Conduit is
  closed.

**Prominent disclosure (before any Health Connect prompt):**

> Conduit sends the health data you chose to the %s profile on %s, sealed
> end to end. It never goes through Conduit's notification relay, and
> Conduit's developer can't see it.

**Use:** sent only to the user's own Hermes server, encrypted on-device
(ChaCha20-Poly1305) before upload. Never sold, never ads, never to the
developer (there is no developer server). Off-switch in the same screen,
with optional server-side deletion. Reviewers can verify the permission
list at Health Connect → ViewPermissionUsageActivity, which opens
Conduit.

### Full-screen intent (`USE_FULL_SCREEN_INTENT`)

**Core calling feature.** Hermes can call the user; Conduit rings through
a self-managed Telecom `ConnectionService` with a CallStyle
notification. The full-screen intent is used only to show that incoming
call UI over the lock screen. It is never used for advertising or
promotion. **Demo video:** [FILL: Settings > Calls from Hermes → Test
call with the screen locked → call UI appears → answer from lock screen
→ voice conversation]. If the calling-app exception is refused, remove
the permission for v1 (calls then arrive as heads-up notifications).

### Media playback foreground service (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`)

**Use:** speaking a reply the user asked for. When the user leaves the
assistant or locks the phone while Hermes is answering, the answer is
read aloud with Android's media controls (**Pause**, **Stop**). The
service starts only after the user's own question or tap on Read Aloud,
and it ends when the reply does, when the chat needs the user, or after
ten minutes without an answer. It records nothing. **Demo video:** [FILL:
ask the assistant a question → lock the phone → pause and stop the reply
on the lock screen].

### Microphone foreground service (`FOREGROUND_SERVICE_MICROPHONE`)

**Use:** talking to the assistant from its floating bubble. The bubble is
off by default. When the user taps it over another app, the service starts,
one spoken turn is heard and sent to the user's own Hermes server, and the
service stops with the microphone: when the user finishes speaking, taps
again, closes the bubble or locks the phone. It never starts without a tap.
**Second use:** the wake phrase with the screen off or the phone locked, off
by default. It runs only if the user turns on **Listen while locked** and has
made Conduit the phone's digital assistant. The phone itself listens for the
user's phrase; no sound is sent or saved. A notification with **Stop** shows
the whole time, and by default it listens only while charging.
**Demo video:** [FILL: leave an assistant chat → open another app → tap the
bubble → ask a question → the ring shows it listening, then hear the
answer. Then: add a wake phrase →
turn on Listen while locked → connect a charger → lock the phone → the notification
→ say the phrase → unlock → the assistant listens].

### Display over other apps (`SYSTEM_ALERT_WINDOW`)

**Use:** an optional floating bubble that brings the assistant's chat back
after the user leaves it. It is off by default. The user turns on
**Floating bubble**, reads why the permission is needed and allows it on
Android's own screen. The bubble is 64 dp, shows the bot's picture and its
status, appears only after the user leaves an assistant chat, and goes
when it is held or dragged to the bottom. A tap talks to the assistant. It shows no ads and no message
text, and covers nothing else. Everything else works
without the permission.

## 2. Data safety form

The developer operates no server and collects nothing. Everything below
goes only to infrastructure the **user** configures (their Hermes server,
optionally their own notification relay).

| Data type | Collected by developer | Shared with user's own server/relay | Encrypted in transit | Optional / user-initiated |
| --- | --- | --- | --- | --- |
| Precise location | No | Yes — the Hermes profile and host the user picked (sealed end to end before upload) | Yes (TLS; sealed payload) | Yes — Settings > Location off by default |
| Approximate location | No | Yes, same destination, at the precision the user chose | Yes | Yes |
| Health data (per groups above) | No | Yes — user's Hermes server only, sealed end to end | Yes | Yes — per-group opt-in, off by default |
| Messages / user-generated content | No | Yes — the user's Hermes server; model providers it is configured with (its own policies apply) | Yes for HTTPS dashboards; `http://` only for private/LAN/Tailscale addresses with an in-app warning | Yes — only when the user sends |
| Voice recordings | No | Yes — user's Hermes server speech service or phone recognizer, only when the user uses dictation/voice | Yes (same rule) | Yes |
| Screen context (screen text / screenshot from Android assist) | No | Yes — the user's Hermes server (and model providers it is configured with; its own policies apply), only after the user enables **Offer screen context** and opts in per turn; unsent captures stay in RAM only, submitted screen text enters normal conversation history/cache | Yes (same rule) | Yes — off by default, opt-in per turn |
| Device or other IDs (FCM token) | No | Yes — Google Firebase and the notification relay **the user pairs** (their own instance), only when notifications are turned on | Yes | Yes |
| Personal info / account | No | Dashboard username/password are sent only to the user's own dashboard for sign-in | Yes (same rule) | Yes |

- **Data deletion:** in-app path — Settings > Help & privacy > Delete
  Saved Chats removes on-device copies; sign-out/removing a dashboard
  deletes its saved sign-in; uninstall removes everything. Server-side
  data lives on the user's own Hermes and is deleted there (Settings >
  Location/Health offer server-side deletion of what was synced).
- **Ads ID:** the app has no advertising code. Before submitting, verify
  the merged release manifest doesn't pull `AD_ID` in via Firebase /
  Play Services and declare accordingly (see PLAY-RELEASE §5).

The default digital assistant feature adds **no new dangerous permissions**.
It reuses `RECORD_AUDIO` only when the user starts a voice conversation and
declares the system-role bind permission (`BIND_VOICE_INTERACTION`) on its
assistant services. Unsent screen text and screenshots from Android's assist
framework are RAM-only (and collection is skipped unless **Offer screen
context** is on while signed in and unlocked). Password, OTP, payment, and
hidden nodes are skipped in extracted screen text when apps mark them;
screenshots are **not redacted** and may show visible sensitive content.
Submitted screen text enters normal conversation history and the on-device
transcript cache, and opted-in captures are sent only after the user opts in per
turn; lock-screen use is off by default and disabled under App Lock.

## 3. Content rating (IARC) — suggested answers

- Violence / sexual content / profanity / controlled substances /
  gambling: **None** built in.
- User-generated content: **Yes** (chat messages to the user's own AI
  server; AI replies are generated by the user's server/models).
- Shares user's location with other users: **No** (only to the user's
  own server, never between users).
- Digital purchases / subscriptions: **No**. Ads: **No**.

## 4. App access — reviewer instructions (template)

> Conduit is a client for a self-hosted Hermes dashboard; there is no
> developer server and no demo account inside the app. Use the throwaway
> review dashboard below:
>
> - URL: `[FILL: https://…]`
> - Username: `[FILL]` · Password: `[FILL]`
>
> Steps: open the app → the dashboard is prefilled → Connect → sign in →
> chats list loads. To see Pulse, open the Pulse tab. Calls: Settings >
> Calls from Hermes > Test call. Location/Health are off by default and
> stay off unless you turn them on (this review build's demo host accepts
> sealed uploads; declining is fine — the app works fully without them).
>
> Digital assistant: Settings > Voice > Digital assistant shows the current
> default-assistant status, **Set as default assistant**, **Open assistant
> settings**, and **Try assistant overlay**. Screen context is off by default;
> even when enabled it is only offered as opt-in chips per turn; password, OTP,
> payment, and hidden views are skipped in extracted screen text when apps mark
> them, while screenshots are not redacted and may show visible sensitive content.

## 5. Target audience & category declarations

- Target audience: **18+** (not directed at children).
- Ads: **No**. Government app: **No**. Financial features: **No**.
  Health app: **Yes** — see the Health declaration in §1 (the app is not
  a medical device and provides no medical advice; it syncs the user's
  own Health Connect data to their own server).
- News app: **No**. COVID-19 features: **No**.
- Accessibility: icon content descriptions are localized; the app
  follows system font scaling.

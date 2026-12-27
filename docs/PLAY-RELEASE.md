# Publishing Conduit on Google Play

A beginner's checklist. Items marked **YOU** can only be done by the person
publishing (account, payment, identity). Items marked **REPO** are already
handled, or prepared, in this repository.

Last researched: 2026-12-09. Google changes these rules often, so each step
links to Google's own page. If something here disagrees with Play Console,
trust Play Console.

> **Status:** `master` builds — v0.2.10, `versionCode` 14, `compileSdk`/
> `targetSdk` 36 in `app/build.gradle.kts`. Still build on your PC before a
> release (`./gradlew :app:assembleDebug`, then `:app:bundleRelease`).

> **Pre-publish blockers (clear before the first upload):**
> 1. `docs/PRIVACY.md` contact now points to the project Discord server.
>    Finish the legal review its header calls for before the first upload.
> 2. `docs/play/DECLARATIONS.md` still has `[FILL]` placeholders (reviewer
>    dashboard credentials, consent screenshots, demo videos): fill every
>    one before submitting.
> 3. `docs/play/assets/screenshots/03-setup-access.png` is byte-identical
>    to `02-setup-dashboard.png`: recapture the real setup-access screen
>    before uploading to Play Console.

---

## 0. Decisions to make before anything is uploaded

These cannot be undone once the first bundle is uploaded.

### 0.1 The applicationId (package name) is permanent

**Decided 2026-12-10: keep `app.conduit.android` (Option B below).** The
owner confirmed signing and releasing under the current id, so there is no
rename and no Firebase re-registration (the existing Firebase Android app
is already registered under this id, as are `RelayClient.BUNDLE_ID` and
the relay's `APNS_TOPIC`).

The id is today `app.conduit.android` (`app/build.gradle.kts`). Once an app is
uploaded to Play under an id, that id can never change or be reused. It also
appears in: the relay's `bundle_id` check (`RelayClient.BUNDLE_ID`), the relay's
`APNS_TOPIC`, and the Firebase Android app you register.

| Option | Id | Notes |
| --- | --- | --- |
| A | `io.github.twbluenaxela.conduit` | Reverse-domain of a namespace you actually own (your GitHub account), the usual convention for projects with no own domain. Cannot collide with the iOS creator's bundle id or anyone else's. |
| B | `app.conduit.android` (keep) | Zero code change, but `conduit.app` is a domain nobody here owns; someone else could claim the namespace and it reads as an official id. Works, but weaker. |
| C | your own domain, reversed (e.g. `com.yourname.conduit`) | Best if you buy a domain, which you also need for a nicer privacy policy URL. |

**No rename is planned.** For the record, switching to option A or C would
have meant all of these changing together (one small follow-up PR, then a
PC build) — only relevant if this decision is ever revisited before the
first upload:
1. `applicationId` in `app/build.gradle.kts` (leave `namespace` as it is, so no
   Kotlin packages move).
2. `RelayClient.BUNDLE_ID` and the relay's `APNS_TOPIC`.
3. A new Android app in Firebase with the new package name, and a fresh
   `google-services.json` (git-excluded, see below).
4. Anyone already paired with a relay re-registers (old installs keep the old id).

### 0.2 Push notifications work differently once the app is public (important)

The app now ships **three transports** (see `PushTransportPreference` /
`ActivePushTransport` in `app/src/main/java/app/conduit/android/push/PushTransport.kt`),
chosen per device with an Automatic default (`PushTransportResolver`):

1. **Firebase (FCM)** — instant, low-power delivery through Firebase Cloud
   Messaging and a push relay **the user runs themselves** (their own relay
   fork/instance with their own Firebase project). Automatic mode uses FCM
   only when Firebase is configured (in the build, or on the phone in
   Settings > Notifications) **and** the user has entered a relay URL. A
   build can contain only **one** `google-services.json`, and only relays
   tied to that one project can push to its FCM tokens, so users with their
   own relay enter their own Firebase settings, which win over the build's.
   A Play build without `google-services.json` still compiles; Automatic
   mode then selects FCM only on phones with their own Firebase settings
   (an explicit FCM preference still resolves to FCM).
2. **UnifiedPush** — delivery through an installed UnifiedPush distributor
   app (e.g. ntfy, NextPush, Sunup). Needs no Firebase config in the build
   and no developer-run server, but the endpoint only registers with the
   user's relay once a relay URL is set; until then Direct Connection
   covers delivery.
3. **Direct Connection** — connects straight to the user's own Hermes host
   for replies, Bot Chat, approvals, questions, calls, Pulse and rooms,
   with **no relay and no Google services needed**. Automatic mode falls
   back to Direct Connection, so notifications work on day one with zero
   relay URL and zero Firebase configuration.

This replaces the old plan of "ship without FCM push, notifications only
while the app is connected": Direct Connection (and UnifiedPush) deliver
without Firebase, so a Play build does not need a shared developer-hosted
relay. If you ever host one shared relay anyway, notification payloads are
still end-to-end encrypted when pairing encryption is set up (pairings
without it send plaintext), but you then run a service and the privacy
policy and Data safety form must say so. The draft in `docs/PRIVACY.md`
must describe whichever transports the Play build enables (today its
Notifications section covers all three transports: FCM/relay,
UnifiedPush, and Direct Connection).

Recommendation: ship the three transports as-is. The Automatic default
(FCM when configured with a relay, else UnifiedPush, else Direct
Connection) needs no Play-specific push decision; just confirm a build
without `google-services.json` still delivers via Direct Connection.

### 0.3 Naming, artwork and permission from the creator

- The iOS app is MIT licensed, so the code may be reused and published; the
  copyright notice must be kept (done, see section 6).
- **Name:** "Hermes Conduit" is the iOS app's name and "Hermes" belongs to Nous
  Research. Use a distinct store title (suggestions in `docs/play/STORE-LISTING.md`)
  and keep the not-affiliated disclaimer.
- **Artwork:** MIT covers code, not necessarily the mascots (Conduit-chan,
  Mira, Piko, Riri) or the iOS app icon. The creator advised (2026-12-10)
  not to use his icon for Play ("people hate anime around here"), so the
  Android launcher and notification icons show an original character made
  for Android (generated 2026-12-10, in `docs/play/assets/`; the launcher
  uses the minimalist variant, the detailed portrait appears only in the
  store banner), and no crew artwork ships in the app or store assets.
  Screenshots therefore show no crew artwork either. (Pictures a user sets
  for their own bots on their own Hermes are their server's data, fetched
  at runtime — never bundled.)
- **Takeover permission: confirmed.** The creator confirmed (2026-12-10)
  that this Android port may take over the Play Store release completely
  and publish on Play. The artwork guidance above still stands (his icon
  stays out), and the credit-name string is still open (section 6).

---

## 1. Create the developer account (YOU)

1. Sign in with the Google account that will own the app long-term (use a
   dedicated one, not an account you may lose). Turn on 2-Step Verification.
2. Go to https://play.google.com/console/signup and choose **Personal**
   (Organization needs a D-U-N-S number and a verified website; skip unless you
   have a registered business).
3. Pay the one-time registration fee (**USD 25** at the time of writing; no
   yearly fee) with a card.
4. Verify your identity: legal name, address, a government ID, and a phone
   number and email. Google may take days. Your developer name and contact
   email are shown publicly on the listing.
5. Verify your phone via the Play Console mobile app on an Android device when asked.

Google's pages: [create an account](https://support.google.com/googleplay/android-developer/answer/10788890),
[sign-up](https://play.google.com/console/signup).

## 2. The new-account testing rule (YOU, takes at least 2 weeks)

Personal accounts created after 13 Nov 2023 cannot publish straight away.
You must run a **closed test with at least 12 testers opted in for 14
consecutive days**, then press **Apply for production** on the dashboard
(about three short questionnaires; Google usually answers within 7 days).
A tester who leaves and rejoins resets the 14 days.

How to do it:
1. Play Console -> your app -> Testing -> Closed testing -> create a track.
2. Upload your signed bundle (section 4) to that track.
3. Add testers by email list or a Google Group; send them the opt-in link.
   Ask 15 or more people, so 12 stay in. They must install the app from Play.
4. Keep them opted in 14 days. Ask them to actually open the app.

Source: [Google's testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465).

## 3. Create the app in Play Console (YOU)

Play Console -> Create app. Pick: default language, **App** (not game),
**Free**. (Free apps cannot be turned into paid ones later.) Accept the
declarations. Then complete everything under Dashboard -> "Set up your app":

| Item | What to answer |
| --- | --- |
| Privacy policy | Public URL of `docs/PRIVACY.md` (see section 5) |
| App access | The app needs a Hermes server to do anything. Choose "All or some functionality is restricted" and give reviewers a demo dashboard URL and login (a throwaway Hermes install), or they will reject for "cannot test". |
| Ads | No ads |
| Content rating | IARC questionnaire. Chat client for the user's own AI server, no built-in violence/sex/etc. Answer user-generated/AI-generated content honestly (AI replies are produced by the user's own server). |
| Target audience | 18+ (or 13+); not for children |
| Data safety | See section 5 |
| Government / financial / health apps | Yes (Health Connect, see §5.1; no government or financial features) |
| News app, COVID, etc. | No |
| **Full-screen intent** | The manifest declares `USE_FULL_SCREEN_INTENT` for incoming calls from Hermes. Play only grants it automatically to calling and alarm apps; a "chat app with calls" may be refused. Calls now ring through a self-managed `ConnectionService` (the calling-app shape, which strengthens the declaration), but the Android 14+ grant flow is still unverified on a device. On the App content page declare the call feature honestly with a demo video, or remove the permission for v1 (calls then show as a normal heads-up notification). Decide before submitting; it is a one-line change in `AndroidManifest.xml`. |
| **App self-updater (`REQUEST_INSTALL_PACKAGES`)** | **Strip before first Play upload** (including Closed Testing). Pre-Play GitHub builds use `REQUEST_INSTALL_PACKAGES` and `app.conduit.android.update` to download and install signed GitHub Releases. Google Play forbids self-updating APKs and restricts `REQUEST_INSTALL_PACKAGES`; split into `github` vs `play` Gradle flavors so the Play bundle omits both. **Not yet implemented:** `app/build.gradle.kts` has no `productFlavors` today (single flavor, manifest declares `REQUEST_INSTALL_PACKAGES`), so the flavor split must be added before the first Play upload. |
| Permissions note | `RECORD_AUDIO` (dictation), `POST_NOTIFICATIONS`: no declaration form, but explain in the description. |
| Cleartext HTTP | `cleartextTrafficPermitted="true"` in `res/xml/network_security_config.xml` is needed because home/Tailscale dashboards are `http://`. The app warns for non-private http addresses. Keep, and mention in the reviewer notes. |
| User-installed certificates | The same file trusts the certificates people installed in Android's Settings, as browsers do, for dashboards with their own certificate authority. The app never installs or accepts one itself (`data/ServerCertificate.kt` only reads what a server presents and refuses every one). Mention in the reviewer notes. |

## 4. Build and sign the release bundle (REPO + YOU)

Google Play needs an **Android App Bundle (.aab)**, not an APK.

### 4.1 Create your upload key (YOU, once, never lose it)

Run on your PC (JDK 17 includes `keytool`). Choose long passwords and store the
keystore file and passwords in a password manager and a backup. **Never commit
them.** `.gitignore` already excludes `*.jks`, `*.keystore` and
`keystore.properties`.

```bash
keytool -genkeypair -v -keystore conduit-upload.jks -alias conduit-upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

Create `keystore.properties` in the repo root (git-excluded):

```properties
storeFile=conduit-upload.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=conduit-upload
keyPassword=YOUR_KEY_PASSWORD
```

### 4.2 Build

```bash
./gradlew :app:bundleRelease
# result: app/build/outputs/bundle/release/app-release.aab
```

`app/build.gradle.kts` (REPO) signs the release build with that file when it
exists, and leaves it unsigned otherwise, so nothing breaks without it.
Shrinking (R8) is **off** for the first release on purpose; turn it on later
only after testing a minified build (kotlinx.serialization, Tink and Firebase
need keep rules).

### 4.3 Play App Signing (YOU)

On first upload Play Console enrolls you in **Play App Signing**. Accept the
default: Google keeps the real app-signing key; the key you made in 4.1 is only
your *upload key*. If you ever lose the upload key you can ask Google to reset
it (that is the main benefit). Do not skip this.

### 4.4 Version numbers

Every upload needs a bigger `versionCode` than the last.
`app/build.gradle.kts` is currently at `versionCode` 14 (`versionName`
0.2.10). Play requires `versionCode` to increase **monotonically**: never
reuse or lower it, and bump it for every upload — including each Closed
Testing build. `versionName` is the text users see.

### 4.5 Target API level

New apps and updates must target **Android 16 (API 36)** from 31 Aug 2026
([Google](https://developer.android.com/google/play/requirements/target-sdk)).
`compileSdk`/`targetSdk` were raised from 35 to 36 and master now builds on
API 36 (`app/build.gradle.kts`). Still check behaviour changes on-device
(edge-to-edge is already enforced; on large screens orientation/resizability
locks are ignored). Also keep Android Gradle Plugin new enough for API 36
(8.13.2 is).

## 5. Privacy policy, Data safety, store listing

- **Privacy policy:** a draft is in [`PRIVACY.md`](PRIVACY.md). Contact there
  points to the project Discord server. Choose the push paragraph for the
  option picked in 0.2, and review it. It must be a public web page (not a
  PDF) with a valid https certificate. The simplest free host is GitHub itself:
  `https://github.com/twbluenaxela/conduit-android/blob/master/docs/PRIVACY.md`
  (this is what the in-app Help & privacy page links to). GitHub Pages is
  prettier; change `PRIVACY_URL` in `SettingsInfoScreens.kt` if you move it.
- **Data safety form:** answers below follow what the app does. Re-check against
  the form's wording, and against the push option you chose.

| Question | Suggested answer |
| --- | --- |
| Does the app collect or share user data? | The developer collects nothing: there is no developer server. Conversations go from the phone to a server the **user** configures. If the user pairs a notification relay (their own instance), also declare "Device or other IDs" (the FCM token registered with that relay) and note payloads are end-to-end encrypted when pairing encryption is set up (otherwise plaintext). |
| Data encrypted in transit | Yes for https; the user may choose plain http on a private network (say so in the policy) |
| App updates | The in-app update checker (`app/src/main/java/app/conduit/android/update/`) sends HTTPS requests to GitHub (`api.github.com` for the release lookup, `github.com` and `*.githubusercontent.com` hosts for the APK download, for `Hermes-Conduit-Android/conduit-android`). No personal account or conversation data is sent — only standard HTTP request metadata such as IP address and app version. Disclosed in `docs/PRIVACY.md` under "App updates (GitHub Releases)"; note the Play build will need to strip this updater before upload (section 3; not yet implemented). |
| Way to request data deletion | In-app "Delete Saved Chats", sign out removes credentials; uninstall removes everything. Provide the privacy-policy URL as the deletion info. |
| Credentials | Stored on-device in Android Keystore-encrypted storage |
| Permissions | Internet/network state; microphone (dictation, voice); notifications; location including background (`ACCESS_COARSE`/`FINE`/`BACKGROUND_LOCATION`, §5.1); Health Connect read-only (24 `READ_*` permissions including `READ_HEALTH_DATA_IN_BACKGROUND`, per-group opt-in, §5.1); camera (QR sign-in on-device; composer uses the system camera app); foreground service (`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_REMOTE_MESSAGING`) for Direct Connection, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` for spoken replies, and `FOREGROUND_SERVICE_MICROPHONE` for talking to the assistant's bubble and for the wake phrase on a locked phone, off by default ([declarations](play/DECLARATIONS.md)); display over other apps (`SYSTEM_ALERT_WINDOW`) for the optional assistant bubble, off by default; `RECEIVE_BOOT_COMPLETED` (restores Direct Connection after reboot/update); self-managed calls (`MANAGE_OWN_CALLS`) + full-screen intent (`USE_FULL_SCREEN_INTENT`, §3); `REQUEST_INSTALL_PACKAGES` on GitHub builds only (strip for Play, §3) |

### 5.1 Location and health: Play's sensitive-permission rules (read before the first upload)

Settings > Location and Settings > Health send data to the user's own Hermes server,
sealed end to end, only after the user turns each on. Play treats both as sensitive.
Ready-to-paste declaration text (background location, Health, full-screen intent,
Data safety, content rating, reviewer access) lives in
[`play/DECLARATIONS.md`](play/DECLARATIONS.md); this section keeps the reasoning.

- **Location (foreground, plus opted-in background).** The manifest declares
  `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` and
  `ACCESS_BACKGROUND_LOCATION`. Background location exists for one job:
  Pulse Walking past geofences (PR #57), asked for only when background
  sharing at Precise (or Walking past) is on. Play requires a separate
  background-location declaration with prominent disclosure and a demo
  video of the opt-in flow — **file it before submitting**, or remove the
  permission and the feature for v1. The privacy policy already discloses
  the background use; keep the two in step.
  In Play Console > App content, answer the Data safety form "Approximate location" and
  "Precise location": **collected: no** is wrong if the developer's own server received it;
  here it goes only to the server the user entered, so declare it as **shared with the
  user's own server, optional, user-initiated**, and say so in the privacy policy.
- **Health Connect.** Play requires a **Health apps declaration** (App content) for any app
  reading Health Connect, and a reviewer checks that the declared data types match the
  manifest's `android.permission.health.READ_*` list: remove any permission the app does
  not use before uploading. The privacy policy must say what health data is read and why
  (see `PRIVACY.md`); Health Connect shows it from `ViewPermissionUsageActivity`, which
  opens Conduit. Health data may not be used for ads or sold; this app does neither.
  `READ_HEALTH_DATA_HISTORY` (reads older than 30 days) is the one most often questioned:
  it backs Settings > Health > History, so name that in the declaration.
  `READ_HEALTH_DATA_IN_BACKGROUND` backs the optional periodic background sync in Settings >
  Health so new readings reach the user's host while Conduit is closed; name it as well.
- Both are **opt-in with a consent dialog** before anything is requested, which is what
  Play's "prominent disclosure" wants. Keep the dialog wording
  (`HealthSettingsText.consent`, `LocationSettingsText.consent`) when you change the screens.
- Testers: Play's closed test (section 2) must be able to turn these on; a Hermes host with
  the Conduit plugin is needed to see them work.

- **Store listing text:** drafts in [`play/STORE-LISTING.md`](play/STORE-LISTING.md).
- **Assets (YOU make these):** app icon 512x512 PNG (your own artwork), feature
  graphic 1024x500, 2-8 phone screenshots (no crew artwork unless permitted).
  Limits: name 30 characters, short description 80, full description 4000.
  [Google's asset page](https://support.google.com/googleplay/android-developer/answer/9859152).

## 6. License notices (REPO)

- `NOTICE.md` keeps the MIT notice for the iOS code (required: the copyright
  and permission notice must travel with copies) and the Lucide ISC notice.
- Help & privacy now has an **Open source** section that names the iOS project and
  links to NOTICE.md, plus a link to the iOS repo.
- The in-app disclaimer matches iOS's current credit wording:
  "© 2026 Hermes Conduit." The MIT LICENSE of the iOS repo names `kaishi00`;
  takeover permission is confirmed (section 0.3).
- Library licenses (Apache 2.0 etc.) are summarized there. For a full generated
  list later, add the `com.google.android.gms.oss-licenses-plugin`.

## 7. Release steps in order

1. (Decisions) section 0 mostly done: id decided (`app.conduit.android`),
   creator takeover permission granted, artwork is original. Still open
   there: the store title pick and the credit-name string (section 6).
   Also clear the three pre-publish blockers listed at the top of this
   file (`PRIVACY.md` legal review, `DECLARATIONS.md`
   `[FILL]` items, duplicated screenshot `03-setup-access.png`) before
   the first upload.
2. Build and fix `:app:bundleRelease` on your PC; test on your phone.
3. Create the developer account (1), pay, verify identity.
4. Create the app (3), finish all "Set up your app" items.
5. Upload the `.aab` to a **Closed testing** track; recruit 12+ testers (2).
6. Wait 14 days. Fix problems, upload new versions (higher `versionCode`).
7. Apply for production. After approval: Production -> Create release -> upload the
   latest bundle -> release notes -> **Send for review** (first reviews can take
   several days).
8. After it is live: reply to user reviews, keep the target API up to date every
   year (new deadline each August), and keep the privacy policy accurate.

## 8. Also worth knowing

- Android developer verification: from 2026 Google is registering developers for
  all apps on certified devices. Apps distributed only through Play are
  registered automatically once your account is verified
  ([Google](https://developer.android.com/developer-verification/guides)).
  If you also share APKs outside Play, register them too.
- Never commit `google-services.json`, keystores, or `keystore.properties`.
  The Firebase config is already git-excluded.
- Back up the upload keystore in two places.

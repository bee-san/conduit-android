# Conduit for Android — features

This guide describes what Conduit for Android does today, screen by screen, for
people who run or use a Hermes dashboard. Settings paths are written the way
the app writes them (for example **Settings > This app > Updates**). Where a
capability exists on iOS but is not built yet on Android, the text says so
inline instead of leaving you to discover it. For the machinery under the
screens, see [Architecture](ARCHITECTURE.md); for the dated gap list against
the iOS app, see [Port audit](PORT-AUDIT.md).

Conduit holds no account and runs no cloud of its own. It connects to the
Hermes dashboard you run, and chats, files, and history stay on that machine.

## Sign-in, auth, and multiple dashboards

### How Conduit decides how to sign in

When you enter a dashboard address, Conduit probes `GET /api/status` and
reads `GET /api/auth/providers` (along with `auth_flows` and `auth_providers`
on `/api/status`). Every screen shares the same result, so a dashboard is
never treated as password-based in one place and browser-based in another.
There are seven outcomes:

1. **Password.** A provider advertises `"supports_password": true` and no
   interactive provider is in play. You sign in with username and password;
   Conduit logs in for session cookies, then mints a single-use WebSocket
   ticket (`POST /api/auth/ws-ticket`) for the chat socket. Reconnects reuse
   the in-memory session cookies to mint fresh tickets in one round-trip,
   falling back to password login if the server rejects them. No password is
   sent beyond login. The username and password fields carry Android autofill
   hints, while the address, Cloudflare Access, and session-token fields opt
   out so password managers fill the right inputs.
2. **Password or browser.** Both a password provider and a native
   (non-password) provider exist. The password form is offered, with a
   browser sign-in choice beside it. If exactly one native provider exists,
   Conduit pins it; otherwise Hermes shows its own provider choice. Tapping
   the browser choice checks whether Hermes advertises `native_pkce`: if it
   does, the system browser (Custom Tabs) flow opens; if not, the embedded
   legacy browser sign-in below opens instead.
3. **Native browser sign-in (PKCE).** No password provider, but Hermes
   advertises the `native_pkce` flow. Conduit opens your system browser with
   a PKCE S256 challenge. Hermes only accepts a loopback redirect
   (`http://127.0.0.1:<port>/callback`), so the returned code arrives on a
   one-off loopback listener and is exchanged at
   `POST /auth/native/token`. You get Hermes' brokered bearer tokens:
   `Authorization: Bearer` on REST calls and to mint WebSocket tickets,
   refreshed at `/auth/native/refresh` shortly before expiry. A rotated
   refresh token is saved on this device before it is used anywhere else,
   because the old one is retired server-side.
4. **Legacy embedded-browser sign-in.** The dashboard names an interactive
   provider but does not advertise `native_pkce` (this includes the older
   pre-password provider shape, where providers carry no `supports_password`
   key at all). **Sign in in Conduit** opens the dashboard's own `/login` page
   in an embedded WebView sheet. Cross-origin redirects to the identity
   provider are allowed until a signed-in dashboard page loads, after which
   top-level navigation is pinned to the dashboard origin; non-HTTP(S) schemes
   are blocked. When sign-in finishes (or when you tap **I've finished
   signing in**), Conduit flushes the WebView cookies, keeps only the
   sanitized cookies for the dashboard's exact origin, and stores them
   encrypted as a per-dashboard cookie session used for REST calls and
   WebSocket ticket minting (rotated cookies are saved). WebView cookies are
   cleared before opening the sheet for another dashboard, and on Sign Out or
   Remove Dashboard. If the page asks for a passkey, Conduit does not try to
   intercept credentials: a dismissible notice below the WebView explains
   that Android does not let apps use passkeys on an embedded sign-in page
   and that you can choose another method there or approve the sign-in in
   your system browser, where passkeys work. The notice hides while the
   keyboard is up and is announced to screen readers.
5. **Deployment token only.** No providers are registered (the providers
   route answers 503, or the list is empty) and `/api/status` lists
   `session-token` in `auth_providers`. You paste the deployment token; it
   rides as the `X-Hermes-Session-Token` header and as `?token=` on the
   WebSocket, with no login call. The same token mode is used when you paste
   a token on the sign-in screen directly.
6. **Interactive edge sign-in (Cloudflare Access).** Discovery was answered
   by a redirect to a sign-in service: nothing past the edge is visible yet.
   Two ways through, both bound to that dashboard's exact origin and stored
   only on this device:
   - A Zero Trust **service token**: paste the Client ID and secret on the
     sign-in screen (or later under **Settings > Connection**). They ride as
     Cloudflare Access headers on every request to that origin, and never
     to any other dashboard.
   - An **interactive Access session**: Conduit opens the dashboard's own
     sign-in page in an embedded browser, harvests only the
     `CF_Authorization` cookie(s) the finished login set for the dashboard
     host, and re-runs discovery past the edge. Cookie values are never
     shown or logged.
7. **No sign-in method.** The address answers like Hermes but names nothing
   Conduit can use. You get an error, never a silent downgrade to another
   sign-in form.

One shortcut sits in front of all seven: if `GET /api/status` says
`auth_required` is false (loopback dashboards), Conduit connects at once and
scrapes the session token fresh from `GET /`
(`window.__HERMES_SESSION_TOKEN__`) on each connect. Nothing token-shaped is
stored for loopback sign-ins. Over a public `http://` address, Conduit warns
before anything connects (including the initial probe) until you confirm the
unencrypted connection.

### HTTPS and certificates

Conduit connects to an `https://` dashboard only when Android trusts its
certificate. That includes certificates you installed yourself in Android's
Settings, so a dashboard with its own certificate authority or a self-signed
certificate works once its root is on the phone. There is no switch to skip the
check.

A refused certificate is named on the sign-in screen and in the guided setup's
connection test: not trusted, out of date, issued for another address, or a
secure connection that failed altogether. **Troubleshoot Connection** (on the
sign-in screen) or **HTTPS & certificates** (in the guided setup, and in
**Settings > Connection Setup** after a failed test of an `https://` dashboard)
opens a page of things to check, with **Check this server's certificate**:

- If only the root is missing and the server sent it, the page shows its name and
  SHA-256 fingerprint, a prompt that asks Hermes for the server's own
  fingerprint to compare, **Save Certificate** (a `.crt` file), and how to
  install it in Settings. Conduit trusts it from then on, without a restart.
- Otherwise it says what is wrong: the server sends only part of its chain, the
  certificate isn't marked as a certificate authority (Android refuses to
  install those), or a new root wouldn't fix it.

### Extra headers for a reverse proxy

A proxy in front of Hermes (Pangolin, Traefik forward-auth, nginx) may let
only requests with a certain header through. Add such headers under **Extra
headers** on the sign-in screen, or later under **Settings > Connection**
(reconnect afterwards).

- They are bound to the dashboard's exact HTTPS origin and ride on every
  request to it: discovery, sign-in, REST, pictures and the WebSocket
  handshakes. An `http://` address never gets any, nor does another host, a
  redirect off the origin, or the push relay.
- An embedded sign-in page gets them on its first request only. The system
  browser can't be given any.
- Names must be valid HTTP names, and headers that Conduit or the connection
  sets itself (`Host`, `Cookie`, `Origin`, `Sec-*`, ...) are refused. What
  Conduit sends wins over an extra header of the same name.
- `Authorization` is allowed, but a system browser sign-in needs that header
  for itself. With one set, **browser sign-in** asks for the Hermes session
  token instead when Hermes offers it (`HERMES_DASHBOARD_SESSION_TOKEN`).
  If that token is refused, the message names the proxy as well, since either
  may have refused it.
- If the proxy refuses the very first request, for example because the header
  is missing or wrong, Conduit says that the server refused this device.
- Values are hidden until you show them, stored encrypted on this device and
  left out of backups. **Sign Out** keeps them; **Remove** forgets them unless
  another saved dashboard is on the same server.

### Saved Dashboards

Every dashboard you sign in to is kept in **Settings > Saved Dashboards**
(also reachable from the chats list). Each entry keeps its own address,
sign-in, cookies, Cloudflare credentials, and profile on this device,
encrypted at rest. The list shows a letter badge for each dashboard: the
first letter of its display name (a name you typed with Rename, or the host
name), colored by list position from a six-color palette with generated
hues beyond that. Tapping a dashboard switches to it; long-press renames it;
**Add Dashboard** (the + button) signs in to another one.

- **Sign Out** keeps the entry (address, username, and Cloudflare Client ID
  stay) while clearing the password, token, OAuth refresh token, cookie
  session, Access secret, and Access cookie, and clears the WebView cookie
  store, so you can sign in again later.
- **Remove** deletes the entry from the list entirely and clears the WebView
  cookie store.

#### Combine Dashboards

**Settings > Saved Dashboards > Combine Dashboards** has a switch per saved
dashboard. With two or more switched on, and one of them on screen, the others
stay connected beside it, up to four in all. Each has a connection, sign-in,
Cloudflare token, extra headers and retry loop of its own, so one that is
offline, slow or needs a new sign-in holds no other up. Its row says how it is
doing: *Connected in the background*, *Connecting…*, *Can't connect. Trying
again.* or *Sign In required*.

- **Bots Home** lists every combined dashboard's bots in one order, each with
  its dashboard's letter and color. That order is kept on this phone; the
  order each Hermes keeps for its own bots doesn't change.
- **Chats > All** lists the 50 newest chats of every profile on every combined
  dashboard. Pinning, Done, renaming, archiving and deleting go to the chat's
  own dashboard and profile. Picking a profile, or the Scheduled filter, goes
  back to one profile's list. **Sources** in the filter covers every
  dashboard's chats, and each chat follows **Show in Chats** as set on this
  phone for its own dashboard and profile.
- **Needs you** adds the other dashboards' waits, **Artifacts** lists every
  dashboard's with a chip for each, and **Pulse** and **Tasks** have a chip per
  dashboard. Pulse's chips count its new cards.
- A chat, group room, bot or Pulse card of another dashboard **opens in
  place**, over that dashboard's own connection, without switching to it. When
  Hermes reads replies aloud or transcribes there, or Browse Apps is opened
  from a chat, it is that dashboard's.
- When the only bot is on another dashboard, its page (see Bots Home) shows
  that dashboard's last reply, waits and work.
- What belongs to the dashboard on screen stays with it: calls and Talk,
  Pulse's settings and what it adds to the calendar or reminders, location and
  phone sharing, widgets, the Inbox, chat categories, new chats and
  notification taps. Folder
  shows its files alone too, except from a chat that is open in place.

The other connections open when Conduit does, after the one on screen, and
close 30 seconds after Conduit leaves the screen. A chat in the floating
bubble keeps its own connection until the bubble closes. Nothing connects behind the
app lock. A dashboard's connection also closes when it signs out, is removed,
is switched off here or comes on screen.

### Conduit for desktop: Pair a Computer and Sign In from Your Computer

[Conduit for desktop](https://hermesconduit.app/desktop/) (Windows, Mac and
Linux) and the phone can hand each other their sign-ins, so neither has to
type them. Both ways use a QR code the computer shows, which lasts 10
minutes. The sign-ins are sealed on the device that sends them and pass
through the mailbox the code names, which can't read them. Both screens show
the same four words to compare. A code whose mailbox isn't `https` is
refused, and a Cloudflare Access service token goes along only for a
dashboard on `https`, in both directions. Pair a Computer also sends that
dashboard's extra headers (above), so the computer gets past the same proxy;
Sign In from Your Computer doesn't take any.

- **Pair a Computer** (**Settings > Connection** or **Settings > Conduit for
  desktop**) sends the phone's sign-ins to the computer. Choose **Pair with
  your iPhone** there (the desktop's name for it) and scan the code. The
  dashboard in use is chosen already, other saved ones take a tap, and
  **Send Sign-ins** asks for the phone's unlock first when it has one. A saved
  password or session token goes. A browser sign-in stays on the phone: that
  dashboard reads "Sign in on the computer".
- **Sign In from Your Computer** signs this phone in with the computer's
  dashboards. Scan the desktop's **Sign in your iPhone** code with the
  sign-in screen's scanner, Pair a Computer's scanner or the camera app.
  Nothing is sent before **Get Sign-ins**. After the words are confirmed on
  the computer, its dashboards are listed here, and each opens the **Sign-in
  code** sheet (`Sign in to <name>?`), which asks first, saves nothing until
  the sign-in works, and falls through to password, browser, or session-token
  entry when needed. A dashboard new to this phone takes the name the
  computer gives it (unless another saved dashboard already uses that name).
- **Settings > Conduit for desktop** says what it is and whether it has used
  this Hermes (plugin 0.207 or newer), shares its download link and opens
  Pair a Computer. Chats offers it once, under the last chat, after Conduit
  was used on three days, and only where it hasn't used this Hermes. Sharing
  the link, closing the card or pairing a computer ends the offer.

### App Lock (biometric unlock)

Each saved sign-in can require biometrics (**Settings**, per dashboard).
When set, a cold launch stops at the lock screen until you authenticate
with biometrics or your device credential. One unlock per launch covers
every saved dashboard and holds while the app keeps running, even after a
long spell in the background; the next cold launch asks again. The lock
screen also offers Sign Out, which ends the saved sign-in it was guarding.

## Tabs

The bottom bar starts with Bots, Chats, Tasks, Places and Settings. Conduit
opens on the first shown tab, and Back from another tab returns to it.
**Settings > Appearance > Edit Tabs** lets you change the order, hide tabs
and add Pulse, Artifacts, Inbox or Live Pages. Chats and Settings stay in the
bar, which holds up to five tabs. A saved layout gets Places if there's room.
If all five slots are taken, Places waits in Edit Tabs. Your choices stay on
this device. A dashboard without Inbox or Live Pages leaves that tab out.

**Places** shows the two newest open Pulse cards, up to four Artifacts
(pictures first, then files), the two newest Inbox reports and the three
most recently updated Live Pages across your bots. That's the starting
order on Android and the fixed order on iPhone. Empty sections share a
card with their empty neighbours.
Sections your dashboard doesn't support stay out. Tap a heading for the
whole list or an item to open it. Going back or closing the item returns to
Places. Pull down to refresh. A failed read keeps the last preview for this dashboard and profile.
Previews use the current dashboard. Opening a heading keeps the same
dashboard choices as opening that page elsewhere.

Places crops picture previews from the top so document titles stay in
view. A single Live Page fills the row and shows up to four lines of its
description. With several pages, swipe sideways to see the rest.

On Android, when at least two sections are available, tap **Reorder** at
the top of Places. Drag a handle or tap it for move options. TalkBack
offers the same moves. The order applies to all dashboards on this phone.
Unavailable sections keep their positions, and new content never moves a
section. **Reset to automatic order** restores the starting order.

The Inbox preview takes the latest report from each unmuted feed and
mixes them with scheduled runs by time. A feed report shows its feed name
under the title. Tap it to see that feed's reports, or tap a scheduled run
to open its chat. A dot beside a feed means it has unread reports that count
toward the Inbox dot, and it is red when one of them is critical. “All caught
up” waits for scheduled runs, and for feeds where the plugin has them.

Places shows a dot for new Pulse cards or unread Inbox reports when the
corresponding tab isn't in the bar. The Inbox dot is your accent colour for
unread reports and red when a critical report lights it. Screen readers say
which. Each feed chooses which reports count toward the dot (see Inbox feeds).

## Entry surfaces: deep links, share sheet, shortcuts, widget, QR

Conduit registers the `conduit://` scheme. Every link below is held until
you are signed in, then acted on; malformed links are ignored rather than
half-applied. Scheme and host matching is case-insensitive for the
`bot`, `session`, `widget`, and `new` links.

### Deep links

- **`conduit://connect?url=…&username=…&password=…&token=…&name=…`** — the
  pairing link Hermes (or your desktop) hands you. `url` is required (and
  normalized); `username`, `password`, `token`, and `name` are optional.
  Scheme and host matching are case-insensitive when parsing or scanning
  (external `ACTION_VIEW` opens require lowercase `conduit://`), paths beyond `/` and
  duplicated known parameters are refused, and values are percent-decoded
  (preserving literal `+`). Opening or scanning the link presents the
  **Sign-in code** sheet (`Sign in to <name>?` with New/Saved status,
  credential details, biometric option, and a localhost guard) over the
  active screen; nothing connects until you tap **Sign in**, and nothing is
  saved until sign-in works. A new dashboard adopts `name` unless another
  saved dashboard already goes by it. Because a connect link can carry a
  password or token, treat it like a credential: only open one you asked
  for.
- **`conduit://pair?…`** and **`conduit://signin?…`** — the codes Conduit for
  desktop shows (above). `pair` opens Pair a Computer once you are signed in;
  `signin` opens Sign In from Your Computer, before a sign-in too. Neither
  sends anything by itself.
- **`conduit://bot/<profile>`** — opens that bot's canonical Bot Chat. The
  profile is a plain token (`A–Z`, `a–z`, `0–9`, `_ . : -`, up to 128
  characters, no inner `/`).
- **`conduit://session/<id>?profile=<name>&dashboard=<id>`** — opens the
  stored chat `<id>`, optionally in `<name>`'s profile store and on saved
  dashboard `<id>`. The id (and each value) follows the same plain-token
  rule; the first non-empty `profile` (likewise `dashboard`) wins, unknown
  query keys are ignored, and a `%`-encoded id such as the plugin's
  `quote(id, safe='')` form is decoded before matching. The same links
  appear inside chats (for example a Bot Chat's `[Open W46](…)` workstream
  links), and tapping one opens the chat the same way.
- **`conduit://widget/v1/<action>`** — the launcher link grammar. Actions
  are `open`, `resume`, `newChat`, and `talk`. Optional query parameters:
  `dashboard` (a lowercase UUID) together with `profile` (both or neither)
  names the workspace, and `resume` additionally requires `kind`
  (`dashboard` or `bot`), `scope`, `session`, and `unverified`
  (`true`/`false`), plus `bot` for bot-kind references. Duplicated or
  unknown parameters invalidate the link. The widget, launcher shortcuts,
  and Quick Settings tile (below) emit the unscoped `open`, `newChat`, and
  `talk` forms; a profile-scoped `newChat` or `talk` link may name a saved
  `dashboard` UUID and `profile`.
- **`conduit://widget/v1/call?profile=<name>`** — **Call a Bot**: validates
  the URL-decoded `profile` (unique name or display label) on the active
  dashboard, asks for confirmation (noting any active-profile switch) before
  switching profiles or opening the microphone, and then starts a fresh
  chat's voice conversation. Malformed links are ignored, active calls are
  blocked, pending requests wait behind sign-in and App Lock with a
  30-second expiry, and unknown, ambiguous, or failed requests show a toast.
- **`conduit://new`** — a plain new chat, the same as the widget `newChat`
  action. `conduit://new?profile=<name>` opens the new chat with that profile
  and leaves the active profile as it is. A malformed profile name makes
  Conduit ignore the link; other query parameters are ignored.
- **`conduit://settings/voice`** — opens Voice settings. Works only when
  tapped inside a chat (from the assistant overlay it opens Conduit first):
  Hermes gives it when it may not change settings.

### Share sheet

Sharing text, links, pictures, or files **to Conduit** from any app
(`ACTION_SEND` / `ACTION_SEND_MULTIPLE` for `text/*`, `image/*`,
`video/*`, `application/*`) copies the files into Conduit right away (since
the sender's read permission ends with the share) and places the result in a
new chat's composer as a draft. Nothing is sent until you tap Send.
A share carries every file it brings (Hermes's own limit on a message's
attachments still applies when you send); shared text is cut at 100,000
characters (and 400,000 UTF-8 bytes), and a shared subject not already in
the text is placed on a line above it. Files over the size limit or
unreadable are skipped, and the reasons are shown once in the chat.
Picking an existing chat to share into is not built yet, so every share
lands in a new chat. A sent message of more than 16,000 characters is
shown as typed, without Markdown, so a long one does not stall the chat.

### App shortcuts, App Actions, home-screen widget, and Quick Settings tile

Long-pressing the Conduit icon always offers just **New Chat** and **Talk**
(published at startup, with labels in the app language). There are no
per-profile launcher shortcuts, matching iOS, where the profile is an
optional parameter on the voice intent rather than an app-icon item.
Per-profile voice launch stays reachable through a profile-scoped link or
widget link (`conduit://widget/v1/talk?dashboard=…&profile=…`).

It also offers indexed chat shortcuts for pinned chats, recent chats, and
bot chats. The index reserves up to two slots for bots (one on a three-slot
launcher) so high chat volume does not crowd them out, updates on a
2-second debounce as pins, titles, bot rosters, sign-ins, or dashboards
change, and removes stale entries when chats are deleted or archived or the
dashboard/sign-in changes. Chats from sources that **Show in Chats** hides are
left out, unless they are pinned. When the active saved sign-in requires
biometrics (App Lock), chat indexing is skipped and any previously indexed
chat shortcuts are cleared so chat titles do not appear on the launcher.
Indexed chats publish as long-lived dynamic shortcuts bound to the
`actions.intent.GET_THING` capability (declared in `res/xml/shortcuts.xml`)
and fill the shortcuts Android allows an app (often 15) after **New Chat**
and **Talk**, which always remain. They carry only chat/bot titles and
dashboard and profile labels — never message previews or transcript text.
Taps route through the existing
`conduit://widget/v1/resume`, `conduit://session/…`, and `conduit://bot/…`
links; if Assistant launches `GET_THING` with only a `thingName` extra and
no shortcut URI, Conduit resolves it uniquely against indexed chats/bots
(behind App Lock and sign-in, failing closed on ambiguity).

A **Talk** or **New Chat** shortcut, widget tap, or link that names a saved
dashboard and profile switches there first: to a saved dashboard only when
its saved sign-in exists, and if that sign-in requires biometrics, only
after the app lock is unlocked (the lock screen is raised rather than
bypassed); then to the target profile, saving the profile switch. An
unknown dashboard or missing sign-in is ignored rather than opening on a
different dashboard, and a switching error leaves the app in place. If a
profile switch is needed while a chat for another profile is open, a new
chat opens in the target profile. Unscoped links keep opening on the
dashboard and profile in use.

**Call a Bot** matches iOS's parameterised `CallBotIntent`: it answers
Assistant's `actions.intent.CREATE_CALL` (`res/xml/shortcuts.xml`), the
`app.conduit.android.action.CALL_BOT` intent (with `extra_profile`) for
automation apps, and `conduit://widget/v1/call?profile=<name>` (above).
It validates the bot uniquely by profile name or display label
(case-insensitively, failing closed on ambiguity), blocks a second call
while one is active, and shows a confirmation dialog (surfacing any active
profile switch) before switching profiles or starting voice in a new chat;
cancelling leaves the active profile untouched. Pending requests wait behind
the lock screen and sign-in and expire after 30 seconds; intents carry only
the bot's profile name, never message content.

The home-screen widget has three buttons (**Open Conduit**, **New Chat**,
and **Talk**) that open the `conduit://widget/v1/…` links above. The Quick
Settings tile (**Conduit**, subtitle **New Chat**) is a one-shot launcher,
not an on/off toggle: tapping it unlocks the phone if needed and opens a
new chat through the same `newChat` link. Current limits: the widget shows
no workspace or profile labels, no resume-last-chat title, and no chats
list; there are no Bots, Pulse, Usage, or Conduit-chan widgets.

### Agent-built widgets

A widget puts a small part of your day on the Android home screen. You
can check a number, tick off a task or answer a question without opening
a chat. Ask your agent in your own words. For example:

- “Build a widget with my steps and today's weather in York.”
- “Make a widget for my garden tasks with a Done button for each plant.”
- “Change my garden widget so a tap opens the full checklist.”

When you ask for a widget, Conduit sends the agent a hidden guide to the
format, just as it does for mini apps.

**Add it.** Check the preview and **What this widget does** on the reply
card. It lists what the widget reads, where buttons can save, any prompts,
the pictures and web addresses it uses and what a custom tap opens.
Tap **Add to home screen** and finish placing it in the launcher. Make it
taller to see more items. A foldable has separate folded and unfolded home
screens. Use **Add another** on the same card to place it on the other
screen. Both copies share data, taps, edits and refreshes.

**Change or remove it.** Tap **Edit** on the card, tell the agent what
to change and review the result before tapping **Apply changes**. In chat,
approve a replacement with **Update widget**. Removing one copy in the
launcher leaves the others working. **Delete widget** in settings clears
all copies. The generic **Agent widget** in the launcher picker uses the
newest saved widget that has no placement.

**Data and calls.** A widget can show today's Health Connect totals
alongside a scheduled job's result, a Live Page or a web response.
Health totals stay on the phone. Buttons can save to one Live Page.
Refreshes and taps call the agent only when they run a prompt. Prompts
and edits share a limit of 30 calls per widget per day across all copies.

**Refresh it.** Tap **Updated** to refresh. It says **Updating…** for a
moment. The time can be when the data was last checked, not when you
tapped, so it may stay the same.

Only placed widgets refresh in the background. If a source fails, the
widget keeps the last answer and says why. Switch back to the widget's
dashboard to refresh its data. App Lock hides even the title.

#### Widget format

Send a whole JSON object in a `conduit-widget` fence. Give a `title`
(up to 60 characters) and a flat list of 1 to 20 `blocks`. Keep the
same case-sensitive `id` to update the widget on this dashboard.
Omit it to let Conduit assign one. Widget and block IDs use up to 64 letters, digits,
underscores or hyphens. Block IDs must be unique and default to `b0`,
`b1` and so on. Use `"show_title": false` to hide the title.
`refresh_minutes` ranges from 15 to 1,440 (24 hours) and defaults to 30.
The card warns if extra blocks were dropped.

```conduit-widget
{
  "id": "today", "title": "Today",
  "tap": {"kind": "page", "page": "daily"},
  "chat": true,
  "health": ["steps"],
  "pictures": {"dim": "~/art/dim.png", "wide": "~/art/wide.png", "walk": "~/art/walk.png"},
  "picture": "$.scene",
  "picture_wide": "wide",
  "colors": {"background": "#0B1526", "text": "#FFFFFF", "button": "#36497A", "accent": "#F8CA80"},
  "max_age": {"time": "$.checked_at", "minutes": 120, "headline": "Check for updates", "picture": "dim", "picture_wide": "wide"},
  "binding": {"kind": "page", "page": "today"},
  "data": {"scene": "dim", "progress": 0.5, "nothing": "No progress recorded", "checked_at": "2026-12-27T08:00:00+11:00", "items": [
    {"id": "dentist", "title": "Book dentist", "due": "Morning"},
    {"id": "plants", "title": "Water the plants", "due": "Evening"}
  ]},
  "blocks": [
    {"type": "text", "style": "headline", "width": 75, "show_if": "$.fresh", "hide_if": "$.items", "value": "All clear"},
    {"type": "repeat", "items": "$.items", "max": 3, "place": "bottom", "show_if": "$.items",
     "text": "$.title", "caption": "$.due",
     "buttons": [
       {"label": "Done", "primary": true, "action": {"kind": "page", "page": "today", "key": "tick.$.id", "value": "done", "undo": "false"}},
       {"label": "Later", "action": {"kind": "page", "page": "today", "key": "tick.$.id", "value": "later", "confirm": "Later?"}}
     ]},
    {"type": "stat", "side": "auto", "place": "bottom", "value": "$.health.steps", "caption": "steps",
     "icon": {"picture": "walk", "frames": 11, "value": "$.health.steps", "max": 10000}},
    {"type": "progress", "side": "auto", "place": "bottom", "beside": true,
     "value": "$.progress", "empty": "$.nothing"}
  ]
}
```

#### Sources and blocks

A widget `binding` returns one JSON object of up to 65,536 characters.
Use `data` for the preview until the first answer. Use paths of up to
120 characters such as `$.days[0].high` in place of display values.
The title can be one path on its own, such as `"$.title"`. Bindings, prompts, links and
button labels outside `repeat` stay as written.

- `{"kind":"cron","job":"ID"}` reads the latest finished script output
  or final reply. Prefer the job ID. A name also works. Empty runs are
  skipped. Script output is unavailable from a remote SSH workspace.
- `{"kind":"page","page":"today"}` reads a Live Page's saved data.
- `{"kind":"url","url":"https://example.com/today"}` reads the first
  64 KiB without credentials or redirects.
- `{"kind":"prompt","prompt":"..."}` asks the agent on each refresh in
  a hidden chat. Prompts can contain up to 32,000 characters.

Each block has a `type`. Labels take 40 characters, captions 80 and units 16.

- `text` shows `value` (up to 500 characters). `list` shows up to 20
  `items` of 120 characters each. Use `"bullets": false` for plain lines.
  When the widget is too short for all its blocks, a list keeps its first
  six items and gives up later ones, so what comes below it stays in view.
  Either can take a separate plain text binding of kind `cron`, `url`,
  `prompt`, `pulse` (top Pulse card) or `local` (on the phone).
- `stat` shows a number or string `value`, optional `unit`, `caption`
  and `delta`. Set `delta_good` to `up` or `down` for the direction
  shown in green. With custom `colors` the arrow keeps the text colour.
  A caption can be a path.
- `progress` takes a fraction from 0 to 1, optional `start_label`,
  `end_label` and `caption`. For a total, use an icon with `max`.
  On both `stat` and `progress`, `empty` can be words or a path like
  `$.food_none`. It replaces a missing or null value and its caption.
  The icon still follows its own value.
- `chart` takes up to six `series` with up to 366 `points` each and
  a `style` of `line` or `dots`. Use `null` for a gap. Series align at
  the latest point. Optional `goal` draws a line. A `caption` can go below.
- `counter` keeps its `value` on the phone. Set `step` from 1 to 100
  and optionally give a `unit`. `input` opens widget settings to type
  to the agent and takes a `placeholder`.
- `button` needs a `label` and an `action`. Use `kind` of `refresh`,
  `open` with a `url`, `prompt` with a `prompt` or `page` as below.
  On prompts and page saves, `confirm` (up to 80 characters) asks for
  a second tap within 15 seconds. Changing the action resets confirmation.

#### Items and saves

- `repeat` reads an array at `items` and shows up to `max` entries
  (default and limit 3), each with `text`, optional `caption` and up to
  two buttons. Repeated buttons can save a page value, refresh or open
  a link. A prompt needs a standalone button to show its reply.
  Inside each item, paths start at that item. Use a stable,
  unique key per item. **Done** on **Book dentist** saves `"done"` under
  `tick.dentist`. The page can read that key and update its list.
  A button's whole `label` can be an item path such as `$.yes`, so one
  item can offer **Tuesday** and another **Yes**. A path inside other
  words, as in `Keep $.yes`, stays as written. Labels are limited to
  40 characters after filling. A missing, null or blank label hides the
  button and leaves the item text in place. If a refresh changes the
  label or value, tapping the old choice redraws the widget without saving.
- The page ID is literal and must match across all actions and the binding.
  Optional `undo` replaces the buttons on each tapped item with **Undo**
  for ten seconds on every placement. Undo restores the buttons at once
  and saves a different string under the same key. It has the same
  limits as `value`. Only `key`, `value` and `undo` accept paths in a page
  action. The key must resolve fully to 1–128 ASCII letters, digits,
  dots, underscores or hyphens and cannot be `.` or `..`. An invalid
  key or a missing field hides that button. If two items in the same
  repeat block use the same key, their buttons with that key are hidden.
  Values are strings limited to 500 characters.
- A standalone page button briefly shows **Saved** on success. One with
  `undo` shows **Undo** on tap instead, before the save has finished.
  Without Undo a repeated item disappears on tap. A failed
  save brings it back with a reason. After a save the item stays hidden until it leaves
  the list or 24 hours pass. Use a different key each day for recurring
  items. Saves require the widget's dashboard and profile to be active.

#### Visibility and old data

- Any block can have `show_if` or `hide_if` with a single path into the
  widget data. Missing fields, null, false, empty strings, empty arrays
  and empty objects count as absent. Zero counts as present.
  A repeat list counts as absent while all its items are hidden.
- **Updated** shows when the phone fetched the data, or when it was
  checked if `max_age.time` points to epoch seconds or ISO 8601 with an
  offset. On widgets with a binding or `max_age` the time turns amber
  after three refresh intervals, even offline. Set a positive
  `max_age.minutes` to change the limit. With `max_age`, a missing or
  unreadable time or one over five minutes ahead shows the fetch time in
  amber.
- With `max_age`, the phone sets `$.stale` when the data is old. Optional
  `headline` replaces the first headline text regardless of conditions
  and hides other headline texts. A waiting headline item takes priority.
  Optional `picture` and `picture_wide` name pictures to use while old.
  The phone caches these for offline use.
  Use `"show_if":"$.fresh","hide_if":"$.items"` for **All clear**.
  Only an unexpired answer with `max_age` is fresh. Before the first
  answer, `hide_if` on binding data hides the block too.

#### Health Connect

List today's Health Connect totals in `health`. You can use them with
or without a binding. Only the phone fills `$.health` when enabled.
Page keys, values and Undo values cannot use those paths.

- Use `steps`, `distance` (walking and running, m), `floors`,
  `calories_burned` (active only, kcal), `calories_eaten` (kcal),
  `water` (mL), `protein`, `carbs`, `fat` (g) or `caffeine` (mg).
  Other names are ignored.
- Tap **Allow reading totals** when adding the widget or open **Widget
  health access** on its page. After a refusal, **Open Health Connect**
  lets you change permissions. The launcher shows **Allow health access**
  only if no totals are allowed. Background reading is optional and
  also applies to health sharing if you have turned sharing on.
- The widget reads the full local day, even offline, and skips reads while
  locked. A total shows … until read, then zero for a real zero or the
  block's `empty` text for no records. Without `max_age`, the update time
  uses the oldest reading or binding time. Grams show one decimal and
  other totals round to whole units. Health totals of 1,000 or more
  use the phone language’s thousands separator.
- If a read fails or background access is off, the last available totals
  for today stay visible. Use `"show_if":"$.health.as_of"` with a text
  block whose `value` is `"$.health.as_of"` to show the oldest retained
  reading's local time. Midnight or a time zone change clears the display
  until the next read. Widget access never turns on health sharing.
- Health Connect merges the apps that record a total, so it can be higher
  than one app shows. Set the order in Health Connect under **Data
  sources and priority**. To count one app only, give its package name:
  `"health": [{"total": "steps", "app": "com.sec.android.app.shealth"}]`
  adds up the records Samsung Health wrote today. This works for `steps`,
  `distance`, `floors` and `calories_burned`. A record belongs to the day
  it began. The card names the app before you add the widget. If that app
  has no records today, the block shows its `empty` text.

#### Layout, pictures and taps

On Android 12 and later the default colours follow the wallpaper and
dark mode. A new widget is three cells tall. A short list may hide
the title to fit buttons.

- `"beside": true` puts a block next to the preceding one, up to four
  blocks per line. Neighbouring lines share columns within each half
  and position. The last block takes spare columns and leaves room for
  chat. If that would cut anything off, the line tries equal spaces,
  then stacks. Hidden blocks give their space back. A `repeat` has its own lines.
- At 560 dp and wider, `"side": "right"` puts a block in the second half.
  The two halves leave a 24 dp gap, even if one is empty. The order
  mirrors in right-to-left languages. Narrower widgets use list order.
- `"place": "bottom"` anchors blocks at the foot of their half. The two
  sides start level and can trade width to fit chat. At the bottom,
  `"side": "auto"` uses the second half unless the first has no bottom
  blocks, then moves to the first. Give neighbours the same `side` and
  `place` so they move together.
- Each half fits whole lines. The first visible repeat gets room first,
  then a headline, bottom blocks and the rest in list order. A tall
  headline item can shrink to a small line or two without its caption. If
  it still cannot fit, later repeats and bottom blocks wait for more room.
- `width` is an integer from 40 to 100 percent of the available space,
  measured from the start. The default is 100. Stacked neighbours and
  buttons that need more room for a 48 dp target use the full width.
- `"style": "headline"` on `text` or `repeat` gives the main text up to
  two lines in a larger serif face, or three when the same rows still
  fit. A headline with buttons takes the third line even if the last rows
  must wait for more room. If its text would still be cut, its buttons are
  hidden. Headline buttons sit together below the text. Other repeat
  buttons sit at the end of the line when they fit. The rounded buttons
  fit their labels and keep a 48 dp tap area.
- `"style": "quote"` on `text` shows up to four lines in serif italic, in
  `colors.quote` or the text colour without it. `style` can also be a path,
  such as `"$.line_style"`, so the data decides whether a line is a quote.
  Any other answer shows an ordinary line.
- `colors` accepts optional `background`, `text`, `button`, `accent` and
  `quote` in `#RRGGBB`. Progress bars and buttons with `"primary": true` use the
  accent. The phone chooses black or white for buttons and substitutes
  it for text below 4.5:1 contrast against the background.
- `pictures` names up to ten PNG, JPEG or WebP files on the widget's
  dashboard (2 MiB each, at most 8,192 pixels per side). Give an
  absolute path or one starting with `~/`, up to 512 characters.
  Pictures are cached for a day. Use a new file name to show a change
  sooner. Without a cached copy a failed read
  can retry after an hour or on a manual refresh.
  At 560 dp and wider, `picture_wide` replaces `picture` if supplied.
  Both take a name or a path to a name. Unknown names leave the
  background plain. The phone selects files for
  the current sizes and shades the areas that need more text contrast.
  Choose a picture that is calm where the words go, because small
  bright details are not shaded.
  Short pictures fade at the bottom.
  Without custom colours, pictures use light text on a dark background.
  Tap **Preview picture** to see the selected artwork.
- A `text`, `stat` or `progress` block can show a decorative `icon` at
  the start, up to 40 dp. Keep the meaning in the words. Its `picture`
  is a literal name in `pictures`. Its `value` is a number or a path.
  Omit `frames` for one picture or use 1–24 equal frames side by side.
  The number selects a frame starting at zero. With a positive `max`,
  use `floor(value * (frames - 1) / max)`. Values outside the range
  select the nearest end. A missing, null or nonnumeric value or an
  unavailable file leaves no icon or gap. An icon replaces the progress
  bar and makes a stat's number smaller.
- `tap` sets what opens when you tap the widget outside its controls.
  Use `{"kind":"page","page":"today"}` to view a Live Page full screen,
  `{"kind":"chat"}` for Bot Chat, or
  `{"kind":"open","url":"https://example.com/today"}` for a web link.
  The literal page ID can differ from the widget's data page. The page
  can save its own changes just as it does in Live Pages. Opening it
  gives the widget no access to its data. Web links follow
  the same HTTP and HTTPS rules and 2,000-character limit as open buttons.
  Leave out `tap` to open widget settings. The input block still opens settings.
- `"chat": true` adds a button for Bot Chat on this widget’s dashboard and
  profile. When the last bottom line has room beside text, stats or
  progress, the button shares that line. The status stays at the top at
  every size. While locked, a tap opens Conduit.

### Android automations

Log to Hermes is available to Android automations through the sealed inbox
broadcast below.

**Send to Hermes** is available as an App Action (`CREATE_MESSAGE` in
`res/xml/shortcuts.xml`) and an external action entry point
(`app.conduit.android.action.SEND_TO_HERMES`). It accepts message text,
an optional chat name, profile, new-chat title, wait-for-answer flag, and
dashboard id. External invocations always open a confirmation screen
showing the target (verifying a picked chat's title against the local chat
cache or marking caller-supplied labels as unverified), the profile, and
the full scrollable message with its character count before anything is
sent; no app can send silently. In-flight sends live in a `ViewModel` so
rotation does not cancel or duplicate a send. If App Lock is set, the saved
sign-in must be unlocked first. The sender trims and caps text at 100,000
characters, can wait up to 25 seconds for a reply, reuses named chats
(including case-insensitively, up to 500 remembered), and
recovers from dropped connections and reaped runtimes without duplicating a
prompt. The result extras carry the full reply text, a shortened spoken
form, and the outcome.

**Ask Hermes about screen.** Pull down Quick Settings and tap **Ask about
screen** (you can add it in one tap on Android 13+ from **Settings > On this
device > Ask Hermes About Screen** or **Settings > Voice > Ask Hermes About
Screen**). After Android's one-shot screen-capture consent (always for the
whole screen, never for one app), Conduit captures a single frame via a
short-lived `mediaProjection` foreground service, strips display row-stride
padding, stages a lossless PNG, and tears down the projection immediately
(respecting `FLAG_SECURE` windows without workarounds).
External callers can also launch `app.conduit.android.action.ASK_ABOUT_SCREEN`
with an external `content://` image URI (`EXTRA_STREAM`, `ClipData`, or
`intent.data`) or trigger capture, plus optional `extra_question` and
`extra_chat`; untrusted external
callers never auto-submit the question (composer prefill only), never silently
open the microphone, and never silently switch profiles. Conduit keeps a
dashboard-scoped pending screenshot (up to 4 chats in memory, cleared on
sign-out and dashboard switches) ready to attach to the next turn sent in that
chat, typed or spoken. A recent-chat policy joins the open chat within 5
minutes of leaving Conduit (or after 5 seconds on screen, or during an active
voice call) and opens a fresh chat otherwise. While Hermes can't be reached or
Conduit waits for its unlock, the screenshot is kept (a banner says so if
Hermes stays away); after 30 seconds it no longer opens voice or sends a
question, but waits in the composer, below any draft there. In both the composer and the voice sheet
(`Asking about this screenshot`), you can remove the screenshot (deleting the
staged file) or tap **New Chat** to move it — along with any typed draft or
active voice session — into a fresh chat; live voice models are instructed to
delegate screen questions via `ask_thread`. The Settings setup page also shows
when the action was **Last used**.

### Agent-built mini apps

Ask your agent for a small app (a timer, a tracker, a quiz) and it replies
with one self-contained HTML page in a ```conduit-app fence. No setup on
the Hermes side: when a message asks for an app (an app word such as
*app*, *timer* or *tracker* plus a verb such as *make* or *build*; the name
in a bot's tag doesn't count), or
tweaks one in a chat that already has an app, Conduit appends a short guide
to the format to that turn, listing the dashboard's saved apps so an edit
reuses the right id. The guide stays in the transcript but is hidden from
the user's bubble, and from copy, quote and edit. Only one guide is sent.
A widget request takes priority. For a change that names neither format,
Conduit follows the most recent app or widget reply. Conduit shows
it as a card with the app's icon, what it may do, **Install app** (through
Chrome, below) and **Open** (Conduit's own viewer); **Add a shortcut
instead** pins a launcher shortcut to the viewer, and is the main button,
**Add to home screen**, on a dashboard that uses App Lock. Every action saves the page on
the phone (`files/mini-apps/<id>.json`). The pinned icon opens the app full
screen in its own task, so it shows in Recents under its own name.

```conduit-app
<!doctype html>
<html><head>
<meta name="conduit-app-id" content="pomodoro">
<meta name="conduit-app-icon" content="🍅">
<meta name="theme-color" content="#c0392b">
<title>Pomodoro</title>
</head><body>
<button onclick="hermes.ask('Log one pomodoro for today').then(alert)">Done</button>
</body></html>
```

The page's own tags describe it: `<title>` (up to 40 characters),
`conduit-app-id` (lowercase letters, digits and `-`; send the same id again
to update the app, and the card shows **Use this version**), `conduit-app-icon`
(one emoji or letter drawn on the icon; the title's first letter otherwise), and `theme-color` (`#rrggbb`, the icon's background). A page
without an id gets one from its content. Pages are capped at 1,000,000
characters.

The page runs its own scripts, can use the internet (fetch, images,
scripts, the usual browser rules and CORS), and keeps its own
`localStorage`. Each saved app gets its own origin,
`https://<id>-<instance>.mini-app.invalid`, so apps can't read each other's
data, and an app saved again after a removal never sees the old one's. It
can't open windows or leave its page: a tapped http/https link opens in the
browser, forms can't submit (a `form-action 'none'` policy; `onsubmit`
handlers still run), and any other top-level navigation reloads the app. `hermes.ask` reaches Conduit through a web message listener that
Android only exposes to the app's own origin and top frame, so an iframe or
another page can't call it. Only an agent's chat reply shows the card; the
same fence in a file preview, the user's own message or another person's
bot in a room stays code. `hermes.ask(prompt)` returns a promise of the agent's reply. Calls
run on the dashboard the app was saved on, asking the bot whose chat wrote
it (saving it from another bot's chat moves it to that bot, as a new
instance, so a page already open loses its access and an installed Chrome
copy has to be installed again, since it gets a new address), one at a time, at
most 30 per app per day, counted before they are sent. Each app keeps one
Hermes chat (named after the app) and continues it for 12 calls before
starting a fresh one, so a busy app adds a few chats to the list rather
than one per call. The answer is the reply right after the call's own
message in that chat, so a late reply to an earlier call, or anything typed
into the chat, never comes back as the answer. The icon's
letter or emoji is drawn black or white, whichever reads better on
`theme-color`. After
a dashboard switch the app's calls fail until you switch back. The same
page sent on another dashboard is saved as that dashboard's own copy. With App Lock
on the dashboard the app was saved on, the icon opens Conduit's lock screen
instead of the app. Every call is bound to the saved app the page loaded:
**Remove app** (card or Settings) deletes the page, closes a running copy,
cuts off its calls, greys out its icon, and clears the page's
`localStorage`, `sessionStorage`, IndexedDB and Cache Storage from inside its
origin. If the icon or storage step fails, the app stays on a cleanup list
that's retried every time Conduit starts. A replaced page reloads.

`hermes.ask(prompt, { images: [file] })` sends up to five photos with the
question (`File` or `Blob` objects), in Conduit's viewer and in an installed
copy. `hermes.maxImages` is `5` where photos work and missing on older
versions, so a page can hide its photo button:

```html
<input id="photo" type="file" accept="image/*" capture>
<script>
photo.onchange = async () => {
  if (!photo.files.length || !window.hermes?.maxImages) return
  alert(await hermes.ask("What's on this plate?", { images: [photo.files[0]] }))
}
</script>
```

In Conduit's viewer a file input opens Android's photo picker, or the camera
app when it has `capture` (Conduit asks for camera access the first time). It
offers photos only, and only the app's own page can open it, not an iframe.
Each photo is made smaller on the phone, to 2,048 pixels on its longest side,
and written out again as a JPEG, so its location and other details aren't
sent. The page itself gets the original file, including any location in it;
Hermes gets the copy without it. A photo that is still over 4 MB or that the
phone can't read as a picture, or photos over 12 MB together, are refused with
an error before anything is sent or counted. A question with
photos counts as one of the 30. If a photo can't be uploaded the question
isn't sent, though it has been counted: Conduit has Hermes drop the photos
already uploaded (by detaching from the chat where Hermes can't remove a
single photo), and the app's next question starts a new chat. The reply to a
question with photos may take up to three minutes, and is matched by the id
Conduit sent the question with, or by its photos' file names on a Hermes that
doesn't keep that id.

`hermes.device` lets the page use the phone itself, in Conduit's own viewer.
`hermes.device.features` lists what works here, and is empty on a WebView too
old for it.

- `scan` opens Conduit's own code scanner and gives the text of the barcode or
  QR code, or `null` if the person closes it. The page never sees the camera
  picture. It is missing on a phone without a camera.
- `brightness` sets the screen's brightness (`level` from 0 to 1, never fully
  dark) while the app is open, for example to show a code at a till.
- `notify` shows a notification (`title`, `body`, and `tag`, which `notify` and
  `dismiss` use to replace or remove that one notification; a page may keep 12
  showing). Each app has its own notification channel, named after the app, and
  tapping a notification opens the app. `dismiss` with no tag removes all of
  the app's notifications. `fullScreen: true` asks to show over the lock screen
  as well, which is a permission of its own.
- `remind` sets a reminder at a time (`at` in milliseconds, or `in` seconds
  from now) with a `title` and `body`, and gives it an id (or takes `id`). Its
  alarm survives a restart, and when it goes off the app's notification opens
  the app. `cancelReminder` with that `id` cancels it. `exact: true` asks for an
  exact alarm, which Android may need to be allowed in Settings first. An app
  may set 10 reminders and a reminder can be at most a year ahead.
- `refresh` asks for a background refresh every `minutes` (15 minutes to 24
  hours; one per app). At each run Conduit opens a hidden copy of the page for
  a few seconds: it runs its own script, which may notify, dismiss, remind or
  cancel a reminder, and nothing else of the phone. `cancelRefresh` stops it.
- `background` keeps the app's page working after the person leaves it, and
  `foreground` shows an ongoing notification (`title`, `body`) for a task that
  goes on in the background. Both keep a foreground service running until the
  page calls the returned function, closes, or loses the permission.
- `overlay` puts a small text (`text`) over other apps until the page calls
  the returned function or closes, and it can be dragged around. Android asks
  for Conduit to be allowed to draw over other apps the first time.
- `notifications` lists what other apps are showing now (`app`, `package`,
  `title`, `text`, `time`), up to 50. Android keeps this shut until notification
  access is turned on for Conduit in Settings.
- `dnd` reads Do Not Disturb and `dnd({ mode })` sets it: `all`, `priority`,
  `alarms` or `none`. Android asks for Conduit to be allowed to change Do Not
  Disturb the first time.

```js
if (window.hermes && hermes.device && hermes.device.features.includes('scan')) {
  const code = await hermes.device.scan() // '3017620422003'
  const stop = await hermes.device.brightness({ level: 1 })
  // later
  stop()
}
if (window.hermes && hermes.device && hermes.device.features.includes('remind')) {
  await hermes.device.remind({ in: 600, title: 'Tea', body: 'Take the tea out' })
}
```

The web's own live camera, microphone and location work in the viewer too:

- `navigator.mediaDevices.getUserMedia`, with the camera and the microphone as
  two separate permissions.
- `navigator.geolocation`, with the approximate and the precise position as two
  separate permissions. A page gets the approximate one (rounded to about
  1 km), unless it sets `enableHighAccuracy`: then Conduit asks for the precise
  one and, if that is refused, for the approximate one.

They stop when the app is left. The location goes on when the person comes
back. The page has to turn the camera and microphone off itself when it is
hidden; Android can't take them from a page, so one that hasn't after two
seconds is loaded again. A page should use `scan` rather than the web's
`BarcodeDetector`, which old WebViews lack. Conduit removes it on phones
without Google's WebView, where using it crashes the app.

The first time an app uses one of these, Conduit asks whether to allow it for
that app, and keeps the answer with the app. Android then asks for its own
permission if Conduit doesn't have it yet (notifications for `notify`,
`remind`, `background` and `foreground`), or opens the Android settings page
for the switch it needs (exact alarms, full-screen alerts, drawing over other apps, reading
notifications, Do Not Disturb). After **Deny** the call is
refused with a readable error and the app keeps working; the switch in
**Settings > What Hermes can see & do > Mini apps** changes it either way, and
switching it off ends what is running, cancels the reminders and the refresh,
and removes the notifications. An update of the app keeps its answers;
removing it, or saving it from another bot's chat, forgets them. As with
`hermes.ask`, only the app's own top-level page can call it, and not while its
dashboard is behind App Lock. Pages and frames from elsewhere get no camera,
microphone or location either. Keeping the screen on and vibrating need no
bridge: a page can use `navigator.wakeLock` and `navigator.vibrate`, after
checking that they are there (an old WebView has no `wakeLock`).

An installed copy has no `hermes.device`: its address in Chrome doesn't prove
that Conduit served the page (see the known limit below), so what the person
allowed the app could reach another app on the phone.

**Install app** makes the mini app a real Android app through Chrome.
Conduit runs a small web server on the phone's loopback address only
(`127.0.0.1`/`::1`, port 47417; the debug build uses 47418), and serves each
app at `http://<id>-<instance>.localhost:47417/` with a web manifest, icons
and a service worker. Chrome sends every `*.localhost` name to the phone
itself and treats it as a secure context, so the card opens that address in
Chrome and Chrome's menu offers **Install app**: the app gets its own icon
and app-drawer entry, has no Conduit badge, and can use notifications,
camera, microphone and location with Chrome's permission prompts. The
service worker keeps the page (and any CDN scripts, styles, fonts and
images it loaded) cached, so an installed app opens even when Conduit isn't
running; while Conduit is running it loads the latest version, and
`hermes.ask` works. A new version of the app, or of the worker itself,
reloads an open copy once, so it never stays on stale HTML. If Conduit is
busy, answers with a server error or can't read the saved app, the cached
page opens instead and the app keeps its data. Offline,
the cached copy opens for 14 days after Conduit
last served it, then asks for Conduit. Removing the app makes the server
answer `410 Gone` the next time the installed copy opens with Conduit
running: that page clears the copy's `localStorage`, `sessionStorage` and
IndexedDB, and the worker deletes its caches and unregisters (the installed
icon itself has to be uninstalled by hand). Once an app has been opened in
the browser, Conduit starts the server whenever it starts, even with no apps
left, so removals still reach installed copies.

The server answers only a Host it knows: the address's 64-bit instance is
unguessable, so it keeps out DNS rebinding, websites, and other apps on the
phone that don't already know the app's address. `hermes.ask`
(`POST /api/ask`, or `/api/ask-photos` with photos) additionally needs the app's own `Origin` and
`Sec-Fetch-Site: same-origin`, which browsers set and pages can't fake.
A prompt can be up to 32,000 characters.
Requests are limited to 16 KB of headers and 256 KB of body, one per
connection, with a 5 s per-read timeout and a 10 s deadline for the whole
request. The server binds both `127.0.0.1` and `::1` and refuses to start if
another app holds either (a phone without IPv6 loopback runs on IPv4 alone).
Only a question with photos may be larger: about 17 MB of body, allowed once
its address, `Origin` and the rest have been checked on the headers alone, and
two such questions at a time.

An app whose dashboard uses App Lock never runs outside Conduit: the card
offers **Add to home screen** (a shortcut into Conduit's own viewer) instead
of **Install app**, and the server enforces it too, unlocked or not. Turning
App Lock on retires copies already installed: the server answers `423` to
the page and to an `hermes.ask` in flight, the page clears the copy's
storage, and the service worker drops its cache and unregisters. A copy that
can't reach Conduit stops opening offline after 14 days.

Known limit: Chrome identifies an installed app by its `http://…localhost`
address, not by Conduit. If another app on the phone takes port 47417 while
Conduit isn't running, it can serve pages at an installed app's address and
read what that copy stored in Chrome. A page it served that is still open or
cached when Conduit returns keeps the app's browser identity, so it can also
use that app's bounded `hermes.ask` capability (submit prompts and receive
replies as the saved profile) while the normal instance, App Lock, dashboard
and quota checks pass. It still can't reach Hermes credentials, the
unrestricted Hermes connection, Conduit's own data or other apps' storage.
Conduit narrows the window by holding the port whenever it runs. Apps that
keep sensitive data belong in Conduit's own viewer, which has no such
exposure.

**Settings > What Hermes can see & do > Mini apps** lists every saved app with
**Open**, **Install app**, today's agent calls, a switch for each phone
feature the app has asked for, and **Remove app** (a second tap within 5 s
confirms). Its **Scheduled** section lists every reminder and background
refresh with **Cancel**, and **Remove app** cancels them all, along with the
app's notifications.

### QR pairing scanner

The sign-in screen's **Scan Code** button opens the camera sheet (**Scan
Code**). It reads QR codes only (CameraX with pinch-to-zoom, tap-to-focus,
and on-device ML Kit decoding; images never leave the device) and accepts a
`conduit://connect` link (opening the **Sign-in code** confirmation sheet),
a plain dashboard address with or without a scheme (checking it, or warning
when it names Hermes' own `localhost`; scheme-less addresses default to
`https://`, and public `http://` addresses are rejected as unreadable — enter
a full HTTP address manually when needed), or Conduit for desktop's
`conduit://signin` code, acting the moment a usable code is seen. Under the
camera, a copyable **Ask Hermes for a sign-in code** card gives the prompt
that asks Hermes to print a `conduit://connect` QR code. A code Conduit
cannot sign in to keeps the camera looking and shows a brief floating notice
pill ("That code isn't a dashboard address."). If camera permission is
denied, the sheet offers **Open Settings** and starts the camera once
permission is granted; if the device has no camera, it says to type or paste
the address instead.

## Chat, workstreams, and rich rendering

A stored chat is marked read when you open it and when a new reply finishes
in view at the bottom of the chat. Scrolling up keeps unseen replies unread.

### Messages sent while offline

A message sent while the connection is down waits in the chat ("Sends when
connected"). Waiting messages are stored encrypted on the phone
(`EncryptedSharedPreferences` under `conduit_chat_outbox`, which is not
backward-readable by older app versions; older plaintext `held-sends.json`
files are migrated once on launch behind a durable completion marker before
best-effort deletion, retried on subsequent launches if deletion fails), capped
at 200 entries with a 7-day TTL, cleared on Sign Out, and wiped per dashboard
when a dashboard is removed or replaced with a different account at the same
address (switching dashboards preserves each dashboard's queued messages). When
the connection comes up, an open chat sends its own. For a chat no screen has
open, a background `JobScheduler` drain resumes it and sends its plain messages in the order they were typed, only to the dashboard
they were written for, reusing a stable `submission_id` so retries dedupe on
Hermes 0.23+. Messages stay saved until their send returns, and a mid-send
crash is reconciled against the resumed transcript before retrying. Steer,
queue, and interrupt messages wait for their chat. If a background send is
refused permanently, the message stays in the chat marked **Failed to send**
with **Retry** and **Dismiss** actions (and its draft and reply quote are
restored into an empty composer); if the chat is off-screen, a local
notification with a **Retry** action respects your lock-screen privacy
setting.

### Thinking orbs (activity-mapped working states)

Active bot work uses procedural dotted working-blue orbs (`ConduitOrb`, ported from `thinking-orbs`) whose geometry reflects what Hermes is doing: orbits for general working, a scanning globe for searching/reading/browsing/loading capabilities, a twisting cube lattice for terminal/coding/editing, a node web for delegating/messaging/MCP, and a flowing ribbon for thinking. Orbs appear alongside readable status text on the chat working/streaming line, running session rows, Bots Home portrait pills and list rows (keeping standard non-orb indicators when waiting on your approval or input), BotWork cards/marks, and capability/Skill Hub loading states. Under Reduce Motion, Battery Saver, moderate+ thermal throttling, or when off screen, orbs freeze to a deterministic still frame with zero animation loop work.

### Needs You

Chats and workstreams that wait on you are gathered from the host's waiting
list (`GET /api/plugins/conduit_push/waiting`): approvals that need a
decision, questions a bot asked (including questions asked past their turn,
while the bot already went ahead), and workstreams waiting on their own
(cut off before finishing, or needing you on the bot's screen). Counts badge
the Bots and Chats surfaces. Opening an approval or ordinary question
scrolls to its inline card in the chat; questions already acted on and
self-waiting workstreams are handled by their workstream bar or Work panel
instead.
The list is read when Bots or Chats comes on screen and every 20 seconds while
it stays there; answering an approval, or Hermes withdrawing it, takes it off
at once.

### One alert per Pulse turn

Over Direct Connection a Pulse turn (morning brief, follow-up, noticed item)
alerts by its Pulse card, with the picture of the bot Pulse runs as. The same
reply in Pulse's hidden chat is not announced again. A reply there with no new
card behind it (a chat in that hidden chat, or a follow-up retold on a card
already notified) still alerts, after up to two minutes while Conduit waits for
the card. If it cannot read the host again in that time, or stops checking
because you left the app, the reply is announced without waiting any longer.

### Selective notification auto-dismissal

While Conduit is open and unlocked in the foreground, incoming push and Direct
Connection notifications for the active dashboard stay quiet (matching iOS) so
replies from the main bot, worker bots, and finished tasks never interrupt you
in-app; alerts for other dashboards, incoming calls, and explicit test
notifications still deliver. With Direct Connection, an alert counts as seen
only when its own chat is on screen: while another screen is open it waits, and
shows once you leave the app unless you have opened that chat, answered it,
muted it, or switched that type off by then. Opening the chat also settles
the same reply if polling falls back to the session list. A failed turn heard live isn't
kept this way, and the host lists a reply for about ten minutes, so one held
longer can be missed. When Conduit is in the background, replies,
failures, and finished tasks from the same conversation collapse into a single
Android `MessagingStyle` notification that stacks up to 25 recent messages
(8 on Android 11 and older) instead of posting separate notifications (with each bot's workstreams grouped into its
main Bot Chat and counted as one conversation, and each message naming its
scheduled job, workstream, or project, while actionable approvals and
questions remain separate so inline actions stay intact). Opening Conduit does
not sweep earlier notifications already in the shade; those are dismissed only
when you view or act on the specific thread they belong to:

- **Chats and missed calls:** opening a chat (or marking it Done) clears its
  delivered reply, failure, and missed-call notifications for that chat while
  leaving pending approvals and questions active until answered. Archiving or
  deleting a chat clears all notifications for that chat.
- **Assistant overlay:** the chat open in the assistant overlay counts as on
  screen, including a new chat whose session resolves after the first send. Its
  exact session, profile, and dashboard clear delivered reply notifications and
  suppress new reply/failure notifications while the overlay is active; other
  chats still notify. Closing or leaving the assistant, opening the chat or a live call in
  Conduit, turning the screen off, or a new assistant launch releases that hold,
  so background chats notify normally again.
- **Approvals and questions:** answering an approval, finishing a clarify
  prompt, or answering/dismissing an **Asked you** coordination question
  dismisses that waiting notification (and any failed-answer retry notice).
  Server withdrawals (`approval.settled`, `request.cancel`, `clarify.expire`)
  and resuming a chat whose prompt already cleared also retire stale approval
  or clarify notifications without disturbing unrelated waits.
  An approval that timed out or was answered elsewhere keeps its card, without
  buttons, and says so until the next message; one opened from its notification
  is checked against the host's waiting list when the chat opens and every
  20 seconds while it waits, so an ended one isn't offered again. That card has
  **Once** and **Deny** alone, or **Deny** when the notification showed no
  command: its answer goes through the plugin, which takes no wider one.
- **Workstreams:** opening a workstream chat, viewing it in the wide-screen
  beside pane, or expanding its row in the Work panel clears completion and
  failure notifications for that workstream; approving/denying clears its
  approval notification, and continuing, checking, sending, stopping, or
  resolving clears its workstream wait.
- **Group rooms and Pulse:** opening a group room clears non-waiting room
  replies while keeping pending room approvals until answered (or cleared on
  disband); answering or removing a room invite clears its invite notification;
  opening **Pulse** clears delivered Pulse notifications while leaving chat
  and workstream notifications untouched.

### Ongoing turn-progress notification

While Hermes works on a turn sent from Conduit, an ongoing notification on the
quiet **Turn progress** channel (`turn_progress`, low importance, no badge)
shows what Hermes is doing (`Thinking`, `Writing`, coarse tool categories like
`Running a command` or `Searching the web`, `Waiting for your approval`, or
`Waiting for your answer`), a live elapsed timer, tool count, and context window
progress bar whenever Conduit is in the background (while Conduit is open and
unlocked in the foreground, running turns stay tracked silently and publish as
soon as you leave the app, and turns that finish in-app do not post a
`Finished` notification).

- Tapping the notification (or its **Review** / **Open chat** action while
  waiting on you) opens that chat directly.
- Honors **Lock-screen privacy**: under **Generic**, the chat title and bot
  name are redacted to `Hermes`.
- Updates throttle to every 2 seconds while bypassing immediately for user
  waits (`approval` / `input`) and completion (`Finished`, `Turn failed`,
  `Stopped`). Finished turns auto-clear after 5 minutes (or immediately on tap
  or opening the chat), and turns reconcile against `session.active_list` so
  finished turns do not linger.
- Toggleable in **Settings > Notifications > Turn progress** (on by default);
  turning it off immediately dismisses all turn-progress notifications. Live
  updates run while Conduit is connected (foreground or Direct Connection
  background service); FCM/UnifiedPush background relay updates for killed
  processes are not yet wired.

### In-chat private-input cards (passwords, logins, and codes)

When Hermes needs a `sudo` password, a skill/setup secret (`secret`), a
password-manager master password (`vault.unlock_prompt`), a website login
(`vault.save_login`), or a one-time verification code (`vault.code`), Conduit
renders an inline private-input card in the chat transcript matching iOS
`InputPromptCard` and answers the server→client request directly on the socket
(`{value}`, or `""` when skipped/declined).

- Typed values live strictly in local card UI state, are cleared as soon as the
  card settles or expires, and are never written to the transcript cache or
  logs. Masked fields include a show/hide eye toggle to inspect what you typed.
- `vault.save_login` and `vault.code` carry Android autofill hints
  (`username`/`emailAddress`, `password`, `smsOTPCode`), while the composer,
  clarify, `sudo`, `secret`, and `vault.unlock_prompt` fields opt out;
  submitting or dismissing cancels autofill so site logins aren't saved under Conduit.
- Open requests are restored from `session.resume`'s `open_requests` when
  reopening or reconnecting to a chat, expired on `request.cancel`, and
  reachable via the chat's waiting jump button.

### In-chat connect cards (apps, MCP servers, plugins and skills)

When Hermes connects or installs something from a chat and waits on you, the
chat shows a connect card, matching iOS `ConnectionCard`, with a row for each
app, MCP server, plugin or skill.

- **Connect** opens an app's sign-in page in a browser tab, and coming back to
  Conduit tells Hermes to check the account right away. **Try Again** asks for a
  new page when the old one failed or expired, and **Skip** leaves that app out
  while the others go on.
- When Hermes suggests apps, **Browse Apps** opens the apps page with the
  suggested ones first.
- An install or a server's setup shows the keys it asks for, what an MCP server
  runs or contacts, and a catalog item's tier and security scan, with
  **Install** (or **Connect**, **Turn on**, **Turn off**, **Remove**) and
  **Skip**.
- **Continue** lets Hermes carry on without what isn't connected yet. Sending a
  message while the card is open does the same first.
- Rows follow Hermes' progress and keep their outcome when the card is done.
  Leaving the chat and coming back restores an open card, and the chat's waiting
  jump button and the turn-progress notification treat it as waiting on you.
- Typed keys live only in the card, go once with the approval, and are never
  written to the transcript cache or logs.
- A card that suggests apps lists them, but browsing the app directory isn't on
  Android yet.

### Background review (**Settings > Models & providers > Helper models**)

Besides its model, **Background review** has an **Automatic review** switch,
how many of your messages pass between memory reviews, and how many tool steps
between skill reviews (0 turns that one off). With the switch off, Hermes
reviews a chat only when you ask with `/refine`. All three are saved in the
profile's config on your Hermes host.

A helper model that runs on an endpoint of its own names that host. Picking a
model from another provider moves it off.

### In-chat model and reasoning picker

Picking a model or reasoning effort inside a chat switches only that session
(`session.mutate` `operation: "model"` on session-authority hosts, or
session-scoped `config.set` on older gateways), leaving the profile default in
**Settings > Models & providers** / **Edit Bot** and the bot roster unchanged.
The picker reads the session's active model from `session.resume`,
`session.info`, `session.control.update`, and `session.usage`, queues picks
made before `session.create` finishes, and shows a notice when a mid-turn
switch is deferred until the current reply finishes.

The pin at the end of a model's row keeps it in **Pinned**, above the
providers. **Recent** follows with up to five models switched between lately,
once the catalog has more than eight models. A pinned or recent model that
Hermes no longer lists is hidden, and returns if the model does. With more than
one provider, tap a provider's header to fold its models. Search matches every
word against model and provider names, and looks inside folded providers too.
Pins, recents, and folded providers are kept on the device per dashboard, and
are forgotten when the dashboard is removed.

### Goal, loop and heartbeat above the composer

A chat with a standing goal, loop or heartbeat shows each one above the
composer: how far the goal is (`turn 3 of 20`), how often the loop or heartbeat
runs, what it is for, and a loop's end condition. Set them with `/goal` (`/goal
add` for an extra criterion) and `/loop`; Hermes runs both. The ⋯ menu on a row
pauses or resumes it, takes off a goal's extra criteria one by one, or ends it.
Ending one, or removing every criterion, asks first. Hermes' answer shows under
the rows for a few seconds; a refusal stays until the next action. Changes made
on another device show up by themselves. The menus are off while Conduit is
reconnecting. The rows step aside while an approval waits or `/` or `@`
suggestions are open, and on a phone held sideways while the keyboard is up.

Three things differ from iOS. Resuming a goal also sends the turn Hermes hands
back, so the goal goes on at once (after the reply that is running, if there is
one). A loop that sets its own pace shows the pace it has now, and a loop
started with `--times` counts to that number. A Hermes without
`session.control.read` shows no rows; the commands still work.

### In-chat notices

Hermes `notification.show` events appear as muted in-chat rows (`info`,
`warn`, `error`, `success`) with their leading symbol replaced by a level
icon. A notice with a longer explanation opens on tap; long-press offers
**Copy** (text and detail) and, while connected, **Remove**. Keyed notices
update in place, and `notification.clear` removes a keyed notice from its
chat or, with `scope: "account"`, from every chat. Notices are kept on the
device per dashboard and profile (Hermes never stores them), so they survive
chat reloads and offline restores.

### Composer: attachment size

**Settings > Chat > Attachments** sets the largest file the composer takes: 8,
16, 32, 64 or 100 MB (the default). A file up to 11 MB goes to Hermes inside
one chat message; a larger one is uploaded to the dashboard first
(`/api/files/upload-stream`), read from storage as it goes out. 100 MB is what
that route takes. If Hermes is behind a proxy, the proxy's own upload limit
applies as well (nginx allows 1 MB unless `client_max_body_size` says
otherwise), and Conduit says so when an upload is refused for its size.
Leaving the chat stops an upload that is still running. A picture over
2048 px is sent as a JPEG (a PNG if it is see-through) of at most 4096 px and
about 3.75 MB, or 3072 or 2048 px when it would be larger than that. With more
than 34 pictures in a message, those over 2048 px are made smaller still, to
help the message stay within the 128 MB Hermes takes.
Sent pictures show as one mosaic of up to nine; past nine the last tile says
how many more there are. A GIF too large for one message goes as a
file. Files in group rooms have their own limit, see below.

Conduit sets no limit of its own on how many files and photos one message
carries: **Photo library** takes as many as the system picker allows in one
go (100 on Android 13, 150 on Android 14 and later), **Document or file**
takes several at once, picking again adds to what is already attached, and a
share keeps every file it brings. What Hermes admits is a separate limit:
stock Hermes takes at most 10 pictures, audio files or video clips as
attachments in one message (`prompt.submit` attachments, and the staged
`image.attach_bytes` / `media.attach_bytes` queue;
`gateway/session_ingress_media.py` `_ATTACHMENT_LIMIT`), and bounds their
total size (`gateway.max_inbound_media_bytes`, 128 MiB by default). Other
files travel as `@file:` references in the message text, which Hermes does
not count. Sending more than 10 pictures or clips in one message needs the
host's limit raised.

### Composer: pasted pictures

A picture on the clipboard (a copied screenshot, an image copied from another
app) pastes into the chat composer as an attachment: with **Paste** in the
field's menu, with Ctrl+V on a hardware keyboard, or from the keyboard's own
clipboard, screenshot and GIF suggestions. It is staged like a photo from the
library, so the attachment size limit in **Settings > Chat** applies. When
words were copied along with the picture, only the picture goes in, as on
iOS. A copied link to a picture stays a link, and the full-screen editor takes
text only, as on iOS.

### Composer: mentions and slash commands

Typing `@` at the start of a draft (or after whitespace) suggests bots by
tag or name; picking one inserts `@tag` followed by a space. The same rule
drives both the chat composer and the group-room composer. The sent message
also carries a note telling the agent which bot each tag means; the note
stays in the transcript but is hidden from the user's bubble, and from
copy, quote and edit, so editing a tagged message resends one note. A
draft that starts with `/` (leading whitespace aside) suggests Hermes slash commands
as you type the command name, then completes the first argument word (for
example `/fast ul`). Full slash-command handling (steer and queue,
approvals, clarify cards, attachments, quote/react/copy, branch/retry/pin,
and the context meter) is covered in the [README](../README.md) feature list
and the [wire-protocol notes](protocol/plan2.md).

`/new`, `/reset`, and `/clear` start a new chat with the same profile. A Bot
Chat is one continuous conversation, so there they compact the same chat
instead and say so. With attachments waiting in a Bot Chat, or when it can't
be compacted yet, nothing happens and the draft stays.

### Tasks: Kanban boards and scheduled jobs

The **Tasks** tab is split into **Kanban** and **Scheduled Jobs**.

- **Kanban boards.** Boards show as lanes (including review and done) with
  quick-move between lanes, subtask progress, and meta pills. The task detail
  sheet shows subtask progress, comment timestamps and comment/link meta
  pills, plus linked tasks under Blocked by and Blocks that you can tap to
  open. **New task /
  Edit task** (the composer sheet) lets you pick an assignee (the resolved
  default, one pinned roster profile, or **Parked**, which leaves the task
  unassigned by omitting the field on create), a workspace kind (**Scratch**,
  **Worktree**, or **Directory**, with a path override where applicable),
  and a priority (Normal, High, Urgent, Critical). Board settings and
  creating a new board live in the board editor sheet: the slug is derived
  from the name like Desktop (or typed by hand on creation) and is immutable
  afterwards, and the sheet edits the name, description, project and default
  workspace (Project Default, None / Scratch, or a custom directory) with a
  diff-only save.
- **Scheduled Jobs (Cron).** Jobs can be created, edited, run on demand,
  paused, and deleted. The list and run history wait up to 35 seconds for
  Hermes to answer, then offer **Try Again**. When the notifier plugin reports
  `cron-push-outcomes`, each run in **Run history** also shows what its
  notification came to (notified, not notified, failed, uncertain or still
  sending), with why when the plugin gives a reason the app knows. It is about
  the notification only, not whether the job succeeded or anyone read it; runs
  with no record show as before. **From a blueprint** starts
  from one of Hermes' ready-made automations (`GET /api/cron/blueprints`): each blueprint
  carries a default schedule in Hermes' own words and a short form whose
  blanks are times (`HH:MM`), choices, free text, or weekday sets; blank
  optional fields stay unset. The editor's **Advanced** card folds away
  script, run mode, change monitor, skills, and continuity settings, so
  the everyday form stays short; its summary line stays visible because
  what can hold a job back matters. **Pins** are kept on this phone only
  (Hermes has no pin for a job): pinned jobs sort first, in the order you
  pinned them, and a deleted job's pin goes with it. When the connected Hermes
  supports the scheduled-job Inbox, **Delivery** also offers **Inbox**
  (`deliver: inbox`), which is hidden and stripped automatically if a job is
  switched to **Script only**.

### Scheduled job reports in a Bot Chat

A finished report that a scheduled job shows in its Bot Chat is a card: the
job's name on up to two lines, the time and a six-line preview. **Show all**
opens the full Markdown and **Show less** folds it. **Settings > Chat > Open
reports in full** starts every report open (off by default).

A report the bot acts on is the same card, folded to one line (the job's name
and the time) above the bot's reply. Tap it to open it. It always shows, as its
reply would otherwise have no visible cause.

- **Quote** puts the job name and report in the composer. In an open report,
  select a passage first, then tap **Quote** on the card or in the menu, to
  quote only that.
- **Copy** copies the report as plain text.
- The speaker reads the report with Read Aloud, folded or open, and only on a
  tap.
- An open report draws the pictures the run delivered; tap one to see it full
  screen. Other files, a picture that can't load, and pictures in the folded
  preview are listed by name.
- A list with long items has a little more space between them.

### Scheduled-job Inbox

Scheduled jobs delivered with `--deliver inbox` appear in a profile- and
dashboard-scoped **Inbox** (`inbox.list` / `inbox.read` JSON-RPC) rather than
cluttering Bot Chat, sharing the server's `last_read_at` read/unread state with
Hermes Desktop and Web:

- **Entry points & unread badge:** When the connected Hermes supports Inbox,
  an **Inbox** shortcut pill appears under the Bots Home title and an Inbox
  button appears in the Chats top bar, both showing an accent dot while unread
  runs exist (`V2Tab.INBOX` is also registered as an optional page tab). Older
  servers answering `-32601` hide these entry points and stop background
  polling until sign-out or dashboard switch.
- **Reading & replying:** Reports list newest-first in one card per day, with
  the time each arrived, a job name of up to two lines, a 2-line preview, and
  a **Running** pill while a run is still executing. Unread reports have a dot
  and a bold name. A preview is plain text: Markdown marks are dropped, and so
  is the job's name where the report opens with it in bold or before a colon
  or dash. The report is unchanged. Tapping a row opens the run's chat session
  and marks it read; swiping right or long-pressing toggles **Mark as Read** /
  **Mark as Unread** optimistically with rollback on failure. Replying to a
  finished run converts it into an interactive chat; if the run is still
  executing, the composer re-checks `inbox.list` first and blocks submission
  while preserving your draft until the run finishes.
- **Freshness:** Refreshes coalesce `sessions.changed` events (1.5 s debounce),
  re-read on reconnect, profile/dashboard switches, and foreground return, and
  run a backstop poll (60 s normally, 300 s when `gateway.ready` advertises
  `change_events: true`).

### Inbox feeds

A feed collects reports from your scripts, services and, with permission, Hermes. When the
notifier plugin serves feeds (capability `feeds`) and at least one exists, the
Inbox becomes a mailbox; without feeds, or on an older plugin, it stays the
scheduled jobs' list.

- **Mailbox:** **All unread** counts every feed but the muted ones.
  **Scheduled jobs** keeps its own count. Below are pinned feeds, your groups,
  the rest, then muted feeds, unread first. Feeds of every profile on the
  signed-in dashboard are listed, and another profile's feeds say whose they
  are. Past eight feeds a search field finds one by name, group or profile. A
  profile that can't be read is named with **Try Again** while the others stay,
  even when no feed has been read yet.
- **Your own order:** **Reorder**, beside **New Feed**, puts pinned feeds,
  folders (your groups), the feeds inside each folder and the feeds in none in
  the order you want: drag a row by its handle, or tap the handle for Move to
  top, up, down and bottom. Tap a folder to open it in place and arrange its
  feeds; one folder is open at a time, and dragging a folder closes it. A feed
  stays inside its folder. A list you arranged keeps that order, unread or
  not; the others stay unread first, then by name, with folders A to Z. New
  feeds and folders come after the arranged ones. Folders are matched by name,
  so one under a new name is a new folder. **Reset to automatic order** undoes
  all of it. Muted feeds stay at the bottom and search is unchanged. The order
  is kept on this phone for each dashboard, not synced. iOS can't reorder its
  Inbox.
- **Telling feeds apart:** In the mailbox and in **All unread** each feed has an
  icon and a colour (eight, so more feeds than that share some). The icon is
  suggested by the feed's name, then its folder (in English: Transactions gets a
  card, Backups a cloud, Travel a plane), and is the name's first letter when nothing fits.
  **Icon** in the feed's settings changes it, on this phone only. Red is kept
  for critical: a feed with an unread critical report has a red count and an
  icon beside its latest report.
- **Inbox dot** chooses **All reports** (the default), **Warning and critical**,
  **Critical only** or **Never**. The feed keeps the choice for all devices.
  Only matching unread reports from unmuted feeds count toward the dot.
  **Never** keeps even critical reports off it. Critical counts stay red.
  Other counts turn grey when none of those reports light the dot, and
  TalkBack says when a count is quiet. The feed's unread count, **All unread**,
  search, scheduled jobs and notifications stay the same.
  Older plugins still offer **All reports** and **Critical only** on this phone.
  When the plugin gains the setting, Android carries **Critical only** over
  if the feed still uses **All reports**. Any other feed choice wins.
- **Let Hermes file reports** allows Hermes to file reports from chats and
  scheduled jobs without asking each time. Turn it off in the feed's settings
  to revoke permission. Older plugins omit the switch. Reports the plugin
  identifies as Hermes' say **Filed by Hermes** in the list, on the page,
  in **Copy** and **Ask Hermes**, and when read aloud. A script writing the
  same words gets no attribution.
- **Reports:** Newest first, one card per day, 50 at a time. A row has the
  title, the body's first line without its Markdown marks, and the time; unread
  ones are bold with a dot, and only a warning or critical report has a severity
  icon. **All** and **Unread** filter the list. **Severity** (Info, Warning,
  Critical) is in the menu, and a chip shows it and takes it off while it's on.
  Search looks through the title and text of every report the host keeps, in one
  feed or in all unmuted ones. Opening a feed marks nothing; opening a report
  marks it read once it shows. Long-press turns one read or unread. **Mark All
  as Read** covers up to the newest report shown, so one that lands meanwhile
  stays unread, and it isn't offered while a severity or search hides reports it
  would mark.
- **A report:** Markdown from outside Conduit. Pictures are links, only web
  links open, and only on a tap. A body too heavy to lay out (about 1,500 paragraphs, list
  items and table rows before any **Show more**, a paragraph over 16,000 characters or a
  table over 40 columns), or with a table cell too long to draw whole, shows as text, with
  nothing left out.
  **Ask Hermes** starts a new chat on the report's own profile (while its
  dashboard is still the signed-in one) with the report
  in the composer, in full; nothing is sent until you send it.
  The speaker reads the title and text with Read Aloud, not the links, only on a
  tap and while the report's dashboard is the signed-in one; reading carries on
  after you leave the report, as it does after leaving a chat.
- **Notifications:** These need Direct Connection for now: the relay doesn't
  carry feed reports yet. Each feed's own setting decides, as the notifier's pushes
  do: **Off** and muted feeds never notify, **Badge only** (the default) only
  for a critical report, **Notify** for every report, **Time-sensitive** on the
  Approvals channel. A tap opens the report itself on the dashboard and profile
  that sent it, switching saved dashboards when needed and waiting for a call to
  end, and a Direct Connection notification has the time the report was filed.
  Direct Connection looks for new reports about every 20 seconds, or every
  minute in the background while the chat connection stays open (2 minutes on
  metered data, 3 on battery saver); a profile's first ever report can take 5.
  With Instant background delivery off, Android's own background checks find
  them, about every 15 minutes. While Conduit is on screen a new report only
  shows in the Inbox, and its alert follows once you leave the app if it is still unread
  (a profile's first check only notes where its reports end, so none before it
  alerts). A check takes each profile's newest 20 unread reports, and
  its newest 20 critical ones when more came, up to a day old; the rest wait in
  the Inbox. A report that a relay push already announced isn't announced again.
- **Managing feeds:** **New Feed** takes a name, how it notifies and, with
  several profiles, which one keeps it. A feed's **Settings** (long-press it, or
  its page's menu) change its name, folder, pin, mute, notifications and how
  many days its reports stay (1 to 365; fewer deletes older ones at once), give
  its senders' address, token and (while the listener is listening) a test
  command to copy, make a new token
  (replacing the old one now or in a day) and delete it with its reports. The
  token is read only to be copied and never shown or kept.
- **The listener:** One on the Hermes host takes every feed's reports; the first
  feed turns it on. Its owner can turn it off, choose who reaches it and, unlike
  on iOS, change its port (1024 to 65535) when another program has it. Each
  change says what it does to the whole host and asks first.

### Groups and rooms

Hosted group rooms are listed, created, opened, stopped, and disbanded
from Bots Home and from chat links (gateway `groups.*` calls). A room opens on
up to 500 of its newest events (iOS: 200), or fewer if the host gives fewer at
once, and keeps up to 1,000 while it's open. Room bubbles
support whole-message text selection and plain-text copy (via the quiet action
menu beside each message). A room has a lead bot that routes turns (shown with
a crown in the status strip), turn limits that pause the discussion until you
continue it, and room
settings for purpose, notes, and routing. Room files are uploaded through
the host's notifier plugin and inserted above your message as an `@file:`
line. The host takes 50 MB per file, or 16 MB in a linked room whose agents
belong to other people's hosts, and a lower attachment limit in Settings › Chat
counts here too. A file is read from storage as it goes out, one after another;
leaving the room stops the upload. A proxy in front of Hermes may take less.
Receiving and answering room invites is built (an invites section and a join
card). Still **not built**: creating and
managing Links with friends' Conduits, sending or drafting invites from
Android, per-room pictures, reading room pictures back, and Hermes' own
native room-attachment route (the plugin route is used for every upload).

### Workspace files

The Folder/workspace browser reads one root at a time through the host
plugin's tree (`/api/plugins/conduit_push/workspace/…`), falling back to
Hermes' own `/api/fs/list` names-only listing on older hosts. **Recent**
shows what changed lately. Opening a text file draws Markdown as Markdown
and any other text with line numbers; pictures open in the picture
viewer; a file the host calls binary says so. Opened files are cached on
this device: a reopen is validated against the listing, Refresh re-reads
anyway, and when the host cannot be reached the last copy shows silently
(only a file with no cached copy reports the failure).

When the host plugin serves the folder, a field above the tree searches the
whole folder picked at the top, not only the one the breadcrumb ends in, by
name and inside files. It asks once typing settles. **Names** lists files and
folders with the tree's own menu; **Inside Files** lists up to five lines of
each file, and a line opens the file there, Markdown as its source. A folder
opens in the tree, and Back returns to the search, then clears it, then leaves.
A text file opened from a search is always read from the host, so one that went
since says so instead of showing an older copy. After a change or Refresh the
search runs again, and it survives rotation. The host looks for 8 seconds and at
20,000 files at most, inside those up to 2 MB, and gives at most 200 of each
kind; Conduit says when it stopped early, but not when a file has more than five
lines. An SSH search has neither limit on files and gets up to 30 seconds; a
plugin before 0.350.13 can cut a very large answer there without a word. The host runs two searches at a time, so Conduit asks a busy
one again for about ten seconds. Conduit keeps no record of what you search for,
but the words are part of the request's address, which Hermes or a proxy may log.
Without the plugin, a note says what to update.

When the host plugin serves the folder, you can also change it:

- **+** makes a New Folder or New File in the folder the breadcrumb ends
  in. A new file opens in the editor.
- **+** also offers **Upload Files**, which opens Android's file picker. The
  files go up one after another, 25 MB each at most, and a name that is taken
  is refused, never replaced. A dialog counts them and can **Stop** the upload.
  When some didn't go up, it says which and why.
- A long press on a row, or its **⋯** button, offers **Rename**,
  **Move**, **Duplicate** and **Delete**. A delete is permanent and takes a folder's whole
  contents, including files Conduit doesn't list, so it always asks first.
- **Move** opens a sheet with the open folder's folders, one level at a
  time. It doesn't list the folder that moves, and **Move Here** is off where
  the entry already is. A name that is taken there is refused, never
  replaced. The host lists at most 2000 items of a folder; the sheet and the
  tree say when there are more. A folder past that limit can be found by a
  search, but not shown in the tree: opening it says so and keeps the search.
- **Duplicate** makes a copy beside the entry ("notes copy.md"). When the
  plugin reports `workspace-copy`, **Copy** remembers one file or folder, and
  a folder's menu or **+** then offers **Paste** under the same root. A paste
  keeps the name when it is free there, else it gets a copy name, so nothing
  is replaced. The plugin leaves files that hold keys (`.env` and the like)
  out of a copied folder, and Conduit doesn't say so.
- **Edit** in the file viewer opens a plain text editor. It takes UTF-8
  files up to 256 KB with one kind of line ending, and keeps the file's
  line endings and byte order mark.

A save never silently replaces someone else's edit. If the file changed on
the host after you opened it, Conduit asks whether to replace it or keep
editing. It compares the text right before saving, and the host compares the
date. On an SSH profile dates have whole seconds only, so an edit that lands
between those two checks can go unnoticed. A change without a clear answer
from the host is never sent again on its own: Conduit reads the folder or
file again and says what it found.

An upload skips a file that can't be read, is too large, or whose name the host
wouldn't keep as it is: Conduit doesn't change names. It also goes on after the
host refuses one file. Any other failure ends it, and the files left are named.
A file cut off while it was being sent may have arrived, so Conduit says that
and doesn't send it again. An upload has no time limit, but two minutes without
progress while a file is being sent end it. Reading a file from the app that has
it can take as long as that app needs, for example to download it first; **Stop**
ends that too. An upload survives rotation and a screen opened on top. It ends,
without a summary, when Android ends the app or the screen that holds the Folder
closes: the Folder's own page, or the chat or Sessions when it was opened inside
one of them. After a switch to another dashboard at most the file being sent goes
on, to the first one, and the summary may not be seen. The plugin takes 240 file
requests a minute for each profile and an upload uses two for each file, so a
large pick of small files can end early, with the files left named. A proxy in front of Hermes may take less than 25 MB. On an
SSH profile the host gives each file 25 seconds to reach the other machine, so a
large one may end up unconfirmed. An unconfirmed file there may also be
incomplete, because the plugin can leave a part of it when its connection to the
other machine drops: check its size.

A draft survives rotation and a screen opened on top, and always saves to
the dashboard it was opened from. It does **not** survive Android ending the
app's process, or switching dashboard in Settings.

Files and folders whose path starts or ends with a space can only be read,
because the plugin strips those spaces and would change another file. Before
it makes, renames or deletes anything, Conduit checks how the host reads the
path, and sends nothing when it leads elsewhere: the host could change what a
link points to. So links can't be renamed or deleted here, except a link to a
folder on an SSH profile, where only the link itself changes. Moves, copies
and uploads are stricter: they send nothing for any link, or into one, on SSH
too. Moves and copies aren't
offered for a name that starts or ends with a space, which a move
would lose. A link to a file
inside the open folder can be edited when the files are on the Hermes host
itself: the save goes into the linked file and the link stays. On an SSH
profile, or when it leads outside the folder, it can only be read. With Hermes' own
listing (no plugin) nothing can be changed. **Not ported**: dragging to
move, file
tabs, syntax colours, the Markdown toolbar, hiding configuration values, and
editing from Artifacts or chat cards.

### Artifacts

The Artifacts browser lists what a chat or a profile produced (host plugin
route `/api/plugins/conduit_push/artifacts`, 60 rows per page, with kind
filter and text search). Opening an artifact reads its bytes from the host
through Hermes' file route (`/api/fs/read-data-url`, bounded by the
gateway's 16 MB read). **Saved artifacts** (on-device pins that keep a copy
of each file) are **not ported**.

### Live Pages

Ask Hermes for a page you'll come back to (a tracker, a checklist, a
calculator) and it publishes one with `conduit_page_publish`. The page draws
in the reply that shows it (`::page{id="…"}`), and **Open** draws it full
screen. There, **Version** goes back to an older version, and **More** has
**Reload**, **Share** (the page as an HTML file), **Add to home screen** and
**All Live Pages**. **Add to home screen** pins the page's icon, named after
the page; a tap opens its newest version full screen in Conduit, with the
usual sign-in and App Lock, and what it saves still goes to the host. The
icon follows a renamed page the next time the page is read. A page, its
profile or its dashboard that is gone says so instead of opening another
page, and with no connection the page offers **Try Again**. The icon is a
shortcut only: there is no offline copy. A launcher that can't add icons
says so. A reload that fails keeps the copy on screen and says why. Open **Places > Live Pages**,
use the Live Pages button on Artifacts, or turn on the separate Live Pages
tab in Edit Tabs. The list shows every page of the profile and of your
other bots, each under its bot's name, the one updated last first. Search it by
title, description or bot, tap a page to open its newest version, pick an
older one from its **Version** menu, or delete it from the host. Reading a
reply aloud skips the line that draws a page.

What you enter is saved on the host through `window.hermes.storage`, so it is
there next time and on your other Conduits, and Hermes can read it. A page
runs in the same sandbox as a `::preview` page: no network, no navigation and
no messages to Hermes. An older version, or
one a reply names, is read-only: it shows the page's saved data but can't
change it. Needs a Conduit plugin with the `pages` capability.

Tap a file on a Live Page to choose **Open**, **Save to Files** or
**Share**. A page can check for `window.hermes.openFile` and call
`window.hermes.openFile(path)` in a click handler. The path must match a
file listed in Artifacts on the same dashboard and profile.
The Promise resolves with `undefined` when Conduit offers the choices.
It rejects with an `Error` whose message is `not_allowed` (no tap),
`not_listed`, `gone`, `too_large`, `busy`, `bad_request` or `unavailable`.
Conduit reports `unavailable` for older plugins without `artifact-file`.
The page never receives the file contents.

### Moving bot pictures

**Choose GIF or Video** in New Bot and Edit Bot takes a GIF, an animated PNG or
a video from the system photo picker and turns it, on the phone, into a looping
square animated PNG, which Hermes stores and syncs like any picture. It keeps
the frames that start in the first 6 seconds, at most 72 of them and 2 MB,
without sound. **Save** and
the other picture buttons wait while it is prepared, and leaving the editor
stops the work. A still picked there is used as a photo. Animated WebP, HEIF
and AVIF are refused. **Choose Photo** still keeps only a GIF's first frame.

The picture moves on Bots Home's portraits, in the bot overview's header and in
the editor. Lists, chats, pickers, notifications, widgets and shortcuts show its
first frame. It stays still with animations removed, in Battery Saver, when the
phone is hot, and out of view; the portraits also stop under an open overview.

### Bots Home with one bot

With one bot showing in the grid layout and no categories (other bots may be
hidden), Bots Home is that bot's own page: its portrait, its last reply, an Ask
field, what needs you, a few chats and its open work. What you type in **Ask** is sent in
the bot's chat, which opens, and leaves that chat's own draft alone. While a turn
is running it goes as the next one. If you leave Bots Home before the chat is
found, nothing is sent and the words stay in the field; if you leave the chat
while it is still opening, they are sent in the background. A slash command waits in the chat's composer
instead. If the chat can't be looked up, or there is no connection, nothing is
sent and the words stay in the field. The **last reply**, beside the portrait, is the newest thing the bot
itself said in that chat, read from its history: scheduled reports, tool steps
and your own messages are passed over. It shows once connected, and not at all
when there is no reply. On a phone it also makes way while a row below needs you.

Two rows can show under Ask, and neither is there when it has nothing to say:

- **Needs you:** the newest question or approval the bot is waiting on, with its
  chat's name. A tap opens that chat, room or workstream. With several waiting,
  the row counts the rest and opens the list of them, or the one it names when
  an older plugin only counts the others. The portrait keeps its
  ring and leaves the count to the row.
- **Critical:** the bot's newest unread critical report from an Inbox feed that
  isn't muted. A tap opens the report. Everything else stays behind the Inbox dot.

**Chats** lists up to
three chats to pick up again, whatever filter the Chats tab has: pinned chats
in their order (a pinned scheduled run too), then the newest ones not marked
Done. Chats from sources that Show in Chats hides are left out. A tap opens the
chat, and **Show All** opens the Chats tab. The section shows only while Chats
is on that bot's profile and has a chat to list. Done marks come from Hermes,
so a chat marked Done can show there until the connection is up.

While Chats shows and the page is at least 600dp wide inside its margins, as on
an unfolded foldable, the page has two sides: the portrait, last reply and Ask
on one, and what needs you, chats and work on the other. Large text keeps one
column.

**Work** comes after the chats, up to three rows of it. In one column it folds
into a line with how much is active and the first one's name; a tap opens it.
With no chats to show, or on a wide screen, it is open.

The two rows, the Chats section, folded work and the two columns are Android
only: iOS shows the bot's work there and not its chats.

### Bots changed on another device

A bot renamed, or given or losing a photo, in a desktop app or on another phone
changes here without a restart: when you come back to Conduit, when you open its
chat, and within half a minute while Bots is on screen. The new name and photo
show in Bots, the Chats profile switcher, the chat, new notifications and the
launcher's chat shortcuts; a removed photo goes back to the bot's default face.
Until Hermes answers, the last known name and photo stay.

A photo is downloaded again only when it changed. Hermes doesn't announce that,
so Conduit asks its plugin, which needs the `bot-picture-revisions` capability.
With an older plugin it goes by the revision Hermes keeps of the bot's look,
which the desktop apps write with every photo they save; a photo swapped by a
script then shows after a pull on Bots, or within a day.

### Bots before the connection is up

The bot roster is saved on the phone (`bots.json` in the offline chat copy,
one per dashboard, normalized by URL; Sign Out and Remove Dashboard delete it)
and updated whenever any screen fetches the live roster. A cold launch
shows the saved bots at once in Bots, populates the Chats profile switcher,
and seeds an opened chat's header name/avatar, `@mention` autocomplete, and
model chip before the socket opens; the live roster replaces them once the
connection is up. Tapping a bot before then opens the chat the roster names
for it, so a message typed there waits ("Sends when connected") and goes out
as soon as the connection is up.

### How many chats are listed and kept

The Chats list shows a profile's newest 5,000 chats, as on iOS. The first read
fetches all of them; after that a change on the host fetches only the newest
200, and the older ones again when one of them is gone, was unpinned or was
changed on this phone, on pull to refresh or after 30 minutes. So a new title
given to an old chat on another device can take that long to show. The 30
minutes is checked when the list is next read, not on a timer. Scheduled runs
show their newest 200.

For offline use the phone keeps, for each profile, the newest 1,000 rows of that
list with every pinned chat, and the last 500 chats opened, up to 64 MB (iOS
keeps 200 rows and 100 chats). All dashboards together keep up to 512 MB. The
chats saved longest ago go first: the last 500 are kept by when each was saved,
not by when it was last opened. 64 MB and 512 MB are where saving a transcript
trims to, not hard caps, so the cache can sit above them until the next one is
saved.

### Chats before the connection is up

A cold launch shows the profile's last saved chat list, with its Pinned
section, until Hermes sends the live one. If Hermes answers with an error, the
saved list and pins stay on screen and the error shows. Unpinning from inside a
chat or from Chats > All removes it from the profile's Pinned section as soon as
Hermes accepts the change. An unpin on another device takes effect when Hermes
next lists the chat as unpinned. Older listings that omit pin flags keep known
pins.

### Pinned chat order

**Reorder pinned chats** (with two or more pins) moves them up and down. The
order is kept on this phone for each dashboard and profile, not synced, and
follows a compacted chat. A chat pinned since goes on top, as does one unpinned
and pinned again.

### Chat categories

Touch and hold a chat (or open its ⋯ menu) and pick **Category** to file it
under a name of your own, such as Work or Home. In the Chats filter menu or
**Manage Categories…**, choose **Category display**. **Sections** is the default.

- Pinned comes first, then every chat active today, filed or not, then the
  headings with their older chats, then the older chats in no category by day.
  A filed chat active today, or found by a search or a filter, shows its
  category's name. One in Pinned doesn't, as on iOS.
- A heading lists its newest five chats until **Show more**, and folds. What it
  hides still shows: a dot for an unread chat, a count for chats waiting for
  you.
- Its ⋯ menu renames, moves or deletes it. Deleting a category keeps its chats.
  **Manage Categories…** lists every category, also those without a heading (of
  pinned, archived or another profile's chats).
- Filing a pinned chat unpins it, and a notice says so. Scheduled runs can't be
  filed. A search or a filter lists by day, without headings; a choice under
  **Sources** alone keeps them.

Choose **Folders** to keep today's filed chats with the older ones. Between
Pinned and Today, tap **Folders** to fold the group or tap a folder to see its
five newest chats. **Show more** reveals the rest. Only folders with listed
chats appear. Pinning takes a chat out of its folder until you unpin it.
Chats and **Show more** are indented under each open folder.
Use the folder's ⋯ menu to change the order, rename it or delete it.

A folder takes its icon from its name using the same English keywords as
Inbox feeds. Shopping gets a cart and Travel a plane. Other names get a
plain folder when no keyword matches. Renaming updates the icon.

A closed folder shows the newest chat and its preview if enabled. A chat
waiting for approval takes priority, followed by one that's working. Unread
dots and waiting counts follow the chats hidden behind **Show more**, a
closed folder or the folded group. The display choice applies across the
app on this phone. Folders start closed and remember which ones you open
separately from Sections.

A category exists while a chat is in it. Names, order and filings are shared
with Conduit on your other devices through the Conduit plugin's preferences on
your Hermes host (key `chats.categories`). They sync on signing in, on
connecting, on a profile switch, on a pull to refresh and a second after a
change here. Changes made on two devices are merged chat by chat; if both moved
the same chat, the phone that syncs last wins. Without the plugin, or offline,
they stay on this phone and go with the next sync. Which headings are folded
stays on each device. The host keeps at most 16 KB of filings (some 400 chats);
past that they stay on this phone.

### Chats from other apps: Sources and Show in Chats

Once a profile has chats from another app (Telegram, Discord, Slack and the
other platforms Hermes connects to, or the API and webhooks), the Chats
filter menu has a **Sources** part:

- **Sources** lists the chats of one or more sources alone. It adds to the
  other choice, so **In progress** with **Telegram** lists the open Telegram
  chats. **All** clears it. The choice isn't kept when the app closes.
- **Show in Chats** has every source ticked. An unticked one leaves the list,
  its unread dots, the chats on Bots Home and the launcher shortcuts. Its
  pinned chats stay, a search still finds the others, and picking it under
  **Sources** lists them.

While sources are hidden, the filter button has a crossed-out eye and the
menu says which one, or how many. A list with nothing else to show says so and
offers **Show all sources**.

What is hidden is kept for each dashboard and profile. With a Conduit plugin
that has the `conduit-prefs` capability it is shared with the person's other
Android devices, and with iPhones and iPads that have **Sync across devices**
on. A device takes the host's choice on its first sync; after that the later
change wins. A source that only a newer Conduit knows stays hidden there,
whatever is changed here.

A chat handed off to a platform counts as that platform's. Chats started in
Conduit, Hermes Desktop, the dashboard or a terminal are **Chat**, which can't
be hidden, and scheduled runs stay under **Scheduled**. A platform this version
doesn't know is under **Other**.

### BotWork: workstreams beside the Bot Chat

A bot's Bot Chat can coordinate its own workstreams instead of doing
everything itself. The per-bot Work policy offers **Off** (Bot Chat does
everything), **Only Coordinates**, **Quick Things Here**, and **Everything
Here** (older hosts know the first three). The Work panel lists
workstreams and coordination traffic between bots (`ask_out` / `ask_in`),
with direct actions (send, stop, continue, check, approve, deny).
`[Open W46](conduit://session/…)` links in a Bot Chat reply render
as work cards under the reply rather than plain links in the text.

On wide screens the Bot Chat's Work panel can show a live workstream
beside the conversation: its streaming transcript (newest 60 rows, silence
markers filtered), a compact composer with Stop, and a "Waiting on you"
banner when the workstream needs you. **Open Chat** promotes the same
workstream to the full chat column. Backing out of a workstream chat
reopens its Bot Chat with the Work panel expanded (the request stays
fresh for 15 seconds). Separately, **Edit Bot > Work > Watch Model**
(route `bot-work-watch-model/{profile}`) picks the `conduit_work_watch`
helper model the bot uses to watch workstreams (this is a settings picker,
separate from the beside-pane).

### Bot Screen

Each bot on a Linux host has a headless desktop its `computer_use` and
headed browser act on (on other hosts Hermes reports no screen support and
Conduit hides the feature). **Bot Screen** (route `bot-screen/{profile}`,
also reachable from the chat menu and Bots tab) lets you:

- Watch the live desktop through the bundled noVNC viewer (`viewer.html`
  stays unchanged from iOS; Android supplies the bridge shim and disables
  WebCodecs H.264 probing on WebView so 2D canvas frames render reliably).
- Install missing desktop packages directly on the host (`display.install`),
  with a live 400-line log and a masked host `sudo` password prompt
  (`display.install.sudo`, recovered across reconnects and reopens).
- Switch a sandboxed bot to the desktop image (`display.switchSandboxImage`)
  when Hermes reports a pending `image_switch`.
- See which chat or workstream is currently using or last used the screen
  (`BotWorkStore` / `BotScreenUse`).
- Pinch to zoom (1×–4×), pan with two fingers (or one finger and double-tap
  while watching), and reset with **Show Whole Screen**.
- Enter rotatable **Full Screen** mode with hidden system bars, floating
  circular controls, and a collapsible type bar while keeping your lease and
  sheet open across rotation.
- Take over for a sign-in, 2FA, or CAPTCHA (`display.*` lease with a colored
  control indicator and red active-hold border), type masked or plain text
  plus Return/Tab/Delete/Esc, and hand back reliably with automatic retries
  (`[1s, 3s, 9s]`) across failed releases, closes, and backgrounding.

### Skills & tools, Skill Hub, Connectors, Plugins

**Settings > Skills & tools** has four tabs. What each tab supports today:

- **Skills.** Installed skills with category filter, most/least-used sort,
  and enable switches (changes apply to new sessions), with Learned / Hub /
  Locked badges. Installed skills have no detail page; rows only toggle.
- **Skill Hub** (from **Browse Skill Hub** on the Skills tab). Featured
  skills plus search across every source Hermes has, or a single source.
  Hub skills have a detail page with Hermes' security scan, trust/source
  pills, the skill's `SKILL.md`, and **Install** (disabled until the scan
  lands, and refused when the scan blocks). Installed hub skills can be
  checked for updates and updated from the Skills tab.
- **Tools.** Toolsets with enable switches and configured state. There is
  **no toolset detail page**.
- **Connectors.** The profile's MCP servers (connected state tested on
  open: on with tool count, off, checking, needs sign-in, failed) and the
  catalog's Available servers with **Install** (required environment
  fields collected first). A plugin's own server is shown but never
  editable here. **Not built**: a server's own page and editor, in-app
  OAuth sign-in (an OAuth connector tells you to finish signing in from
  the Hermes dashboard), Add Server by hand, and saved keys.
- **Apps** (at the top of Connectors, when the Hermes has hosted apps). The
  apps Hermes reaches through Nous Portal, such as Gmail, Slack or Notion.
  **Browse Apps** lists the catalog by category with a search. An app's page
  connects it on the app's own sign-in page in a browser tab, names its
  accounts, signs one in again or disconnects it, and switches the app or
  single tools off for Hermes. A sign-in you leave is given up, so no
  half-made account stays behind. What your organization turned off can't be
  switched on here. Hermes and Nous Portal keep the sign-ins, never Conduit.
- **Plugins.** Installed agent plugins (switch, Update, Remove) and the
  curated catalog with Install. Hermes installs plugins for the host's
  default profile, so other profiles read the list but cannot change it.
  **Not built**: plugin settings pages, the catalog detail page with
  screenshots, sign-in commands, and restarting the gateway from here.

### Passwords & logins

**Settings > Passwords & logins** shows the credential vault of the profile in
use: the logins, payment cards and postal addresses Hermes can fill in for you.

- **Items.** Each shows its kind, site or login name, and the password manager
  it comes from. Hermes sends no password, card number or address back, so
  Conduit never shows one. Items saved in Hermes' own vault can be edited and
  removed; one of a kind this version doesn't know can be removed but not
  edited. In an edit, leave a hidden field empty to keep what is saved. A
  password manager's items, whatever their kind, are only listed here: change or
  remove them in that manager.
- **Password managers.** The list is the one Hermes sends, so a manager Hermes
  adds later shows up without a new Conduit. Each can be turned on or off,
  unlocked with its master password, and locked. If Hermes is signed in to a
  manager with a token, Lock doesn't end that, and the page says so. A manager
  shows as locked only once Hermes lists it that way.
- **What you type** goes to Hermes once and is not kept on the phone. The add,
  edit and unlock forms are left out of screenshots, screen recordings and the
  recent apps picture. Turning or folding the phone closes an open form and
  clears it. The login form takes the login name and password from your
  autofill app; the master password, cards and addresses don't use autofill.
  You can paste into a hidden field, but copy or cut only while it is shown.
- **When a change is refused**, for example because the item was changed
  somewhere else first, nothing you typed is added to the list. The form stays
  open with what Hermes said, and the list is read again. If that read fails, the
  last list stays, and an item you just saved can't be edited until the list is
  read.
- The last list (labels, sites and login names) is kept with the profile's saved
  chats, so the page opens at once. A Hermes without a vault says to update.

### Rendering: Markdown, math, diagrams, and HTML previews

Replies render natively in Compose: Markdown blocks (headings, lists,
tables, blockquotes, task lists, syntax-highlighted code) via the
`ui/render/` parsers, plus rich cards (media, diffs, reviews, places,
status) dispatched by type. A selection can run across a message's blocks.
It takes the words on screen, not buttons, cards, list numbers or what is
still behind **Show more**. A quote also has its own Copy button, which copies
the whole quote as plain text, also when a collapsed long reply shows only its
start.

Something very long shows a page at a time, and **Show more** adds the next one:
code by 800 lines or 32,000 characters, a table by 100 rows (fewer from 11 columns
on, at least 40). A thought and what a tool was given or answered start with 200
lines and go on like code. Copy on a code block also takes what is still behind
its **Show more**. Only a table cell over 8,000 characters is cut, with an
ellipsis; the message's own Copy has it whole.

Two kinds of content render in a sandboxed WebView instead, using only bundled
assets:

- **Math and diagrams.** KaTeX 0.19.1 draws `$…$`, `$$…$$`, `\(…\)`, and
  `\[…\]`; Mermaid 12.4.0 draws diagrams. Both run in the shared
  `WebRender` host: JavaScript on only for these bundled renderers, network
  loads blocked, no file or content access, no DOM storage, no popups,
  windows, or zoom, third-party cookies off. Bundled assets load through
  `WebViewAssetLoader`; a tapped `http(s)` link opens in your browser and
  every other navigation is blocked.
- **`::preview` HTML pages.** When Hermes writes an HTML file and asks for
  it inline (`::preview{file="…"}`, charts and small dashboards), Conduit
  reads it through the authenticated dashboard and runs the file's own
  scripts (charts need them) under tight limits: files over 4 MB, or
  anything that is not HTML, unreadable, or never measures itself, fall
  back to an ordinary file card. Inline height is capped. A
  content-security policy shipped with the page forbids sending data off
  with fetch, XHR, sockets, beacons, or forms, and forbids frames,
  workers, and plug-ins; a policy in the file itself can only add limits.
  No storage survives the page, and the page cannot navigate (tapped links
  open in the browser). The only bridge back to the app reports height
  (`ConduitBridge.reportHeight`).

- **Files a reply sends.** Hermes names a file with a `MEDIA:<path>` tag,
  alone on its line or inside a sentence. Pictures and videos draw inline;
  any other file (documents, archives, APKs, audio, SVG) is a card with its
  real name, never the link's label. Nothing downloads until you tap: the
  file then comes through the authenticated dashboard (512 MB at most) and
  opens in another app, and Android itself confirms an APK install. A long
  press offers **Open** and **Save to Files**. An audio file (MP3, M4A, WAV,
  AAC, OGG, Opus, FLAC) plays in its card instead: **Play**, or a tap on the
  card, downloads and plays it, and another tap pauses it, or cancels the
  download if it is still loading. Once it is loaded a slider shows and
  moves the position (not for a file that doesn't state its length). Opening
  it in another app is in the long-press menu. A type the phone can't play,
  such as AIFF or CAF, says so, and a tap then shows that menu. One clip
  plays at a time; a video, a call, Read Aloud, dictation, a voice
  conversation, or leaving the app pauses it, and it waits for you to press
  Play again. Play is off while you dictate. Scrolling its message off the
  screen or rotating the phone stops the clip and deletes its copy. Leaving
  the chat cancels the download. Cards appear in chats, the Work side pane,
  scheduled reports, and group rooms. In a room, a file is read from the
  profile of the bot that sent it. Tags from a bot on another gateway, or from
  one no longer in the room, stay text, because the file may be on another
  host. Rooms don't draw a bot's pictures and videos yet. The assistant sheet
  still shows the tag as text, as do tags in code, quotes, and tables. In a
  scheduled report, a tag alone on its line is a picture or only the file's name.
  Downloaded copies older than three days are deleted when the app starts.
- **Card buttons and follow-ups.** A card's buttons sit under it: open and copy
  work anywhere; send and tap work in the chat while Hermes is free and the
  composer is empty. The follow-ups Hermes offers show under the latest reply's
  cards while the composer is empty: a tap sends one, a long press puts it in
  the composer. Follow-ups also wait while Hermes is busy. A wide table fades at the edge that has more columns.
- **Checklist cards.** Ticks on a checklist Hermes shows in a chat are saved
  on the host for that chat (`/boards/checklists`), so they outlive the app,
  match your other Conduits, and Hermes hears what changed with your next
  message. If a tick can't be saved it is undone and the chat says why. A
  plugin without the route keeps ticks only while the app runs.
- **Charts and tables.** They have cards of their own, and can also sit inside
  a card Hermes builds, between its text and buttons, with a label above. In
  an interactive card a chart's labels and values and a table's rows can
  follow the card's state. Charts are lines, bars, areas, pies, donuts,
  stacked bars, scatters, ranges, waterfalls, histograms, bars with lines
  over them, and heatmaps, with up to 60 labels. Hold a finger on one and
  slide along it to see the values under it; a pie or donut lists its shares
  beside it, or under it where it's narrow. A tap on a table's column heading
  sorts by it.
- **Interactive cards.** A card Hermes builds can carry its own state and
  code (a recipe scaler, a counter): sliders, steppers, segmented choices and
  its own buttons change what it shows at once, without a message to Hermes.
  Sections can also nest as grids and tabs. What you leave a card on is saved
  on the host for that chat (`/boards/card-state`). The code runs in a hidden
  sandbox with no network, no storage and no way to the app, and may change
  only the values the card marked: never a picture's address or an open
  button's link. Code that takes too long is stopped; the card then shows as
  it came and says so. If the saved state can't be read, nothing is saved
  over it.

One deliberate limit applies to every rendered page: **`window.hermes.send`
is not delivered.** Pages written for the Hermes desktop app find a stub
that resolves `{ok: false, error: 'undelivered'}`, so buttons that try to
message Hermes do not throw, and nothing you tap in a preview or diagram
sends a chat message. Widgets that need to talk to Hermes have to do so in
chat rather than inside the page.

## Voice and calls

### Voice modes

**Settings > Voice** offers six conversation modes (the voice sheet in a
chat uses the same choice):

- **Classic.** Hold-to-talk through Hermes: hold the microphone button
  while you speak and let go to send (pauses never end your turn), slide
  away before letting go to cancel, and press while Hermes is speaking to
  stop the reply. Hands-free, a pause sends your turn: **Pause before
  sending** (Standard, Longer or Longest) sets how long you can stop to
  think first, in calls from Hermes too (the digital assistant has its own
  choice). Classic voice turns mark their
  prompt as a voice turn (`voice_turn: true`), so a Hermes host can apply
  its voice reply guidance and routing. In every mode, notifier plugin
  0.338.0 or newer tells the bot the message was spoken on Android (and that
  a typed one was typed). Works with any Hermes server;
  speech-to-text and voice come from your Hermes setup. Settings > Voice >
  **Speaks with** offers **This phone**, **Hermes**, and **Speech server**
  (for a speech server set up under Local Live). Classic voice and Read Aloud stream
  replies as they arrive: Hermes speech over `/api/audio/speak-stream`,
  your speech server over `/api/plugins/conduit_push/local-live/socket?mode=speak`,
  or Android's own text-to-speech. Hermes speech that fails before any
  audio falls back to one-shot `/api/audio/speak` and then the phone's
  voice (a deliberate Read Aloud tap tries Hermes again); the speech
  server falls back directly to the phone's voice (and
  is cancelled when its transcript doesn't read back the reply), without
  replaying anything already heard. While Hermes can't be
  reached, it is asked again for about 15 seconds first. The Read Aloud player
  says when the phone's voice takes over from either service. Quiet sockets use 10-second WebSocket
  pings and a 20-second post-finish idle window (60 seconds after audio
  starts on Hermes).
  Classic calls you start in Conduit use the loudspeaker unless a wired,
  USB, Bluetooth or hearing-aid output is connected. Plugging in or
  disconnecting a headset updates the route during the call. On phones,
  **Speaker** opposite Close switches between speaker and earpiece when
  both are available, also while a connected accessory isn't offered for
  calls. The choice lasts for this call. The volume keys adjust call
  volume even between replies. Android handles routing for calls you
  answer from Hermes.
- **Gemini Live, Qwen Live, Grok Live.** Real-time voice conversations
  that hand work to Hermes. All three run over one Gemini-shaped live
  session with a per-provider adapter, using short-lived tokens your
  Hermes host mints so provider keys never reach the phone (Gemini needs
  `GEMINI_API_KEY` / `GOOGLE_API_KEY` on the host; the plugin does not yet
  mint Live tokens from a Google AI Ultra OAuth sign-in. Qwen uses
  `DASHSCOPE_API_KEY` host-side. Grok runs through the host's own xAI
  sign-in). A live call carries two tools: `ask_thread` (send the
  request to the chat the call is attached to; Hermes works in the
  background and its reply arrives later on the call) and
  `end_conversation` (say goodbye, then close).
- **GPT-Live.** A real-time conversation with OpenAI's GPT-Live over WebRTC,
  started by your Hermes host (it needs the Hermes notifier plugin), so no
  sign-in or key reaches the phone. **Settings > Voice > GPT-Live** chooses
  who pays: the ChatGPT plan the host is signed in to, or, after a
  confirmation, the host's OpenAI API key, which is billed per minute (0.22
  or newer of the plugin). A call never changes from one to the other, the
  call screen says which one it is on, and calls Hermes places stay on the
  plan unless you allow the key for them too. The same page has the voice,
  a time limit for API-key calls (20 minutes at first), the answer length,
  and **Use Hermes personality**, which is off until you turn it on because
  it sends the profile's SOUL.md to OpenAI. What needs Hermes goes to the
  chat the call is attached to, one request at a time, and the reply is told
  to you when nobody is speaking. Nothing goes there before you have said
  something on the call, so a photo waiting in the chat stays until you ask.
  When Hermes needs your approval or an
  answer, the call tells you to open the chat. Say goodbye to end the call; a
  call left alone in the background ends after five minutes of silence. That
  doesn't apply to one Hermes placed that you answered as a phone call,
  because Android shows it; its time limit on the API key still does. A lost
  connection is replaced by a new session that gets the recent conversation, as
  much of it as your host passes on. A request brings along what was said since
  the last one, and a reply is told from its first 24,000 characters; both stop
  at that length. The call
  plays through a headset when one is connected, else the loudspeaker; one
  answered as a phone call plays where Android's call does, **Start on the speaker**
  included.
- **Local Live (Hermes-turns only).** Your own speech-to-speech server
  (for example a Hugging Face space), relayed by the Hermes host. Every
  utterance becomes a chat turn for Hermes, which writes every reply it
  speaks, with no provider token or provider wire of its own. Local
  Live's agent mode (Live > Local on iOS) is **not ported**.

Before the first call with Gemini Live, Qwen Live, GPT-Live or Grok Live, the
call screen asks whether your voice may go to Google, Alibaba Cloud, OpenAI or
xAI. For Gemini and Qwen it also says that photos taken on the call go there.
Nothing is sent, and the microphone stays off, until you tap **Allow**; **Not
Now** ends the call. Each provider asks once per phone, calls from Hermes
included. **Take back** under the provider in **Settings > Voice** makes the
next call ask again. Classic and Local Live never ask, as no live provider
hears those calls.

**Camera** in the row of call buttons, in every voice mode, takes a photo
without leaving the call, so the microphone keeps listening. After **Use**
the photo waits on the call's chat, shown as *Asking about this photo*, and
goes to Hermes with your next request. Gemini Live and Qwen Live are also
sent a small copy at once and can answer about it themselves; the other modes
leave questions about it to Hermes. So does Qwen Live on a Token Plan, which
takes no photos: the photo goes only to Hermes. Remove it from the banner to keep it out
of the next request (Gemini or Qwen has already seen it). Phones without a
camera don't show the button. If camera access is off, the call says so and
offers **Open Settings**. The screen keeps its orientation until the call
closes, because turning it would end the call.

The voice sheet's orb (`LiquidOrb`) shows the conversation state: calm at
rest, cool blue while listening, connecting, or thinking, and fast bright
gold while speaking, honoring reduced-motion settings. Under it, Classic says
what the bot is doing by name ("Luna is thinking"), or calls it Hermes if it
has no name. It says "Starting microphone…" until the phone is ready to hear
you, then "Listening".

In Classic, a soft rim in your accent color lights around the orb while the
microphone hears a voice, and fades when you stop. If it hears none for 6
seconds, the screen says so. An open microphone that picks up nothing no
longer looks the same as one that hears you.

### Let Hermes change settings

Ask Hermes to change Conduit ("turn on Read replies aloud", "keep live
answers short") and Conduit makes the change once you agree. **Settings >
Voice > Hermes and your settings** has three choices, for this phone:

- **Off.** Hermes can read and explain the settings but not change them.
- **Ask me every time** (the default). A banner over the app opens each
  change with its old and new value and Hermes' reason, to apply or dismiss.
- **Small changes without asking.** Answer length and Pause before sending
  apply right away with an Undo for 10 seconds; the others still ask.

Hermes can change the voice mode, answer length, Read replies aloud,
Continuous Conversation, Push to talk and Classic's Pause before sending. A new voice
mode or answer length applies from the next call. It never sees keys, the wake phrase, call
permissions or anything else that isn't in that list, and it can't change
this choice. If you changed a setting after Hermes read it, your value stays.

This needs a notifier plugin that reports `conduit-settings` and a profile
paired in Settings > Notifications; without the first, the section is hidden.
While it is open, Conduit shares the settings and picks up requests when it
connects, opens or switches profile, when Voice settings opens, and after
Hermes used its `conduit_settings` tool. A bot gets the tool once its profile
has been the active one; from then on it is kept up to date too.

### Default digital assistant (Android)

Conduit can be Android's **Digital assistant app** (API 26–36, no root or
system privileges). Open **Settings > Voice > Digital assistant** to see
whether it is **Active**, tap **Set as default assistant** (or **Open
assistant settings** for the universal voice-input/default-apps screen), and
**Try assistant overlay**. The same overlay opens from the power-button long
press, Home long press, corner swipe, hardware `KEYCODE_ASSIST`, Bluetooth
headset `ACTION_VOICE_COMMAND`, or `ACTION_ASSIST`.

The overlay is an unbounded fade-to-black bottom gradient over the current app,
excluded from recents, that opens with a fast non-blocking full-screen prismatic
wave transition (an undulating gold/blue liquid-light wave with chromatic
dispersion, trailing aurora wake, and bezel catchlights sweeping across the
display while the bottom canvas and orb settle into place, collapsing to a
gentle opacity fade under Reduce Motion). It starts a
conversation in a new chat by default (or a
bot's Bot Chat, configurable with the bot/profile picker locally without
switching the dashboard's active credentials) and reuses Conduit's shared
connection, `ChatViewModel`, dictation/TTS stack, markdown rendering, and
attachments. Turns sent from the overlay start background progress tracking via
`handleChatNotification` / `LiveTurnController`; while the overlay is open its
chat is treated as on screen for reply notifications, so a reply to the
assistant conversation does not also post a "Hermes finished responding"
notification (actionable waiting alerts remain delivered locally so clarifies,
private-input prompts, and phone-change pushes still arrive). Closing the
overlay or opening the chat in Conduit lifts that hold so progress and
completion notifications work normally for background turns. While the overlay
is active and ready (voice or keyboard mode, including when allowed on the lock
screen), it keeps the screen on so the display does not dim or sleep
automatically; leaving the overlay, closing it, or pressing the power button
releases that hold.

- **Dictation-first voice loop or keyboard.** Start in voice dictation or with
  the keyboard up. In voice mode, the glowing `LiquidOrb` sits at the bottom
  center flanked by a microphone mute/unmute button and a **Live** button. Live
  spoken words appear above the orb with a smooth per-word fade-in as you talk
  (collapsing to instant text under Reduce Motion), submit to Hermes promptly
  when you pause, and push upward into a fading Conduit text-message conversation (accent
  user bubbles and full-width markdown replies) as Hermes responds and reads its
  reply aloud via `ReplySpeaker` (using your Voice settings output and speed).
  As in Classic, it starts reading while the reply is still being written, so it
  also reads what Hermes says between steps, and words Hermes rewrites
  afterwards are not read again.
  The microphone auto-mutes while Hermes speaks and auto-unmutes when Hermes
  finishes (tapping the mic button toggles manual mute). **Pause before
  sending** (Standard, Longer or Longest) under **Digital assistant** settings
  sets how long you can stop to think before your words are sent.
  The overlay says what the bot is doing by name ("Luna is thinking"), or calls
  it Hermes if it has no name.
  Dictation releases the microphone as soon as the assistant leaves the screen. Swipe up on the overlay (or tap the **Swipe up to open in Conduit** hint) to
  open the conversation in Conduit (a reply being read aloud carries on, playing
  or paused, in Conduit's Read Aloud player bar with
  pause, resume, speed, and stop controls; of a reply still being written, only
  the part written by then is read), or tap **Live** to open a live voice call in
  that conversation inside Conduit (preserving all six voice modes: `Classic`,
  `GeminiLive`, `QwenLive`, `GptLive`, `GrokLive`, `LocalLive`). Keyboard view uses the
  same unbounded gradient and conversation stream with an inline working orb and
  a **Speak replies** toggle (off by default; turning it off also stops the
  reply being read).
- **Pause and resume a spoken reply.** Tap the orb to pause Hermes and tap again
  to resume; a paused orb dims and shows a play symbol. The status says
  **Preparing to speak…** until the first sound. While a reply is playing
  or paused the mic button says **Talk**: it pauses the reply and listens (the
  button turns blue and says **Listening**), and tapping it again, silence,
  background noise, or a microphone error goes back to paused. Tapping the orb
  while listening resumes the reply. Opening or closing the keyboard never
  interrupts a reply: a small pause control sits above the text box, and going
  back to voice leaves the mic off while a reply is playing or paused. The reply
  ends when you send something new, by voice or text, or close the assistant;
  answering a confirmation card does not end it. Said over a reply still being
  written, new words are sent once Hermes has finished writing it. If Hermes needs an approval
  halfway, the microphone opens once the words before it are read, and the rest
  is read after your answer. **Stop** ends both the reply and its voice.
- **Leaving the assistant.** Press Home, switch apps, tap **Minimize** or turn
  the screen off, and the reply keeps playing, also when it is still on its
  way; a paused one stays paused. With the bubble below on, tapping outside the
  assistant does the same. **Close**, Back and swiping it away still end the
  reply, and so do signing out, switching dashboard or profile, turning App Lock
  on and starting a call. The microphone goes off at once and stays off, for the
  wake phrase too, until the reply ends. Android's media controls, also on the
  lock screen, have **Pause** and **Stop** and show only the bot's name. Tap
  them to go back to the chat; without the bubble, the assistant button starts a
  conversation as usual. If Hermes needs
  an approval or an answer first, its usual notification asks you. An answer is
  waited for as long as Hermes keeps working on it; after ten minutes without
  a new word or step it arrives as a notification only. A chat
  opened on the lock screen still ends when the screen goes off.
- **Floating bubble.** Off by default, under **Digital assistant** settings.
  With it on and Android's **Display over other apps** allowed, leaving a chat
  that has something in it leaves a small bubble with the bot's picture on top
  of other apps, even when no reply is playing. **Minimize to bubble** works
  in an empty chat too. Leaving an empty assistant any other way closes it.
  Hold the bubble or use the assistant button to come back to the same chat,
  even after swiping up into Conduit while a reply is playing or paused.
  With **Voice** as the starting mode it listens straight away unless a reply
  is playing or paused. Drag the bubble to either side, where it stays, or to
  the bottom to close the chat and end the reply. It hides while the phone is
  locked and on screens that don't allow bubbles. Without the permission,
  replies carry on as above.
- **No alerts over the reply.** The chat behind the bubble sends no
  notification while its reply is read aloud, or while the phone is unlocked
  and the bubble shows. Approvals, questions and calls still notify, and so
  does a reply that arrives silently while the phone is locked.
- **Continue in bubble.** In a saved chat, open the three-dot menu and choose
  **Continue in bubble**. This works in Bot Chats, workstream chats and side
  chats too. Group rooms and empty new chats don't offer it. If needed, choose
  **Turn on** and allow Conduit to display over other apps. You can leave
  Conduit without making it your default assistant. Android may show a second
  Conduit card in recent apps while this bubble is out.
  The bubble returns to its last position without opening the panel or
  listening. A reply in progress continues. Your draft and files stay in the
  full chat. Hold the bubble and swipe up to return there. Choosing another
  chat replaces the bubble and stops its voice. Both chats stay saved.
  Going back to the chat list leaves the bubble in place. Archiving or
  deleting that chat closes its bubble. After the bubble closes,
  the assistant uses **Conversation** again. On another combined dashboard,
  you can tap to talk, but **Live** calls stay on the active dashboard.
- **Bubble states.** The picture alone means ready. A purple ring with three
  dots means Hermes is thinking, including a break of about a second or more
  between spoken parts of an answer. Yellow waves mean speaking
  and a pale yellow play symbol means paused. An orange question mark pulses twice when
  Hermes needs you. A green check marks an answer you haven't heard in full,
  such as a silent typed reply, a picture or a reply the voice couldn't finish.
  Stopping it yourself leaves no check. A red exclamation mark signals a
  microphone failure, a failed turn or a failed voice with no answer to show.
  Opening the panel or starting a new turn clears the check or error. If the
  connection drops for about three seconds, the bubble also turns red until
  it reconnects. It stays yellow while you can still hear the reply. Tap
  orange, green or red to open the panel. The bubble never shows the reply
  and stays still with animations off, Battery Saver on or the screen off.
- **Tap the bubble to talk.** One tap listens for one turn, sends it to the same
  chat and reads the answer aloud, while the assistant stays small. The ring
  and microphone start pale blue. They turn a stronger blue once the
  microphone is ready. When it detects a voice, the ring thickens and pulses.
  With animations off or Battery Saver on, it thickens without pulsing.
  Tap again to send what you said without waiting for a pause. Another tap while
  it is being sent does nothing.
  With Hermes, a tap can send faint speech even if the ring never pulsed.
  If nothing was heard, the microphone simply closes. A tap during startup
  cancels. A tap while a reply is playing pauses it: the bubble shows the yellow
  play symbol, and a small blue microphone while it can hear you. Tap again and
  the reply carries on. Start talking instead and the bubble turns blue: your
  words go in place of the rest of the reply. Do neither and the small microphone
  goes away after a while; the reply stays paused until you tap. The microphone
  never comes back on by itself, and an answer that
  arrives while you talk waits, paused. Said while Hermes is still answering,
  new words are sent once it has finished, and only their answer is read. A tap
  opens the assistant instead when Hermes needs an approval or an answer, when a
  change to your phone waits for your OK, or when Conduit needs microphone
  permission. If the microphone can't start or stops working while you talk,
  the bubble turns red and stays in place. Tap it to see what went wrong.
  Locking the phone, turning the screen off, opening the assistant or closing
  the bubble stops listening.
  Android may show a small **Listening** notification while the microphone is on.
- **One voice at a time.** A spoken reply, from the assistant or Read Aloud,
  pauses other apps' music and gives it back. After a phone call or navigation
  prompt, the reply resumes even if you moved between the assistant and Read
  Aloud during the interruption. It stays paused if you press Pause, another
  app takes over or you unplug the headphones. Read Aloud has the same media controls.
- **Move about in a reply being read (not on iOS).** Read Aloud's player bar has
  **Back 15 seconds**, **Forward 15 seconds** and a bar to drag, there from the tap
  on. Until all of the speech has arrived the length is an estimate, shown with a
  "~" and a small loading sign, and the reading moves only as far as what has
  arrived. Switching replies cancels a drag in progress. The media controls,
  also on the lock screen, have the same bar and buttons. With the phone's own
  voice the buttons move by a sentence and there is no bar, as Android doesn't
  give Conduit that audio. Streamed speech is kept in a temporary file only while it is
  being read; if the phone has no room for it, the reading goes on but
  can't be moved. A reply taken over from the assistant wasn't kept, so it has none.
- **Ask about the screen (opt-in per turn).** When **Offer screen context** is
  on, both the voice and keyboard views show **Screenshot** and **Screen text**
  buttons above the chat for content delivered by the system assist framework
  (and show a direct link to Android's Digital assistant settings if Android's
  own screen text or screenshot toggles are turned off). Collection is skipped
  when **Offer screen context** is off, when signed out, when App Lock is
  locked, or on the lock screen. Unsent captures stay in memory only, and
  nothing is written to disk or sent until you enable a chip for that turn and
  submit (a failed screenshot upload deletes the local staged file; on
  current gateways it never carries over to the next prompt because each
  submit names its attached paths, and when a server returns a path whose
  `image.detach` fails Conduit blocks later prompts in that chat until the
  detach succeeds; on older gateways that hold staged images implicitly, an
  upload that fails before returning a path cannot be detached remotely and
  may remain staged for the next prompt in that chat). Password, PIN,
  OTP/payment autofill fields, and hidden views are skipped in **extracted
  screen text** when apps mark their input type or autofill hints;
  **screenshots are not redacted** and may contain anything visible on screen.
  Only `http`/`https` URLs are kept, and screen text is capped at 100,000
  characters. Submitted screen text and screenshots go to your Hermes server
  with your prompt, and your server may pass them on to its configured model
  providers under their policies (submitted screen text also becomes part of
  the saved conversation and transcript cache). `FLAG_SECURE` windows return
  no screenshot.
- **Inline confirmation cards (tap, voice, or keyboard).** When unlocked,
  pending phone-change cards (timers, alarms, calendar/reminder edits, contacts,
  shortcuts, photos), auto-added **Undo** / **Clock** banners, phone-change
  failure banners, and pending command approval
  cards appear directly inside the assistant overlay in a scrollable area above
  the pinned orb or keyboard composer so controls stay reachable without
  opening Conduit. While a single confirmation card is showing, you can tap its
  buttons, confirm or deny by voice (for example "yes", "start", "once", "no",
  or "not now" — the microphone wakes automatically even if Hermes is waiting
  mid-turn, unless you muted it), or type a confirmation/denial in the keyboard
  composer. If a command approval does not offer `once`, say or type the
  explicit choice (`this session` or `always`) rather than a generic "yes".
  When both a phone-change card and an approval card are showing at the same
  time, tap the card you mean rather than replying with bare "yes" or "no".
  Longer or unrelated prompts still go to Hermes as normal messages (queued as
  the next turn when Hermes is busy). On the lock screen, confirmation cards
  stay hidden behind an **Open in Conduit** prompt that dismisses Keyguard first.
- **App Lock and lock screen.** Biometric App Lock blocks the overlay behind an
  **Unlock Conduit** gate with no chat history, connection, or screen context
  until unlocked. Signed-out installs show **Conduit isn't signed in** with
  **Open Conduit**. With **Allow on lock screen** on and App Lock off, the
  overlay may open from the lock screen as a voice-only new chat with no
  history, profile switcher, or screen context; otherwise Keyguard is dismissed
  before UI appears. Swiping up to Conduit and tapping **Live** dismiss Keyguard
  first, and screen-off / lockscreen events stop voice capture and, unless a
  reply carries on, dismiss the overlay. If microphone permission is denied, the mic button retries the
  permission request instead of leaving an inactive control.
- **Platform limits.** There is no screen-off hardware hotword (privileged
  `AlwaysOnHotwordDetector`), no Circle to Search or OEM overlay, and
  `RoleManager` role prompts vary by OEM.

### Wake phrase

While Conduit is on screen, a wake phrase opens the voice conversation in
the chat on screen, or else in the last chat you had open on that
dashboard, or else in the bot's Bot Chat. With **Start a new
conversation** on, it opens a new chat instead. On Android 13+, wake
listening uses segmented speech sessions (`SpeechRecognizerProfile.Wake`,
25 s) and holds earcon suppression until wake listening stops, proactively
ending each segment just before expiry so restart chimes stay muted.
Matching iOS's default policy, wake listening waits while other media or
game audio is playing and while Read Aloud is reading or an audio card is
playing (pausing before the sound starts so the stop chime finishes unmuted
without changing your own mute state), then resumes when playback ends (with
no settings override yet). Wake listening also yields when Conduit loses
foreground focus (activity pause, or losing top-resumed status in Android
10+ split-screen/multi-window). While Conduit remains the focused foreground
window (for example pressing Play via a Bluetooth headset or hardware media
controls), Android does not provide a public API for an app to intercept
another app's audio-focus request before playback starts, so an armed wake
session can still interrupt media started that way.

**Listen while locked** (off by default, Android only) hears the phrase with
the screen off or the phone locked too, also after a restart. It needs
Conduit to be the phone's default assistant and its notifications allowed.
The phone listens by itself: no sound leaves it or is kept, and a
notification with **Stop** shows while it listens. When it hears the phrase,
the screen turns on and Android asks to unlock the phone; the assistant
starts listening after that. Nothing is shown, said or done before, even with
**Allow on lock screen** on, because anyone nearby can say the phrase. It
pauses for calls, media, other recordings and Conduit's own voice, and, with
**Only while charging** (on by default), whenever the phone is unplugged.
Phrases need at least two words in the letters A to Z. Common English words
and a quiet room work best; with noise around, it can miss the phrase.

Queued voice launches from the Talk shortcut, widget, or wake phrase stay
fresh for 30 seconds (matching iOS's external launch window) and check the
opening chat's target profile and dashboard; a request that outlives that
window — for example during a slow chat load or a delayed resume — or lands
in a different workspace is discarded instead of opening Voice later.

### Dictation and live transcription

The composer's dictate button fills the draft without sending anything.
A round Voice button sits beside the resting composer and starts a voice
call with one tap; while typing or editing, it steps out of the way so
the composer takes the full width.
Two engines: the phone's speech recognizer (live partials merge
`RESULTS_RECOGNITION` with `UNSTABLE_TEXT`, Android 13+ requests
low-latency formatting/punctuation and keeps segmented sessions on for
multi-sentence composer dictation across pauses, an on-device `DictationFormatter`
pass restores capitalization, punctuation, and custom-word casing when
Android returns raw text, and the button waits for `onReadyForSpeech`
with a haptic cue before switching to Stop, falling back to Hermes on
failure when connected) or Hermes speech-to-text (streams live partials
over `/api/audio/transcribe-stream` when the host supports it, falls back
to uploading a 16 kHz WAV clip to `/api/audio/transcribe`, and uses level
and pitch to detect speech with a 10 s pause window and a 300 ms manual-stop tail).
A dictation on the phone's recognizer stops after an hour, a recording for
Hermes after 30 minutes; one longer than ten minutes is uploaded in parts, cut
in a pause, because Hermes takes at most 25 MB at a time. **Custom words** holds
up to 500 words or names of 100 characters.
In hands-free assistant and Classic voice turns, Android (`VoiceTurn`) uses
single-utterance low-latency endpointing (1.2 s silence, 1.5 s minimum length,
no segmented hold, plus a client-side silence/end-of-speech settle guard so
stalling on-device services finalize promptly), while Hermes waits for a 1.25 s
pause in speech. Faint sounds after the last clear speech can add up to three
seconds. Hermes can hear quieter voices even without live transcription.
Whispers can be harder to detect. Background voices or music can still sound like speech. If the phone's
recognizer stalls after getting ready, or Hermes stops updating live words
for 12 seconds, Conduit finishes the turn with what it heard.
**Pause before sending**, under Settings > Voice > **Classic** for
Classic turns and under **Digital assistant** for the assistant, each with its
own choice, replaces those timings with 3.5 s (Longer) or 5 s
(Longest) on both engines; if Android's recognizer stops before that, the
words so far are kept and it starts again (what is said in that gap of a
fraction of a second can be lost). Push-to-talk keeps a 300 ms release tail
and both signal mic readiness on the call orb. If the host answers that it
has no live STT, that profile stops trying until the app restarts and
uploads are used instead; a mere transport blip only sends that one
utterance to the upload.

**Settings > Voice > Dictation & voice messages > Listens with** chooses the
Hermes speech recognizer (`stt.provider`) for the active bot or, with
**All bots**, for every bot at once. Choices come from each bot's Hermes
schema, including user-defined command providers such as `qwen3`. A bot
that does not offer the chosen recognizer is skipped and named, so it stays
able to transcribe. The picker is dimmed and disabled while neither
dictation nor voice messages use Hermes.

### Calls from Hermes (incoming only)

Hermes can ring your phone like a real call. Conduit registers one
self-managed Telecom `PhoneAccount` labelled **Hermes**; an incoming call
rings as a Telecom connection, so the phone's own call UI, Bluetooth, car
integration, and call log treat it as a call. Answering opens the call's
chat and starts its voice conversation; closing the voice screen ends the
call, and declining or missing is reported to the host so the chat's next
turn hears about it. Conduit is **incoming-only**: it never places
outgoing Telecom calls.

An answered call opens with why Hermes rang: its reason, or how the job ended
and what the chat's last reply said. A live voice says it in its own words;
Classic reads it before it starts listening (Local Live uses Classic for these
calls). A call about an approval or a question says what Hermes waits on and
to answer it in the chat; it cannot take the answer by voice. While a call, or
a voice conversation you started, is on, Conduit tells the host, which then
does not ring over it. A host that does not take this at once is asked quickly
up to 15 more times, then every 30 seconds. The host counts a ring as answered
only within 60 seconds of placing it, so a very late answer can still be logged
as missed.

**Call a Bot** starts an in-app voice conversation with a chosen bot
(without an outgoing Telecom call) from Assistant, automation apps, or
`conduit://widget/v1/call?profile=<name>` (see "App shortcuts and
home-screen widget" above).

Because the account is self-managed, the app draws the ringing UI itself:
a high-priority call notification with a full-screen intent. Where the
phone refuses a self-managed call (permission denied, registration
refused, another call already up), that same notification rings the call
instead, and answering there still opens the chat and starts its voice
conversation while the app process is alive and the matching chat can open.
The full-screen ring itself leaves the call unanswered. Auto-answer checks
the bot's current setting when the timer fires. The voice screen opens in
Conduit after the phone is unlocked, App Lock allows access, and its chat is
ready. Ring rules: a call whose
push is more than 90 seconds old lands as "Missed call from Hermes" at
once; after 45 seconds an unanswered ring is replaced by that missed-call
notification, whose tap opens the call's chat; a call that
arrives mid-call does not ring; with ringing off you get the ordinary
"Hermes wants to talk" notification. Do Not Disturb follows the
notification channel.

**Settings > Calls from Hermes** holds: a **test call** (the host rings
the paired device at once), the host-synced call rules and limits for the
profile (saved to the host shortly after each change), a **ringtone for
all bots** plus a **per-bot ringtone** (system picker; a bot can fall back
to the shared tone), an **auto-answer delay**, **start on speaker**, and
shortcuts to Android's own call-delivery settings.

### Not yet ported (voice and calls)

- **GPT-Live extras.** Background jobs with corrections and read-backs,
  approvals and questions by voice, finding chats, web lookups, Hermes'
  memory, a spoken greeting, tone and extra instructions, and holding the
  call while another app has the audio.
- **Outgoing Telecom calls.** Conduit never places outgoing Telecom calls;
  the Settings test call is a ring the host sends you, not a call you
  place. Call a Bot starts an in-app voice conversation without one.
- **Live-call tools beyond the two above.** Jobs (`start_job`,
  `list_jobs`, `interrupt_job`), `show_on_screen`, approvals and questions
  by voice, find/open/read chat, memory recall, and a Hermes web-search
  tool during the call are all unported.

## Sealed phone data: location, Health Connect, and Calendar & reminders

Location, health, and calendar/reminders are opt-in, off until you turn them on, and sealed
end to end **to your own host**. The phone and the Hermes profile agree a
key with X25519 (HKDF-SHA256 derives the sealing key; every batch is
ChaCha20-Poly1305 under Tink, with associated data binding it to the key
id, this device, and the batch). Location, health, and calendar/phone use separate keys and
labels, so each can be on, off, or wiped without affecting the others. Batches go
directly to the bound dashboard profile over the signed-in connection
(never through the push relay), and the agreed key is kept encrypted on the
phone. If the host loses or replaces the phone's key, the old data no
longer opens and sync restarts cleanly; Settings names the reason sync is
paused (sign-in required, plugin missing/off, other dashboard, host refused).

### Location (**Settings > Location**)

You choose the precision Hermes hears: **Places only** (which saved place
you are at, no coordinates), **Area** (neighbourhood and city, a position
to about 1 km, distances to saved places), or **Precise** (the position as
measured, with accuracy, plus distances). **Saved places** (up to 20;
Home, Work, Gym, School, or Other) carry a private badge and a geofence
radius you set with a slider, from 100 m to 2 km. Host **retention** is yours to set: Latest
only, 24 hours, 7 days, 30 days, or 1 year. On Android a position is sent
when you open Conduit or send a message; background saved-place arrival
noticing is not built, but with location allowed "all the time" (asked
only when Precise background sharing is on), Walking past can notice shops
near you.

**Pulse Do it and Ask.** On a card that links a chat (the Bot Chat
included), **Do it** or an **Ask** opens that chat with the card's words in
the composer, ready to edit; nothing is sent. An unsent message restored
in that composer is kept: the words go after it, or not at all if it
already holds them. A card with no chat opens a new chat with the words,
as before.

**Pulse "Walking past."** Pulse cards can ask the phone to watch for a
kind of shop. The host sends only search words, an intent (opportunity,
errand, or arrival), and a walking circle and a driving circle (50 m to
5 km, at most six watches) inside the sealed reply to a location batch.
The phone searches Maps around itself, keeps the nearest few shops (saved
places first; shops get at most twenty of Android's hundred geofences), and
watches them with circles sized for how the phone is moving. The host
hears only the shop's name, when you came near it, and the fix taken then.
The shop's coordinates stay on the phone and are never sent. Being inside a
shop's circle when its watch starts does not count as walking past it.

### Health Connect (**Settings > Health**)

Sharing reads Health Connect data by category group, only
after you turn sharing on and allow each group in Health Connect. Groups:
Activity, Heart, Sleep, Workouts, Body, Vitals, Fitness, Mobility, Cycle,
Symptoms, Hearing, Nutrition, and Other. Android supplies what Health
Connect holds (steps, walking/running distance, active energy, flights
climbed, heart rate and resting heart rate, HRV, oxygen saturation,
respiratory rate, blood pressure, body temperature, basal body
temperature, weight, body fat, height, lean body mass, VO₂ max, blood
glucose, and nutrition totals for energy, water, protein, carbohydrates,
fat, and caffeine). Totals and heart-rate statistics are aggregated by
Health Connect itself, and other readings are bucketed on the phone.
HealthKit-only material (stand hours, hearing and mobility scores, logged
record events) has no Android source and is left out; Settings says which
groups Android can actually send. **History** depth is 30 days (default),
90 days, 1 year, or All; the first sync backfills back to that start, then
sends recent windows and events (sleep stages, workouts) incrementally.
Steps, distance, active energy, flights and heart rate go by the hour as well
as by the day, for the whole of that history (a year of them takes about
10 MB on the host). A long history can use up Health Connect's read quota;
the next sync then goes on from where it stopped.

Sync runs when Conduit opens (and on demand from Settings), at most once
every 15 minutes unless forced. When Health Connect's background access
permission is supported and granted, a periodic `JobScheduler` job
(`HealthSyncJobService`) also syncs roughly every 15 minutes while Conduit is
closed (skipped while signed out, while App Lock is locked, or when any
selected category's read permission is missing). Data goes only to the
dashboard and profile you bound it to when you turned sharing on; if another
dashboard is signed in (including mid-pass), syncing aborts and nothing is
sent. Turning sharing off can delete this phone's data on the host first.

### Calendar and reminders (**Settings > Calendar & phone**)

Shown in **Settings > What Hermes can see & do** once the host's `conduit_push` plugin
reports the `phone-sync` capability (or while sharing is already on). You
choose calendar access (**Off**, **Read only**, **Add only**, or **Read and
add**), future window (**Next 30 days**, **Next 60 days**, or **Next 6
months**; past events always reach back 7 days), which calendars to share,
and whether notes, attendees, links, and attendee email addresses are
included. Because Android has no universal EventKit Reminders provider,
Conduit keeps reminders in a private encrypted local store on the phone and
syncs them under the same sealed schema (with a **Read only** option); view,
complete, reopen, or delete them under **Saved reminders** in **Settings >
Calendar & phone**. Up to 20,000 events and 10,000 reminders are shared, in as
many uploads as they need; the host keeps 2,000 characters of an item's notes.

When Hermes proposes a change, Conduit syncs right after a tool call or turn
ends and shows an app-wide confirmation card (**Add** / **Update** / **Delete**
/ **Mark done**, or **Not now**). Multiple safe additions of the same kind
batch into one card (**Add all (N)** / **Set all (N)** / **Start all (N)**);
updates, completions, and deletions always ask individually. Reminder prompts
and Undo banners note that items stay inside Conduit. Every decision sends an
idempotent receipt so changes never apply twice. Turning on **Add without
asking** applies new events and reminders immediately with a dismissible
**Undo** banner; updates and deletions always ask. On **Pulse** suggestion
cards, tapping **Add** or **Undo** pre-approves the host's returned change id
for 15 minutes and syncs immediately so it applies without showing a second
confirmation card.

### Phone services (**Settings > Calendar & phone**)

On the same `conduit-phone-v1` sealed channel, **Settings > What Hermes can see & do >
Calendar & phone** also lets you opt into four modular phone services (each
behind its own switch and host capability, with prominent disclosure consent
before turning sharing on or requesting Android Contacts permissions):

- **Phone status & Focus / Do Not Disturb (`phone-sync`, `phone-turn-status`).**
  Shares live battery level (5% buckets above 20% to avoid noisy uploads, with
  exact 15-minute refreshes), charging state, Power Save (`low_power`), Android
  Auto/car mode, active audio route (`speaker`, `receiver`, `headphones`,
  `bluetooth`, `car`, `other`), and network (`wifi`, `cellular`, `none`). Focus
  combines Android's live Do Not Disturb filter with an optional manual Focus
  label and **Hold calls from Hermes** toggle (which suppresses ringing calls in
  `IncomingCalls`), plus a token-gated `app.conduit.android.action.SET_FOCUS`
  broadcast for Tasker / Modes & Routines. **Include with messages** enables
  compact status/Focus context on chat turns when the host advertises
  `phone-turn-status`.
- **Alarms & timers (`phone-alarms`).** Lets Hermes read the alarms Conduit set (the
  next 50, the most the host takes; later ones still ring) and ask to
  set an alarm (fixed time or local `HH:MM` + optional weekly repeats),
  start a timer (5–86,400 s), or cancel a Conduit-managed alarm. Timers are
  delegated directly to Android's system Clock app via
  `AlarmClock.ACTION_SET_TIMER` (`com.android.alarm.permission.SET_ALARM`,
  `EXTRA_SKIP_UI`, foreground-guarded so Android background-start restrictions
  never silently drop launches, and reporting failure honestly if no Clock app
  resolves or the launch fails — never falling back to a Conduit-only timer).
  Because Android does not let third-party apps read or cancel system Clock
  timers, Conduit reports that limitation in the receipt and offers a **Clock**
  button (`AlarmClock.ACTION_SHOW_TIMERS`) in Settings and on the auto-start
  banner. Alarms continue to use `AlarmManager.setAlarmClock` (with an Android
  Settings prompt when `SCHEDULE_EXACT_ALARM` is denied), post an insistent
  `USAGE_ALARM` notification with a **Stop** action (`ConduitAlarmReceiver`),
  and restore after reboot or timezone changes (`DirectBootReceiver`). **Add
  without asking** applies new alarms with an **Undo** banner and starts timers
  while Conduit is open; cancellations always ask on a destructive confirmation
  card, and approved-change failures surface in an app-wide error banner as well
  as back to Hermes.
- **Picked people & editable contacts (`phone-contacts`, `phone-contact-edits`).**
  Lets you pick up to 200 individual contacts (the host's limit) via Android's
  system contact picker (reading fields from the granted picker URI without
  bulk address-book access), add a personal relation label (up to 40 chars), and badge matched people on chat
  contact cards (**In your contacts**). With `READ_CONTACTS`, Conduit refreshes
  picked contacts on sync and flags missing entries. With **Let Hermes edit
  contacts** + `WRITE_CONTACTS`, Hermes can propose adding, updating, or
  deleting contacts behind a confirmation card (never auto-applied).
- **Shortcuts & automations (`phone-shortcuts`).** Lets you curate an allowlist
  of up to 50 named Android automations (callback URI templates supporting
  `{input}` and `conduit://shortcut-result/{done|cancelled|failed}`, fire-and-forget
  app URIs, or explicit external package-scoped broadcasts). Requests wait on a
  confirmation card (with a **Show all** toggle for long inputs), or run
  immediately while Conduit is open when **Run without asking** is on. Results
  return up to 4,000 chars within the 16,000-byte per-exchange budget.

## Log to Hermes: sealed shortcut inbox

Android automation apps (Tasker, MacroDroid, or your own) can log one event
at a time for Hermes to look up later without opening a chat, replying, or
sending a push. Broadcast the action
`app.conduit.android.action.LOG_TO_HERMES` to Conduit with extras:
`extra_token` or `token` (the per-install broadcast token from **Settings >
Shortcuts inbox**; required by default and compared in constant time, with a
toggle in Settings to disable the check for legacy tasks), `extra_kind` or
`kind` (`notification`, `message`, `email`, `transaction`, `nfc`, `sound`,
`other`; default `other`), `extra_details` / `extra_text` /
`Intent.EXTRA_TEXT`, `extra_source` / `source` (caller-declared, labeled
`unverified:` and paired with Android 14+'s verified sender package when
available), `extra_title` / `extra_subject` / `Intent.EXTRA_SUBJECT` /
`Intent.EXTRA_TITLE`, `extra_amount` / `amount`, and `extra_at` / `at` (epoch
milliseconds or an ISO-8601 string; default now). Text is trimmed and capped,
and an ordered broadcast receives one of a fixed result set (`RESULT_QUEUED`
/ `"queued"`, `RESULT_LOGGED` / `"logged"`, `RESULT_SKIPPED_CODE` /
`"skipped_code"`, or `RESULT_ERROR` / `"error"`) with no event counts or
exception text.

An event that looks like a sign-in code, one-time password, or magic
sign-in link never leaves the phone: the same words and digit rules the
host checks are applied to the source, title, text, and amount first. Once the
active dashboard's plugin reports `shortcut-inbox` (or this phone has already
agreed an inbox key with it), every other event is persisted into the
encrypted queue on the phone (at most 50 per dashboard and profile, never
older than 30 days) and the receiver returns `"queued"` right away; delivery
runs asynchronously in the background, sealing batches end to end to the
plugin inbox (X25519 key agreement, HKDF-SHA256, ChaCha20-Poly1305) over the
signed-in dashboard connection, never through the push relay. Queued events
drain immediately after enqueue, on connect, or when capabilities refresh. If
the host plugin explicitly does not support `shortcut-inbox`, or the phone is
offline without an agreed inbox key, the event is rejected rather than queued.
Removing a saved dashboard forgets its waiting events and keys.

**Settings > Shortcuts inbox** (in **Settings > What Hermes can see & do**, shown once
the plugin reports `shortcut-inbox` or this phone has a key or waiting
events) manages the **Require broadcast token** toggle (with copy and
regenerate controls) and reads back only this phone's logged events sealed
for it alone. It shows waiting events, the latest 50 events per page with
**Load More**, per-event delete, and **Delete Everything From This Phone**
(which clears waiting events first and then the host's copy and key). The
page never opens a chat and lists only the current dashboard and profile's
inbox.

## Settings home and indexed search

Settings home uses iOS's six-group layout with a pinned **Search settings** bar
at the top:

- **Talk to Hermes** — **Chat**, **Voice**, and **Calls from Hermes**
  (capability-gated).
- **How Hermes works** — **Models & providers**, **Edit profile**, **Memory &
  delegation**, **Skills & tools**, **Approvals & safety**, **Passwords &
  logins**, and **Advanced**.
- **What Hermes can see & do** — **Pulse**, **Health**, **Location**,
  **Calendar & phone**, **Shortcuts inbox**, **Ask Hermes About Screen**,
  **Mini apps**, plus quick access to **Scheduled Jobs**, **Projects**,
  **Workspace**, and **Artifacts**.
- **People** — **Bot directory** (group hidden when empty).
- **This app** — **Profiles**, **Appearance**, **Notifications**, plus
  Android-only **Permissions**, **App Language**, **Biometric Lock**, and
  **Updates**.
- **Server & help** — **Connection** (with live status dot), **Saved
  Dashboards**, **Connection Setup**, **Help & privacy**, **Conduit for
  desktop**, **Diagnostics**, and **Sign Out of This Dashboard**.

Typing in **Search settings** matches home rows, subpage cards and rows,
picker options, and active `ProfileConfigSchema` fields (case-, accent-, and
width-insensitive across multi-word queries), ranked by label prefix, word
prefix, label substring, and breadcrumb/help/choice match. Tapping a result
opens the target page, scrolls to the matching card or row (including
off-screen `LazyColumn` items and async-loaded profile settings), briefly
highlights it with an accent border (honoring Reduce Motion), and moves
accessibility focus to it.

## Permissions

**Settings > This app > Permissions** (Android only; iOS has no counterpart) is
one page listing what Conduit can use on the phone, whether Android allows it
now, and where to allow it:

- **On this phone** — camera, microphone, notifications, location, location all
  the time, contacts, calendar, and Health data. **Allow** asks Android's own
  prompt for the permissions the row needs: contacts and calendar each ask for
  reading and writing together. When Android will not ask again, the row says so
  and offers **Open phone settings** (this app's page in Android's settings).
  Location all the time asks in a dialog on Android 10 and opens this app's
  settings on Android 11 and newer. Health data opens **Settings > Health**.
- **Special access** — show over other apps, calls from Hermes, alarms and
  reminders, read notifications, change Do Not Disturb, install updates, and run
  in the background. Each opens its screen in Android's settings.
- **From a computer** — a permission only a computer with adb can grant shows
  its exact command in a copyable, selectable box. No such permission is
  declared today, so the group stays hidden until one is.

Each row shows its state in plain words (**Allowed**, **Allowed all the time**,
**Only while the app is open**, **Not allowed**, or **Can't be checked on this
phone**) and refreshes whenever the page is shown again. Install-time
permissions with no switch to flip, such as network access and vibration, are
left out, as is anything the app does not declare (for example nearby devices or
files). Strings for this page are Android-only English until iOS has matching
text. Typing `adb` in Settings search also finds this page.

## In-App Updates

**Settings > This app > Updates** checks [GitHub Releases](https://github.com/Hermes-Conduit-Android/conduit-android/releases)
for `Hermes-Conduit-Android/conduit-android` and can download and install the signed APK
for you (Android asks once for install permission; the system installer
still confirms). Two channels: **Stable** follows the latest non-draft,
non-prerelease release; **Pre-release** follows the highest SemVer among
recent releases, so a newer stable is never hidden behind an older
prerelease. A pre-release tag written without a dot (`v0.3.1-rc2`, as this
project tags them) is compared by its number, so rc10 is newer than rc9.

- Checks run automatically when the main app opens and is unlocked, at most
  once every 6 hours, and manually via **Check for Updates** (never when
  hailing the digital assistant overlay). Install prompts likewise only open
  while the main app is open and unlocked without the assistant overlay active;
  otherwise a ready-to-install notification is posted instead. Conditional
  requests cache the release's ETag (a `304` means nothing changed; the last
  seen release is kept so the badge and banner survive restarts).
- Downloads come only from allowlisted GitHub HTTPS hosts over a clean
  connection (no dashboard auth, no Cloudflare interceptors), and the APK's
  SHA-256 is verified before it is handed to the installer. You can also
  verify any manual download yourself against `checksums-sha256.txt` on the
  release page (see [signed releases](RELEASE-GITHUB.md)).
- **Wi-Fi-only** (on by default) defers automatic downloads, including on
  metered Wi-Fi, until unmetered Wi-Fi. **Data Saver** forces automatic
  updates off entirely while it is enabled, whatever the toggle says; the
  toggle otherwise defaults to on. When the policy defers, the update
  still shows as available, with the reason named.

## Diagnostics

**Settings > Server & help > Diagnostics** (also reachable while signed out under
**Need help connecting?** on the sign-in screen) shows a 1,000-entry redacted
event log for troubleshooting without ADB, with **Copy**, **Save to file**,
**Share**, and **Clear**.

- **Allow-list with redaction.** Only six explicit event sources are recorded:
  connection state transitions, host turn-running state changes, Direct
  Connection watcher transitions and sweep changes, attachment staging outcomes
  (coarse size buckets, never file names or contents), notification tap
  surfaces, and uncaught crashes. Every message is redacted before storage
  (stripping URL credentials, query strings, and fragments;
  `Authorization`/`Bearer`/`Basic` headers; token/password/secret/API-key
  fields; JWTs; base64 data URIs; and 100+ character base64 runs).
- **Live turn and Direct Connection read-outs.** The top card shows **Host
  reports running** (`yes` / `no` / `unknown`), **Last host event**, and
  Direct Connection state (**armed**, **profiles polled**, **last sweep**,
  **last poll result**, and **last error** when present), updated without
  flooding the ring buffer. All read-outs are included in the exported snapshot.
- **Crash persistence.** The in-memory ring clears on process restart, except
  that an uncaught crash is written redacted to app-private storage before
  delegating to the system handler and loaded back on the next launch until
  cleared.

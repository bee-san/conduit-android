# Conduit Visual Style

The shared visual style for the Conduit phone apps: iOS (`hermes-conduit`)
and Android (`twbluenaxela-conduit-android`). Contributors and agents:
read this before changing any UI. When this file and the code disagree,
the code wins — fix this file in the same change.

## How to use this file

- iOS is the design source. Android ports iOS tokens, proportions, and
  motion curves; it does not invent a parallel look. See
  [Known divergences](#known-divergences).
- This file covers the phone V2 shell. Legacy iOS screens, Watch, CarPlay,
  and widgets adapt the same tokens at their own sizes; do not invent a
  new look there either.
- Identical copies live in `docs/STYLE.md` in the Android repo, at the
  root (as `STYLE.md`) in the iOS repo, and in the workspace folder
  that holds both. Keep every copy in sync in one change.
- The donor repo (`kingdomino-conduit-android`) is reference material
  only. Never copy its style over the shipped apps without checking it
  against this file and the iOS source.

## Source of truth in code

iOS paths are relative to the iOS repo root. Android paths are
relative to `app/src/main/java/app/conduit/android/`.

| Concern | iOS | Android |
| --- | --- | --- |
| Colors, glass, motion | `Conduit/Theme.swift` | `ui/theme/ConduitColors.kt`, `ConduitMotion.kt` |
| Appearance picks | `ConduitAccentChoice` in `Theme.swift` | `ui/theme/Appearance.kt` |
| Custom accent math | `Shared/WatchVoice/CustomAccentColor.swift` | `ui/theme/CustomAccentColor.kt` |
| Backdrop | `ConduitBackdrop` in `Theme.swift` | `ui/theme/ConduitBackdrop.kt` |
| Chat type | `Views/Components/ChatTypography.swift` | `MarkdownContent.kt`, `data/ChatDeviceSettings.kt` |
| Chrome type | `Views/Components/ScaledFont.swift` | `ui/ConduitTheme.kt` (`ConduitTypography`) |
| Spacing, radii, widths | `Views/Components/ReadableContentWidth.swift` (widths) | `ui/theme/ConduitSurfaces.kt` (`ConduitSpacing`, `ConduitRadius`, `ConduitReadableWidth`) |
| Surfaces and rows | `settingsCard`, `ConduitList` in `Views/AuxiliaryViews.swift` | `ui/theme/ConduitSurfaces.kt`, `ConduitChrome.kt` |
| Tab bar | `V2CapsuleTabBar` in `Views/V2/V2Shell.swift` | `V2CapsuleTabBar` in `ui/theme/BottomChrome.kt` |
| Badges and dots | `NeedsYouViews.swift`, `V2/V2SessionRow.swift` | `ui/theme/ConduitBadges.kt` |
| Thinking orbs | `Views/ThinkingOrbs/*` | `ui/orbs/ThinkingOrb.kt`, `ui/orbs/ConduitOrb.kt` |
| Haptics | `Services/Haptics.swift` | `ui/Haptics.kt` |

## Principles

1. **Calm over loud.** One accent, faint fills, hairline borders, soft
   shadows. The backdrop glow carries the color; content stays quiet.
2. **Dark first.** Dark amber on navy is the original look and the
   default on both platforms. Light mode is a first-class sibling with
   its own darker shades, never an inversion.
3. **Tokens, not literals.** New UI reads the tokens above. A raw hex or
   `Color(red:…)` in a screen is a review block. Existing literals stay
   only until their surface is next touched.
4. **Glass floats, cards sit.** Floating chrome (tab bar, pills, menus,
   docks) is frosted glass. Grouped content (settings cards, chat cards)
   is a quiet tonal fill with a hairline. Never swap the two.
5. **Color never stands alone.** Every status color pairs with a symbol
   and a word (see [Status colors](#status-colors)). Dots and badges are
   decoration over a labeled control, never the only signal.
6. **Motion is spring, brief, and optional.** Springs everywhere, a
   0.95 press shrink, and Reduce Motion honored on every animation.
7. **Text scales; chrome does not break.** Transcript text follows the
   user's text size freely. Fixed chrome caps its glyphs so controls
   never clip at accessibility sizes.

## Color

### Canvas and text

| Token | Dark | Light |
| --- | --- | --- |
| Background (canvas base) | `#0B0D12` | `#F0F2FA` |
| Surface (secondary background) | `#1C1C1E` | `#F2F2F7` |
| Surface variant | `#2C2C2E` | `#E5E5EA` |
| Composer foundation | `#12141B` | `#FFFFFF` |
| Text primary | `#F5F5F7` | `#000000` |
| Text secondary | `#8E8E93` | `#6C6C70` |
| Text tertiary (quiet hints only) | `#48484A` | `#C7C7CC` |

- iOS reads text and surfaces from system adaptive colors
  (`Color.primary`, `.secondary`, `.systemBackground`). Android pins the
  hex values above in `ConduitColors`.
- Tertiary text is for timestamps, hints, and counts only. On iOS it
  rises to secondary under Increase Contrast (`ConduitTertiaryStyle`);
  on Android `ConduitColors.TextTertiary` rises to `TextSecondary`
  under system increased contrast the same way. Never set body text
  in tertiary.
- Android dynamic (wallpaper) color is **off**, always. Colors come from
  `ConduitColors`, which reads `AppearanceSettings`.

### Accent

Amber is the default and the signature look. The user picks among six
presets or a custom color in Settings > Appearance. Light-mode shades
are darker than dark-mode shades so white text stays readable on them.

| Preset | Dark | Dark soft | Light | Light soft |
| --- | --- | --- | --- | --- |
| Amber (default) | `#E0AA47` | `#FACF7A` | `#8C5E21` | `#AB7D47` |
| Blue | `#5494FA` | `#94C2FF` | `#1F5CCC` | `#457AD9` |
| Green | `#4DB878` | `#8ADBA3` | `#177845` | `#368F5E` |
| Teal | `#38B3BF` | `#80DBE3` | `#0A7382` | `#298C99` |
| Purple | `#9E7AF5` | `#C9B3FF` | `#6E47CC` | `#8A69D9` |
| Pink | `#ED6BA3` | `#FFA6C9` | `#C23070` | `#D4598F` |

Rules:

- Read the accent through the token (`Color.conduitAccent` on iOS,
  `ConduitColors.Accent` on Android). Never hardcode a preset value.
- Sent bubbles always use the **light-mode** accent shade, in both
  modes, fading to the same shade at 80% brightness. Bubble text is
  white. Both platforms hold this to WCAG AA.
- Text or icon on an accent fill uses `markColorOn` (black or white,
  whichever contrasts more). Never assume the accent's dark shade wants
  white text.
- A custom accent keeps the pick's hue and saturation; only lightness
  moves, just enough to reach 4.5:1 on the backdrop it draws on. Do not
  add custom accent shades by hand.
- `conduitAura` / `Aura` (`#6194FA`, blue) is **not** the accent. It is
  the backdrop's second glow and the voice/speaking tint. Do not drift
  it with the accent pick.

### Status colors

Each token always pairs with an SF Symbol / icon and a word.

| Token | Meaning | Dark | Light |
| --- | --- | --- | --- |
| Attention | Approval or input waiting | `#F5A63D` | `#BD6B0A` |
| Success | Finished work | `#61CD80` | `#218745` |
| Scheduled | Scheduled runs | `#AB8FFA` | `#7052CC` |
| Voice | Speaking, audio, images | `#BD87FA` | `#824FD1` |
| Destructive (Android token) | Errors, destructive actions | `#FF453A` | `#D70015` |

- iOS has no destructive token; it uses system red. Android uses
  `ConduitColors.Destructive`. Match the platform you are in.
- Call colors are separate: end-call red `#DC2626`, active-call green
  `#22C55E` dark / `#16A34A` light (Android `CallEndRed`,
  `CallActiveGreen`).

## The living backdrop

Every screen sits on `ConduitBackdrop`: the canvas base, a warm glow
drifting over the upper half, a blue aura drifting along the bottom,
then a bottom shade (dark mode) or a 5% accent wash (light mode).

- Warm glow: the accent, or the active profile's glow color when one is
  set. Opacity 0.20 dark / 0.24 light. Aura opacity 0.14 dark / 0.10
  light. Glow color changes cross-fade over 600 ms.
- Drift is a 26 s out-and-back cycle at 10 fps. Only main surfaces opt
  in with `drifts: true` (chat, session list, sign-in). Sheets and
  pushed screens hold the still composition.
- Drift pauses under Reduce Motion, Low Power / Power Save, thermal
  throttling, and off screen, and after two minutes without
  interaction until the next touch or resume. Both platforms offer a
  "Moving background" off switch in Settings > Appearance. Pausing
  keeps the frozen phase, so resuming continues the cycle where it
  stopped.
- iOS additionally supports a user-picked window background (picture,
  solid, or gradient) in place of the glow. Android draws the glow only.
- Never put a live blur or a second backdrop behind scrolling content.
  The backdrop is drawn once and flattened; content scrolls over it.

## Typography

No bundled fonts on either platform. iOS uses the system SF fonts;
Android uses the system sans (`FontFamily.SansSerif`) and monospace.
Do not add a brand font without changing both apps and this file.

### Interface text

- iOS: Dynamic Type styles through `ScaledFont` (`.headline`,
  `.subheadline`, `.footnote`, `.caption`, `.caption2`, …). At the
  default size: body/headline 17, callout 16, subheadline 15,
  footnote 13, caption 12, caption2 11 for labels and hints.
- Android: `ConduitTypography` in `ui/ConduitTheme.kt`. The ramp is
  `sp`-scaled and proportioned after the iOS ramp: headline 28/34 bold,
  title 20/26, 17/22, 15/20 semibold, body 16/23, 15/20, 14/19,
  labels 13/18, 12/16, 11/14.
- Pinned chrome caps glyph growth so fixed controls never clip: iOS
  caps fixed glyphs at `xxLarge` and list rows at `accessibility3`;
  Android clamps `fontScale` to 1.35 on top bars, tab bars, sheet
  headers, and badges (`ClampedFontScale`, badges at 1.0). Transcript
  prose is never capped.
- Numerals that tick, count, or align in columns use tabular figures
  (`monospacedDigit` on iOS, `tnum` via `tabularNumbers()` on Android):
  timers, timestamps, counts, metrics.

### Chat text

Transcript typography is governed separately from chrome on both
platforms, and only there.

- iOS (`ChatTypography`): size step × Dynamic Type. Steps are
  0.85 / 0.925 / 1.0 / 1.125 / 1.25. Typefaces: standard, rounded,
  serif, mono (SF system designs). Roles: body, headings
  (h1 title2 bold → h4+ subheadline bold), quote (italic),
  table header (bold caption), table body (footnote), thinking
  (callout), code (monospaced footnote-size; source mono caption-size).
  Code stays monospaced in every typeface.
- Android (`MarkdownContent.kt`, `ChatDeviceSettings`): chat body
  17sp/23sp; headings h1 22/28 bold, h2 20/26 bold, h3 18/24 semibold,
  h4+ 17/22 semibold; code 13sp/18sp monospace. Sizes: 0.85 / 0.925 /
  1.0 / 1.125 / 1.25. Typefaces: System, Serif,
  Monospace, Rounded (medium-weight sans approximation).
- Android compact ramp (settings-surface markdown): body 14/20,
  h1 18/24, h2 16/21, h3 15/20, tighter block spacing. Use it only
  inside settings cards, never in chat.
- Wide columns step chat text up with width on iOS; Android scales
  only by the user's chat text size. Do not add a second scaling path.

## Spacing, radii, and widths

Android codifies the grid in `ConduitSpacing` / `ConduitRadius`
([source map](#source-of-truth-in-code)). iOS has no spacing object;
its files use the same literals. Match the surrounding file on iOS,
use the tokens on Android.

| Token (Android) | Value | Use |
| --- | --- | --- |
| `XXS` / `XS` / `SM` / `MD` | 2 / 4 / 8 / 12 | Inner gaps, chip padding |
| `ScreenHorizontal` | 16 | Screen edge padding |
| `TranscriptHorizontal` | 18 | Chat transcript inset |
| `TranscriptRowGap` | 18 | Gap between transcript rows |
| `LG` / `XL` / `XXL` | 20 / 24 / 28 | Card padding, section rhythm |

Common iOS literals follow the same scale: 4, 6, 8, 10, 12, 14, 16,
18, 20, 24. Prefer these over inventing a new spacing value.

### Corner radii (both platforms, continuous corners)

| Surface | Radius | Notes |
| --- | --- | --- |
| Composer | 30 | The resting pill morphs from this |
| Tab bar capsule | 28 | `ConduitRadius.TabBar` |
| Sheet (Android token) | 28 | iOS sheets are system sheets |
| Chat card | 22 | Rich cards, transcript cards |
| Control capsule | 22 | Groups of capsule icon buttons |
| User bubble | 21 | Sent messages, steer cards |
| Segmented control | 21 | Android token |
| Settings card | 20 | Grouped settings and list cards |
| Glass surface / control | 18 | Default glass radius |
| Banner | 18 | Android token |
| Reply chip | 16 | Quoted-reply chip in composer |
| Attachment chip | 14 | Composer attachment strip |
| Code block | 14 | `ConduitCodeBlock` |
| Row highlight, icon badge | 14 / 9 | Selected row tint; settings icon tile |

- Always use continuous corners (`RoundedRectangle(…, style:
  .continuous)` on iOS, `RoundedCornerShape` on Android). Sharp
  corners exist only where a system control imposes them.
- Pills and capsules use half-height radius (full-round ends), not a
  large fixed number.

### Readable widths (identical numbers on both platforms)

| Column | Base | Max | Rule |
| --- | --- | --- | --- |
| Chat | 760 | 1040 | 72% of available, clamped |
| Settings | 720 | 980 | 72% of available, clamped |
| List alone | 720 | 720 | Chats/Bots list on wide windows |
| Call | 640 | 640 | Voice call captions and controls |

On wide windows the column centers and its text steps up (iOS) or
holds size (Android). Never let chat lines run the full window width.
Split view starts at 806dp on Android (`ConduitReadableWidth`); iOS
splits list-beside-chat by window layout, not by this constant.

### Touch targets

- Minimum 44×44 everywhere. Tab items are at least 48 tall. The
  top-bar back button is a 48 hit area wrapping a 40 glass circle.
- Small faces sit inside large hits: composer controls are a 32 face
  in a 44 hit area on both platforms. Never shrink the hit area to
  match a small glyph.
- The main action button beside the tabs is a 56 circle on both
  platforms.

## Surfaces and glass

Three surface kinds. Pick by role, never by taste:

| Kind | Look | Use for |
| --- | --- | --- |
| Glass | Frosted translucent fill, specular rim, soft shadow | Floating chrome only: tab bar, top-bar pills, menus, docks, sheets' headers |
| Quiet card | 5–8% tonal fill, 0.5 hairline, no heavy shadow | Settings groups, chat cards, list groupings |
| Solid | Opaque canvas/surface color | Composer body, anything text is typed into over scrolling content |

- iOS glass is the system compositor (`glassEffect` on iOS 26+, in a
  `GlassEffectContainer(spacing: 16)` when controls sit adjacent), with
  an `ultraThinMaterial` + white 14% hairline fallback before iOS 26.
  Both branches must keep the same corner radius and covered area.
- Android glass is faked, deliberately: a translucent fill
  (`GlassFill` / `GlassBarFill`) plus a 1dp vertical specular rim
  (`glassBorderBrush()`: white 22% fading to 8% in dark, white 85% to
  black 10% in light) and a soft shadow (6–8dp, black 36–38% dark /
  12% light). There is no live blur over scrolling lists, and dropdowns
  must not use window blur (`ConduitDropdownMenu` documents why: OEM
  banding). Do not add a blur stack to make Android "more iOS".
- Prominent (accent-filled) glass takes a brighter rim
  (`prominentBorderBrush()`, white 24% → 10%) and a `markColorOn`
  foreground.
- Quiet cards: fill is primary at 5% (8% for iOS list rows in dark),
  stroke primary at 7%, line width 0.5
  (`settingsCard(20)` on iOS; `ConduitSettingsCard` /
  `ConduitChatCard` on Android). Chat cards layer an optional semantic
  tint under the same fill.
- Dividers are 0.5 hairlines at primary 8%, inset to align with row
  text (Android default inset start 58, end 14). No full-bleed rules
  inside cards.
- Content fades, never hard-clips, under floating chrome: lists and
  transcripts dissolve at the top/bottom edge
  (`conduitSoftEdgeFade` on Android; matching edge fades on iOS). Keep
  bottom clearance for the floating tab bar (measured, not guessed:
  iOS `tabBarClearance`, Android `LocalShellBottomChrome`).

## Shell and navigation

The V2 shell is shared in structure on both platforms:

- A floating glass capsule tab bar over the content, 28 radius, 4
  padding, each tab a 48-tall icon-over-label item. Selected tab:
  accent icon and label over a primary-8% capsule highlight that
  slides on the overshoot spring. Unselected: secondary.
- A 56 accent circle beside the bar: voice by default, new-chat when
  that preference is on, pulsing green call button while a call is
  live. Icon-only, with a spoken label.
- At most five tabs show. Chats (Sessions) and Settings always show.
  Default order: Bots, Chats, Tasks, Settings. Optional tabs wait
  before Settings. An opened hidden tab stands in the bar until left.
- Tab switches cross-fade instantly (no slide across the whole
  screen); only the highlight, the bar's own entrance, and small
  disclosures animate.
- Top bars float over the backdrop: back chevron in a 40 glass circle,
  left-aligned title (semibold, iOS headline / Android titleMedium)
  with a secondary subtitle, trailing actions in a glass capsule
  (`V2ControlCapsule` / `ConduitControlCapsule`, 22 radius; iOS glyph
  16 semibold in a 36 frame, Android glyph 20dp, both in 44 targets).
  Centered titles keep a balancing spacer.
- Unseen dots are 7dp accent dots at the tab icon's corner, plus the
  larger 9dp bordered dots/badges on rows and profile chips
  (`ConduitLiveDot`, `NeedsYouDot`, `ConduitUnreadDot`). A dot is never
  the only carrier: the control keeps its label or badge count.

Tab icons and titles (the one deliberate naming split):

| Tab | iOS title / SF Symbol | Android title / Material icon |
| --- | --- | --- |
| Bots | Bots / `person.2` | Bots / `SmartToy` |
| Chats | Sessions / `bubble.left.and.bubble.right` | Chats / `Forum` |
| Tasks | Tasks / `checklist` | Tasks / `TaskAlt` |
| Pulse | Pulse / `waveform.path.ecg` | Pulse / `Bolt` |
| Artifacts | Artifacts / `square.grid.2x2` | Artifacts / `FolderOpen` |
| Inbox | Inbox / `tray.full` | Inbox / `Inbox` |
| Settings | Settings / `slider.horizontal.3` | Settings / `Settings` |

iOS also has a Live Pages (`macwindow`) tab; Android does not. Do not add a
tab to one platform alone without recording the gap here.

## Components

Reuse the platform component before building a new one. Android names
are listed; iOS equivalents sit in the same roles.

- **Buttons.** Accent capsule CTA (`ConduitAccentButton`): filled
  primary with `OnAccent` label at 40 height, tonal and destructive
  variants as tinted fills with a 0.5 tinted border at 36 height.
  Settings actions are smaller capsules (iOS `SettingsButtonStyle`:
  36 height, 38 for the committing primary; dark text on dark-mode
  gold, white on light-mode brown). Disabled state is 45–48% opacity,
  never a different shape. Every button takes the 0.95 press shrink.
- **Icon buttons.** 44 hit, 20 glyph (`ConduitCapsuleIconButton`,
  `ConduitCircleButton`), optional 8dp status dot at top-end. The
  shared add button is a 44 glass circle, radius 22
  (`V2AddGlyph` / `ConduitAddButton`): plus glyph in accent, or filled
  accent with `markColorOn` plus when prominent. Use it for every
  "new" affordance so all `+` controls read as one.
- **Settings rows.** Inside a quiet card: optional 32 squircle icon
  tile (14% tint fill, 0.5 border at 25% tint, 18 icon, 9 radius),
  title in body, subtitle in secondary small, trailing value or
  status pill, chevron-right in tertiary when tappable
  (`SettingsBadgeRow`). Android rows are at least 54 tall. Toggles keep the same
  tile and text (Android `SettingsToggleRow`; system switch on iOS).
  Key-value rows pair a secondary label with a medium primary value
  (`SettingsInfoRow`).
- **Section headers.** Small semibold label in secondary with a
  tabular count in tertiary and an optional animated chevron
  (`ConduitSectionHeader`; iOS `SettingsSectionHeader` adds the
  group's symbol in its tint). Headers are accessibility headings.
- **Segmented bars.** Glass capsule, 4 padding, selected segment is
  accent-tinted fill (22%) with a 0.5 accent border (45%) and accent
  semibold label; unselected labels are secondary medium
  (`SettingsSegmentedBar`). Theme and avatar-shape pickers use this.
- **Pills and badges.** Status pill: tint at 15% fill, 0.5 border at
  35%, 11px semibold tinted label (`SettingsStatusPill`,
  `ConduitStatusBadge`). Count badge: filled capsule, bold 10px
  tabular numerals, 1dp dark cutout rim, capped at `9+`
  (`ConduitCountBadge`; needs-you badges are Attention fill with black
  numerals). Live dot: 9dp, 1dp dark rim, calm 900 ms pulse that
  stops under Reduce Motion.
- **Empty states.** Frameless on both platforms: iOS system
  `ContentUnavailableView` (and custom variants), Android
  `ConduitEmptyState` — a centered column (max width 360) directly on
  the backdrop or sheet surface, with a 56 tinted icon disc (1dp tinted
  rim, 28 icon), title, secondary description, and optional accent CTA.
  Follow the same anatomy on both: one icon, one message, one action —
  no illustration sprawl, and no glass card frame.
- **Banners.** Attention / destructive / success tinted glass surface
  (18 radius, tint 10% fill, 35% rim) with an 18 icon and small primary
  text (`SettingsNoticeBanner`). The icon carries the tone; color
  never stands alone.
- **Sheets, dialogs, menus.** Sheet headers share one anatomy
  (`ConduitSheetHeader` on both platforms): a centered headline title
  (Android `titleMedium`, iOS `.headline`; up to two lines) and optional
  centered subtitle, kept clear of a trailing 44 frosted-glass close
  button (18 radius, `Close <title>` label), over a hairline divider.
  Menus are frosted glass, 18 radius, 1dp specular rim, high-opacity
  fill, no Material tonal wash (`ConduitDropdownMenu`). Destructive menu
  items are destructive red; disabled items sit at 38%.
- **Avatars.** Bot faces and group icons follow the user's shape pick:
  squircle (corner = 28.57% of the side, the default) or circle
  (`BotFaceStyle` both platforms). People's own pictures stay round.
  Fallbacks are a monogram disc or starter face in the bot's color —
  never a generic letterform where real artwork exists, and on Android
  never iOS artwork (see [process rules](#contributor-and-agent-checklist)).
- **Source circles.** Session and activity rows use a 38 tinted disc
  (14% fill, 0.5 rim at 25%, 19 icon) when there is no picture
  (`ConduitSourceCircle`).

## Chat surfaces

- **Transcript.** Assistant text draws full-column on the backdrop
  (no bubble). Sent messages sit in the accent-gradient bubble
  (radius 21, padding 17×11, white 20% rim, accent-tinted shadow,
  white text). Steer messages are aura-tinted cards (aura 10% fill,
  32% rim, radius 21) with a "Steered" pill. Refused messages are
  secondary dashed-outline cards. Footers (timestamp, copy, more)
  are quiet secondary caption text under the row.
- **Row rhythm.** Transcript inset 18, row gap 18, quote cards and
  reaction chips tucked to the bubble edge. Long replies collapse by
  the user's line-count pick (default 30 lines) behind a summary row.
- **Cards in chat.** Quiet chat cards (radius 22, tinted fill, 0.5
  hairline) carry approvals, clarifies, tool/thinking runs, and rich
  cards. Card headers pair a status icon with a word; the tint names
  the outcome (success, attention, scheduled, voice). Rich cards
  clip at 22 with continuous corners.
- **Composer.** Solid foundation (never glass: typed text must not
  show scrolling content through it), radius 30, 1pt stroke (white
  14% dark / black 9% light), morphing between resting pill and
  expanded bar on the response/transition spring. Round controls
  are 32 faces in 44 hits: mic/dictation, context ring, and the trailing action
  button (send arrow, stop, or busy-mode choices — steer, interrupt,
  queue — by long press). Reply and attachment chips sit above the
  field inside the same surface (16 and 14 radius). The placeholder
  stays one line at every text size.
- **Markdown and code.** Headings follow the ramp in
  [Chat text](#chat-text). Code blocks are 14-radius bordered cards:
  a header strip with language label and Copy (which flips to a
  checkmark "Copied"; Android holds it for 1.5 s), syntax-highlighted
  monospace body on a recessed fill (near-black in dark, `#F3F5FB` in
  light, translucent black on accent), and a "Show more" footer for
  previewed blocks. Quotes on Android have the same Copy as an icon in
  the top corner. Oversized content slices behind "Show more"
  rather than stretching the column; Android also pages tables and
  caps cell length.
  Formulas and diagrams render in web content tinted to the text
  color; their host cards follow chat typography.

## Iconography and voice visuals

- iOS uses SF Symbols at regular/semibold weights, typically 16–17pt
  in chrome (tab glyphs 17 semibold, capsule glyphs 16 semibold).
  Android uses Material Symbols Rounded at 18–20dp in chrome, 12–14dp
  in pills and chips. Glyphs inside fixed frames are size-capped
  (see typography).
- Android's `ConduitIcons` hand-builds SF-style thin outlines where
  Material has no match (chevrons, copy, quote, branch, ellipsis,
  expand). Prefer it over a filled Material icon for text-row actions;
  every icon button carries a `contentDescription` / accessibility
  label, and decorative row icons are hidden from accessibility.
- Directional icons mirror for RTL (Android `AutoMirrored.*`, iOS
  symbols that flip). Chevrons that disclose point right when closed
  in LTR and rotate -90° when collapsed (Android section headers).
- **Voice level.** Five rounded bars (resting fractions
  0.34 / 0.62 / 0.90 / 0.62 / 0.34) animate while speaking and rest
  still otherwise (`V2VoiceBars`). The live-call screen draws level
  bars, not the orb.
- **Liquid orb.** The legacy call surface's Siri-style orb ports
  faithfully: grey-gold at rest, cool blue while listening/thinking,
  bright gold while speaking. iOS renders Metal; Android renders an
  AGSL shader on API 33+ with a Canvas fallback on API 26–32
  (`LiquidOrb.kt`). It freezes under Reduce Motion and powers off
  screen.
- **Thinking orbs.** Active bot work uses the procedural dotted
  `thinking-orbs` renderer (`ConduitOrb` in `ui/orbs/` on Android,
  `Views/ThinkingOrbs/` on iOS) tinted in working blue (`#0A84FF` dark /
  `#007AFF` light, `ConduitColors.WorkingOrb`): orbits for general
  working, scanning globe for searching/reading/browsing, twisting cube
  for terminal/coding, node web for delegating/messaging/MCP, and
  flowing ribbon for thinking. Two tuned presets (`px20` inline, `px64`
  standalone) draw vector-crisp on Canvas, freeze to a deterministic
  still frame under Reduce Motion, Power Save, moderate+ thermal
  throttling, or off screen, are hidden from accessibility, and always sit
  beside readable text.
- **Work indicators.** Working/queued states pair the thinking orb (or
  calm pulsing dot where appropriate) with readable words ("Working",
  "Thinking", "Queued"), never a lone spinner or color alone. An
  animated indicator always carries a text label.

## Motion and haptics

One vocabulary, same numbers on phone and desktop:

| Curve | iOS | Android | Use |
| --- | --- | --- | --- |
| Response | spring 0.34 / 0.82 | damping 0.82, stiffness 400 | Composer morph, bar entrance |
| Transition | spring 0.46 / 0.84 | (use ease/response) | Pushes, sheet movement |
| Ease | spring 0.50 / 0.90 | damping 0.90, stiffness 220 | Pushes, resizes, expand/collapse, list reorder |
| Overshoot | spring 0.45 / 0.72 | damping 0.72, stiffness 260 | Tab highlight, menus, toggles, presses |
| Settle | easeOut 220 ms | tween 220 ms | Fades, small state changes |
| Profile fade-out | easeOut 170 ms | tween 170 ms (120 reduced) | Fade before profile switch |

- Press feedback is uniform: scale to **0.95** on the overshoot
  spring (`PressableButtonStyle` / `conduitPressable`). Under Reduce
  Motion there is no scale; the control dims to 70% opacity instead.
- Reduce Motion collapses every spring to the settle fade (iOS
  `ConduitMotion.ease/overshoot(reduceMotion:)`; Android
  `rememberReduceMotion()` from `ANIMATOR_DURATION_SCALE`, the same
  220 ms ease-out settle). Infinite pulses (live dot, resume-call glow,
  backdrop drift, orb) stop or still under Reduce Motion, leaving a
  still state that still says what is happening.
- Animate transform and opacity, not layout properties, so busy
  transcripts stay smooth. List reorders glide (`reorderMotion` on
  iOS) but hold still while the list is scrolling and on first draw.
- Haptics are sparse and deliberate, behind the user's haptics switch
  (on by default on both): selection ticks for segmented/picker/tab
  changes, light taps for sends and row actions, success/error for
  completed mutations. iOS has soft/light/medium/rigid and Core
  Haptics response patterns (`Haptics`); Android maps selection
  (`CLOCK_TICK`), tap (`VIRTUAL_KEY`), long-press (`LONG_PRESS`), and
  confirm/reject (API 30+, with tap and long-press fallbacks)
  (`ui/Haptics.kt`), with no custom response waveforms. Do not add
  haptics to passive scrolling or every tap.

## Accessibility and performance guardrails

These are part of the look, not polish added afterward:

- **Contrast.** Text and tinted labels hold WCAG AA (4.5:1) on the
  backdrop they draw on. Accent shades, custom accents, bubble fills,
  and `markColorOn` pairs are built to that bar; new color pairs must
  meet it too. Tertiary text never carries essential information.
- **Not color alone.** Status always pairs color with a symbol and a
  word (or a spoken label). Dots, glows, and pulses are redundant
  decoration over labeled controls.
- **Large text.** Rows stack instead of truncating at accessibility
  sizes (iOS `AdaptiveStack`); pinned chrome caps glyphs (iOS caps,
  Android 1.35 clamp). Test new rows at the largest text size.
- **Reduce Motion everywhere.** Every animation path must have a
  still or fade equivalent, reached through the platform tokens
  above — never an `if` sprinkled at the call site alone.
- **No live blur over scroll.** Glass over scrolling content is a
  translucent fill with a rim (Android) or the system compositor
  (iOS 26). Never stack blur views behind lists, and never animate
  layout properties in the transcript.
- **Localization is visual.** Strings wrap in `tr()`/`trf()` (Android,
  regenerated from iOS sources) or `AppLocalization` (iOS). Layouts
  must survive longer translations and RTL: no fixed-width labels,
  chevrons and leading/trailing insets mirror.

## Known divergences

Port, don't invent: preserve these shipped differences until a
deliberate port closes them. When you close one, update this table
in the same change.

| Area | iOS | Android |
| --- | --- | --- |
| Tabs | 8 tabs (+ Live Pages); "Sessions" | 7 tabs (`V2Tab.INBOX` registered as optional); "Chats", `Forum` icon |
| Chat typefaces | SF standard/rounded/serif/mono | System/Serif/Mono + sans-medium "Rounded" |
| Window background | Picture/solid/gradient picks | Glow only |
| Glass | System Liquid Glass, material fallback | Translucent fill + specular rim (no blur) |
| Haptics | Full impact/notification/Core Haptics set | Selection, tap, long-press, confirm, reject (no custom response waveforms) |
| Inline video | Media card opens an AVPlayer sheet; reply video is a file card fetched on open | Media3 player inline where the tile sits, in both contexts (host paths via the bounded gateway byte read) |
| Destructive color | System red | `ConduitColors.Destructive` token |
| Spacing tokens | Literals per file | `ConduitSpacing` / `ConduitRadius` objects |

Platform adaptations that are **not** divergences: SF Symbols vs
Material Rounded glyphs, Dynamic Type vs `sp`, Metal vs AGSL/Canvas
orb rendering, iOS system sheets vs Android 28-radius sheets, system
`ContentUnavailableView` vs the Android `ConduitEmptyState`
composable, and iOS's legacy/Watch/CarPlay surfaces having no Android
counterpart.

## Contributor and agent checklist

Before submitting any UI change:

1. Reuse first: an existing token, surface, row, pill, or button in
   the source map. New visual elements need a token and a sibling on
   the other platform, or a recorded gap in the table above.
2. Read colors only through tokens. No new hex literals, no system
   red/blue stand-ins, no dynamic/wallpaper color on Android.
3. Both modes checked: dark and light, light-mode accent shades where
   fills carry text, `markColorOn` for labels on fills.
4. Text checked at large sizes: transcript scales, chrome caps, rows
   stack, nothing clips or overlaps the tab bar/composer clearance.
5. Motion through `ConduitMotion`, press shrink via the shared
   styles, Reduce Motion path exercised, transform/opacity only.
6. Touch targets ≥44, icon buttons labeled, status never color-only,
   numerals tabular where they tick or count.
7. Every new user-visible string localized (`tr()`/`trf()` on
   Android, regenerated with the repo's l10n tool; `AppLocalization`
   on iOS).
8. Android only: never commit iOS app/crew artwork, `google-services`
   files, or signing material; use the repo's own icon artwork. Keep
   code simple and readable — no new wrapper layer for one screen.
9. Siblings checked: the same control or pattern on other tabs,
   sheets, and (where it exists) the other platform. Update this
   file and every copy of it whenever a token value changes.

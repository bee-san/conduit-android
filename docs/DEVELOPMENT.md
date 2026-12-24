# Development tooling reference

Reference for building, testing, and maintaining Conduit for Android: toolchain versions, local
checks and CI, repo invariant checks, testing/lint/fixtures, fixture capture and pairing tools,
and the localization pipeline. Related docs: [CONTRIBUTING.md](../CONTRIBUTING.md) (short
contributor flow), [ARCHITECTURE.md](ARCHITECTURE.md) (app structure),
[PORT-AUDIT.md](PORT-AUDIT.md) (Android-vs-iOS parity), [RELEASE-GITHUB.md](RELEASE-GITHUB.md)
(signed releases), and the [README build section](../README.md#build-from-source).

## Toolchain & Build Configuration

Exact versions, each with its source of truth:

| Tool / setting | Version or value | Source |
| --- | --- | --- |
| JDK | 17 (`JavaVersion.VERSION_17`, JVM target 17) | `app/build.gradle.kts`, CI `temurin 17` |
| Android SDK | 36: `platforms;android-36`, `build-tools;36.0.0` | `app/build.gradle.kts` (`compileSdk`/`targetSdk` 36), `.github/workflows/ci.yml` |
| `minSdk` | 26 (Android 8.0) | `app/build.gradle.kts` |
| Gradle wrapper | 8.14.3 | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | 8.13.2 | `gradle/libs.versions.toml` (`agp`) |
| Kotlin | 2.4.21 | `gradle/libs.versions.toml` (`kotlin`) |
| Compose BOM | 2026.06.01 | `gradle/libs.versions.toml` (`composeBom`) |
| Python | 3 (invoked as `python3`) | `tools/check.sh`, `tools/ci/*.py`, `tools/l10n/*.py`, `tools/conduit-pair` |
| Node.js | ≥22 (`engines >=22`; CI and Docker use 22) | `relay/package.json`, `.github/workflows/ci.yml` |

The app is a single Gradle module (`app/`, package `app.conduit.android`). Currently pinned in
`app/build.gradle.kts`: `versionCode 14`, `versionName 0.2.10`. Bump both together on release;
see [RELEASE-GITHUB.md](RELEASE-GITHUB.md).

Local Gradle resources come from `gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx4g
kotlin.daemon.jvmargs=-Xmx3g
android.useAndroidX=true
org.gradle.caching=true
org.gradle.parallel=true
org.gradle.configuration-cache=true
```

CI passes these same daemon heap settings explicitly for its Gradle steps; see
[Local Checks & CI Pipeline](#local-checks--ci-pipeline).

Release shrinking is off on purpose. `app/build.gradle.kts` sets `isMinifyEnabled = false` and
`isShrinkResources = false` for the release build type because nothing has been tested with R8
yet (kotlinx.serialization, Tink, and Firebase need keep rules). Do not turn them on without a
tested keep-rules pass; see [PLAY-RELEASE.md](PLAY-RELEASE.md).

Everyday build:

```sh
./gradlew :app:assembleDebug
./gradlew :app:bundleRelease   # signed when keystore.properties exists; see RELEASE-GITHUB.md
```

### Optional per-machine files (all git-excluded)

These files live on one machine only. `.gitignore` excludes them, and the repo checks fail if
git tracks any of them (see [Repo Invariant Checks](#repo-invariant-checks-toolscicheck_repopy)).

| File | Purpose | Build behavior without it |
| --- | --- | --- |
| `local.properties` (repo root) | `sdk.dir`, or set `ANDROID_HOME` instead | Gradle/SDK tooling must still find the SDK 36 packages above |
| `app/google-services.json` | Firebase config; the `com.google.gms.google-services` plugin is applied only when this file exists; debug builds (`app.conduit.android.debug`) fail unless it also has a client for that package | The build compiles; FCM registration is unavailable until a config is supplied at runtime (Settings > Notifications). A runtime config also wins over a baked one |
| `keystore.properties` (repo root) + `*.jks` | Release signing: `storeFile`, `storePassword`, `keyAlias`, `keyPassword` | Release builds stay unsigned; debug builds and CI are unaffected |

Never commit these files or paste their passwords anywhere but a secret store. Creating the
upload key and storing the GitHub release secrets is covered in
[RELEASE-GITHUB.md](RELEASE-GITHUB.md).

#### A local `app/google-services.json` breaks the unit tests

The row above says debug builds fail without a matching client. What that looks like:

```text
Execution failed for task ':app:processDebugGoogleServices'.
> No matching client found for package name 'app.conduit.android.debug' in .../app/google-services.json
```

The `google-services` plugin runs that task whenever the file exists, so the failure lands before
a single test executes and `:app:testDebugUnitTest` never starts. Move the file aside for the test
run, or add an `app.conduit.android.debug` client to it:

```sh
mv app/google-services.json /tmp/gs.json && ./gradlew :app:testDebugUnitTest; mv /tmp/gs.json app/google-services.json
```

This only bites locally: on a GitHub-hosted runner the checkout is clean, and `release.yml` clears
any stray copy before it runs the unit tests.

## Local Checks & CI Pipeline

### `./tools/check.sh`

`tools/check.sh` is the local gate. It runs the same check groups as CI (repo/l10n, relay,
Android), though Gradle is invoked differently (see below). The script header calls it "the same
automated checks CI runs", meaning the same groups.

Usage:

```sh
./tools/check.sh            # all three groups: repo + relay + android
./tools/check.sh --quick    # repo + relay only (no Gradle)
./tools/check.sh --repo     # repo/l10n/manifest checks only
./tools/check.sh --relay    # relay Node.js tests only
./tools/check.sh --android  # Android unit tests, lint, and debug build only
./tools/check.sh --help     # print usage (also -h)
```

Flags can be combined (for example `--repo --android`). An unknown option exits with code 2.

What each group runs:

- **Repo group** (`--repo`, part of `--quick` and the full run):
  `python3 tools/ci/check_repo.py`, then
  `python3 -m unittest discover -s tools/ci -p "test_*.py" -v`, then
  `python3 -m unittest discover -s tools/l10n -p "test_*.py" -v`.
- **Relay group** (`--relay`, part of `--quick` and the full run): `(cd relay && npm test)`,
  which is `node --test` (Node built-ins only; no install step).
- **Android group** (`--android`): one invocation,
  `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`,
  using the `gradle.properties` defaults above.

### CI (`.github/workflows/ci.yml`)

Triggers: `pull_request`, `push` to `master`, and manual `workflow_dispatch`. Permissions are
`contents: read`; a concurrency group cancels superseded runs on the same ref.

Jobs:

| Job | Runs | When |
| --- | --- | --- |
| `changes` (`Detect changed areas`, 5 min) | Classifies changed paths into `repo_checks`, `relay`, and `android` outputs | Always |
| `repo-checks` (`Repo, l10n & manifest checks`, 5 min) | `check_repo.py` plus the `tools/ci` and `tools/l10n` Python unit tests (same commands as the local repo group) | `repo_checks` output is `true` |
| `relay` (`Push relay tests`, 10 min) | `actions/setup-node` with Node 22, then `npm test` in `relay/` | `relay` output is `true` |
| `android-tests` (`Android unit tests`, 15 min) | Temurin JDK 17; installs/caches `platforms;android-36` and `build-tools;36.0.0`; caches Robolectric SDK 35 jars; runs `:app:testDebugUnitTest` | `android` output is `true` |
| `android-lint` (`Android lint`, 15 min) | Temurin JDK 17; installs/caches `platforms;android-36` and `build-tools;36.0.0`; runs `:app:lintDebug` in parallel with tests and build | `android` output is `true` |
| `android-build` (`Android debug build`, 15 min) | Temurin JDK 17; installs/caches `platforms;android-36` and `build-tools;36.0.0`; runs `:app:assembleDebug` and uploads the debug APK as a `conduit-debug-pr-<number>` artifact (commit SHA outside PRs, kept 14 days) | `android` output is `true` |
| `ci` (`CI` aggregator, 5 min) | Fails if any needed job ended in a state other than `success` or `skipped` | Always (`if: always()`) |

The `changes` job maps each changed path to outputs (`.github/workflows/ci.yml`):

| Changed path | `repo_checks` | `relay` | `android` |
| --- | --- | --- | --- |
| `.github/workflows/ci.yml` | yes | yes | yes |
| `.github/workflows/*` (other workflows) | yes | no | no |
| `docs/*`, `*.md` | yes | no | no |
| `relay/*` | no | yes | no |
| `tools/*`, `*.jks`, `*.keystore`, `*.p12`, `*.pem`, `*keystore.properties`, `*google-services.json`, `*local.properties` | yes | no | no |
| `app/*`, `gradle/*`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat` | yes | no | yes |
| Anything else | no | no | no |

Workflow and documentation changes are mapped to `repo_checks` on purpose: they run no Gradle
build, but they must not show a green board that ran nothing. The repo checks parse the workflow
YAML (group 3 above), which is the only place that happens.

That is why relay-only and tooling-only PRs skip the Android Gradle jobs: the
`android-*` jobs' `if` condition is false, so those jobs are skipped, and the single stable `CI` check
still reports success (it treats `skipped` as passing). Manual `workflow_dispatch` runs (and
pushes whose `before` SHA is unavailable) set all three outputs to `true` and run everything.

Exact Gradle differences vs local `./tools/check.sh --android`:

| Aspect | Local `check.sh --android` | CI `android-tests` / `android-lint` / `android-build` jobs |
| --- | --- | --- |
| Invocation | One `./gradlew` call with all three tasks | Three parallel jobs (`:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`) so lint and APK assembly run concurrently with unit tests without contending for CPU |
| Heap | `gradle.properties` defaults (`-Xmx4g` daemon, `-Xmx3g` Kotlin daemon, `2g` test fork heap) | `-Dorg.gradle.jvmargs=-Xmx4g`, `-Pkotlin.daemon.jvmargs=-Xmx3g`, `2g` test fork heap |
| Workers | Gradle default (available cores); unit tests use `maxParallelForks = cores / 2` | Gradle default (4 vCPUs on `ubuntu-latest`); unit tests use 2 parallel forks |
| Console | `--console=plain` | `--console=plain` |

Results should agree; under memory pressure the builds can still fail differently by machine.

## Repo Invariant Checks (`tools/ci/check_repo.py`)

`tools/ci/check_repo.py` is a fast Python check that uses the standard library only, plus PyYAML
when it happens to be installed (it turns on full workflow parsing; see group 3 below). Run it and
its unit tests directly, or via `./tools/check.sh --repo` / `--quick`:

```sh
python3 tools/ci/check_repo.py
python3 -m unittest discover -s tools/ci -p "test_*.py" -v
python3 -m unittest discover -s tools/l10n -p "test_*.py" -v
```

On failure it prints every issue to stderr and exits 1; on success it prints a one-line pass
message. It enforces seven groups of invariants:

### 1. Localization XML resources

- `app/src/main/res/values/l10n_strings.xml` exists and contains at least one `<string>` entry.
  Every generated file must be well-formed XML with a `<resources>` root, every `<string>` must
  have a `name`, and duplicate keys within a file are an error.
- **Locale-folder sync:** the set of `values-*/l10n_strings.xml` folders on disk must exactly
  equal the 13 folders in `LOCALE_FOLDERS` (`values-de`, `values-es`, `values-fr`, `values-in`,
  `values-it`, `values-ja`, `values-ko`, `values-pl`, `values-pt-rBR`, `values-ru`, `values-tr`,
  `values-b+zh+Hans`, `values-b+zh+Hant`). A missing or unexpected folder is an error. This map
  must stay in sync with `tools/l10n/l10n.py` and with `locales_config.xml`.
- **No extra translations:** a locale file must not contain a key that is absent from the default
  `values/l10n_strings.xml` (Android would report it as `ExtraTranslation`). Missing keys are
  allowed because partial translation is by design (see
  [Localization Pipeline](#localization-pipeline-toolsl10n)).
- **Placeholder parity:** for each translated key, the count of `%s` / `%N$s` placeholders
  (after removing escaped `%%`) must exactly match the English default. Plural keys (suffixes
  `_zero`, `_one`, `_two`, `_few`, `_many`, `_other`) may use fewer placeholders than the
  default, never more.
- `app/src/main/res/xml/locales_config.xml` exists, and its declared `android:name` locales are
  exactly `en` plus the 13 shipped language tags (`de`, `es`, `fr`, `id`, `it`, `ja`, `ko`, `pl`,
  `pt-BR`, `ru`, `tr`, `zh-Hans`, `zh-Hant`).

### 2. AndroidManifest security invariants

From `app/src/main/AndroidManifest.xml`:

- `<application android:allowBackup="false">` exactly, and `android:dataExtractionRules` set.
- Every component in this non-exported set exists and keeps `android:exported="false"`:
  `.launch.LauncherWidget`, `.push.ConduitMessagingService`,
  `.push.DirectNotificationService`, `.push.ApprovalActionReceiver`,
  `.calls.CallActionReceiver`, `.location.SpotGeofenceReceiver`, `.push.ReplyActivity`,
  `androidx.core.content.FileProvider`.
- Permission-gated exported components keep their exact permission: `.calls.ConduitConnectionService`
  requires `android.permission.BIND_TELECOM_CONNECTION_SERVICE`, and
  `ViewPermissionUsageActivity` requires `android.permission.START_VIEW_PERMISSION_USAGE`.

### 3. Workflow YAML

Every `.github/workflows/*.yml` must be a workflow, not just a file with that extension:

- it parses (with PyYAML when available; otherwise the structural rules below), with no tab
  characters anywhere - YAML indents with spaces;
- it has top-level `on:` and a non-empty `jobs:` mapping, with no duplicate top-level keys;
- every job declares `runs-on` or `uses`, and every step declares `run` or `uses`.

Without PyYAML the check falls back to the tab, indentation, duplicate-key and required-key rules
and says so in its pass line (`workflow YAML (structure only ...)`). GitHub-hosted runners ship
PyYAML, so CI parses for real; a local run without it is the only case that reports the fallback.

This group exists because a docs-only or workflow-only PR used to light up CI green without
running anything (see the path table below) - a green board that means "nothing ran" is worse than
a red one.

### 4. The `CI` aggregator job

A branch ruleset can require the status check named `CI`. GitHub compares that string
literally, and a required check only exists at all if the workflow reports it on pull requests,
so the aggregator's shape is frozen:

- the job id stays `ci`, and its `name:` stays exactly `CI` (matched with hard indentation —
  the workflow's own `name: CI` on line 1 is a different string);
- `if: always()` stays: it is the only reason the aggregator still reports when a job it needs
  was skipped. The check accepts that spelling only — rewriting it as `if: ${{ always() }}`
  fails the check on purpose, so the change gets a human look instead of silently altering
  what a required check depends on;
- `on:` keeps a `pull_request` trigger, or the check never appears on a pull request;
- every job id declared under `jobs:` appears in `ci.needs`. A new job nobody wires in is
  neither waited for nor read, so its failure never blocks a merge while `CI` stays green;
- only one job in the file is named `CI`, since a required check with two contexts is
  ambiguous.

The job scan starts at the top-level `jobs:` key on purpose: triggers such as `push:` sit at
the same two-space indent as a job id, and reading them as jobs would report a permanent,
unfixable error. The whole group is textual, so it also runs without PyYAML.

### 5. Forbidden tracked files

Via `git ls-files`, no tracked path may match `google-services.json`, `keystore.properties`,
`local.properties` (in any directory), or end in `.jks`, `.keystore`, `.p12`, or `.pem`.

Tracked build artifacts are rejected for the same reason a different one: `.pyc` files and
`__pycache__/` paths are in `.gitignore`, so the only way one gets tracked is by predating that
rule — and from then on every run of the tool rewrites it, so it lands in unrelated diffs and
conflicts. Remove such a file with `git rm --cached <path>`; the ignore rule already covers it.

If `git ls-files` itself fails, this one check is silently skipped; the other groups still run.

### 6. Themed dropdown menus

Every `.kt` file under `app/src/main/java` except `theme/ConduitChrome.kt` uses `ConduitDropdownMenu`, not raw `DropdownMenu`, so menus keep the app's theme.

### 7. Settings search index

`ui/SettingsSearchIndex.kt` is generated from the Settings pages' sources, and the check fails while it is behind them.
After adding, renaming or moving a card or row on a Settings page, run:

```sh
python3 tools/ci/settings_search_index.py
```

A new Settings page also needs a `SettingsPage` entry, a row in `ui/SettingsHome.kt`, and a line in the script's `PAGES`.
A new kind of row or heading calls `Modifier.settingsSearchAnchor(title)` and goes into the script's `ROWS` or `HEADINGS`.

Unit tests live in `tools/ci/test_check_repo.py`: placeholder counting ignores escaped `%%`;
XML parsing detects duplicate keys and malformed XML; workflow shape rules reject a job without a
runner, a step without `run`/`uses`, and a non-mapping document; the aggregator check fails on a renamed `CI` job, a missing
`if: always()`, a job missing from `ci.needs`, a missing `pull_request` trigger and a second job
named `CI`; and a live-repo test asserts all guardrail groups
currently pass with zero errors.

## Testing, Lint & Fixtures

### Android unit tests

Test dependencies (`app/build.gradle.kts`, versions in `gradle/libs.versions.toml`): JUnit
4.13.2, Robolectric 4.16.1, MockWebServer (OkHttp 4.12.0), kotlinx-coroutines-test,
`org.json`, plus Compose UI testing (`androidx.compose.ui:ui-test-junit4` and debug-only
`ui-test-manifest` via the Compose BOM). Tests live in `app/src/test/java/app/conduit/android/`
and load fixtures from the classpath (for example `getResource("fixtures/$name")`).

Three setup facts matter:

- **Robolectric resources are included.** `testOptions.unitTests.isIncludeAndroidResources = true`
  puts the merged manifest and resources on the unit-test classpath, as Robolectric requires.
  Robolectric tests use `@RunWith(RobolectricTestRunner::class)`; current examples are
  `push/PushNotifierChannelsTest.kt`, `push/UnifiedPushAndroidTest.kt`,
  `calls/IncomingCallsChannelsTest.kt`, `update/UpdateNotifierChannelsTest.kt`,
  `voice/ReplySpeakerTest.kt`, and `ui/theme/AppearanceChatPreviewPersistenceTest.kt`.
- **Robolectric Compose UI tests use semantic assertions and pinned qualifiers.** UI tests
  such as `ui/ApprovalCardUiTest.kt` run under `@RunWith(RobolectricTestRunner::class)` with
  `@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")` (`sdk = [35]`
  matches Robolectric 4.16.1; `Application::class` skips `AndroidKeyStore` in `ConduitApp`) and
  `androidx.compose.ui.test.junit4.v2.createComposeRule()` (the Compose BOM's non-deprecated v2
  rule). Because `ui-test-manifest` is `debugImplementation`, run Compose UI tests via
  `:app:testDebugUnitTest`, asserting layout visibility through semantics (`assertIsDisplayed()`)
  rather than pixel or golden-image comparisons.
- **MockWebServer socket tests run a real local server.** Many `data/*ApiTest.kt` classes plus
  `net/RpcSocketTest.kt`, `net/DashboardHttpTest.kt`, and `data/ConnectionTest.kt` start an
  OkHttp `MockWebServer` and exercise real HTTP/WebSocket traffic against it. They need a
  loopback listener and are the reason CI runs unit tests in a separate job from lint and APK
  assembly.

Run the full unit suite, or targeted tests with Gradle's `--tests` filter (fully-qualified
class, optionally followed by `.<method>*`):

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "app.conduit.android.proto.ParseTest"
./gradlew :app:testDebugUnitTest --tests "app.conduit.android.proto.ParseTest.<method>*"
./tools/check.sh --android   # tests + lint + debug build, as one invocation
```

Relay tests: `(cd relay && npm test)` runs `node --test` over the 21 files in `relay/test/`
(including the `*.e2e.test.mjs` suites). No `npm install` step is needed: the relay has no npm
dependencies, and CI runs `npm test` right after Node setup. Python tool tests are the two
`unittest discover` commands in [Repo Invariant Checks](#repo-invariant-checks-toolscicheck_repopy).

### Lint policy

Lint is configured in `app/build.gradle.kts` (`lint { ... }`); CI and local checks run
`:app:lintDebug`:

- `baseline = file("lint-baseline.xml")`: pre-existing findings are recorded in the committed
  `app/lint-baseline.xml`, so **PR lint fails only on newly introduced lint errors**. Regenerate
  the baseline with `./gradlew :app:updateLintBaseline` when you intentionally change the set of
  baselined findings, and review the resulting diff; never hand-edit the baseline to hide a new
  error.
- `MissingTranslation` is disabled: untranslated strings intentionally stay in English until iOS
  has a translation (see [Localization Pipeline](#localization-pipeline-toolsl10n)).
- `ignoreTestSources = true`: skips test sources and fixtures to keep PR lint fast.

### Fixture inventory

Fixtures live under `app/src/test/resources/fixtures/`:

- Top level (default capture mode): `status.json`, `gateway_ready.json`, `profiles_list.json`,
  `session_list.json`, `session_create.json`, `session_resume.json`, `turn_events.jsonl`, and
  `e2e_vectors.json`. (`providers.json` is written to this directory only in ticket-auth capture
  mode; see below.)
- `plan2/` (36 files, `--plan2` capture mode): the Plan 2 wire surface (clarify forms, command
  catalog, context breakdown, HTTP pin/archive/restore/rename/unpin/delete and mutation
  snapshots, image attach/detach, message reactions, projects CRUD, queued/steered/redirected
  prompts, slash execution, session compress/title, `status.json`, `gateway_ready.json`,
  `profiles_list.json`, `providers.json`, and `turn_events.jsonl`. The wire format is documented
  in [protocol/plan2.md](protocol/plan2.md).
- `e2e_vectors.json`: sealed-push notification test vectors, loaded by
  `push/NotificationE2ETest.kt`.

Consumers include `proto/ParseTest.kt`, `proto/Plan2ParseTest.kt`,
`proto/Plan2SessionParseTest.kt`, `proto/ClarifyParseTest.kt`, `proto/ContextParseTest.kt`,
`proto/ProjectsParseTest.kt`, `data/ConnectionTest.kt`, `data/ChatReducerTest.kt`, and
`net/DashboardAuthTest.kt`.

### `tools/capture-fixtures.mjs`

Captures real Hermes dashboard traffic as the fixtures above. Node 22 built-ins only (global
`fetch` and `WebSocket`); no npm packages. It fails fast if the global `WebSocket` is missing.

Environment variables (see also the header comment in the script):

| Variable | Meaning |
| --- | --- |
| `HERMES_URL` | Dashboard base URL. Default `http://127.0.0.1:9119`; trailing slashes are stripped |
| `HERMES_TOKEN` | Session token; skips scraping the token from `GET /` |
| `HERMES_USER` | Dashboard username for password login (ticket mode) |
| `HERMES_PASS` | Dashboard password for password login (ticket mode) |

Auth order:

1. `HERMES_TOKEN` set → token mode (`/api/ws?token=…`).
2. `GET /api/status` reports `auth_required=false` → token mode, with the token scraped from
   `__HERMES_SESSION_TOKEN__="…"` in `GET /` (loopback).
3. Otherwise ticket mode: `GET /api/auth/providers` (saved as `providers.json`), optional
   `POST /auth/password-login` with `{provider: "basic", username, password}` when `HERMES_USER`
   is set (cookies kept), then `POST /api/auth/ws-ticket` → `/api/ws?ticket=…`.

Flags:

| Flag | Effect |
| --- | --- |
| (none) | Default capture into `fixtures/`: status, gateway ready, profiles list, session list, one created session, one recorded prompt turn (`Reply with the single word pong.`), and session resume. Ticket mode also writes `providers.json` |
| `--plan2` | Plan 2 capture into `fixtures/plan2/` (36 files). Performs live mutations on the target dashboard: creates a session and a project, submits queued/busy prompts (including a long-essay prompt), reacts, attaches/detaches an image, runs slash/steer/redirect/compress, renames, and HTTP pin/archive/restore/rename/unpin/delete |
| `--reapply` | No network. Re-redacts the existing `.json`/`.jsonl` files in `fixtures/plan2/` in place. If both flags are given, `--reapply` wins |

Redaction runs before anything is written, and error messages print only a redacted 300-character
body snippet:

- Any value whose key contains `ticket`, `cookie`, `token`, `secret`, `password`, or `key`
  (case-insensitive) becomes `REDACTED`, recursively; the keys `install_id`, `hermes_home`,
  `config_path`, `env_path`, and `system_prompt` are redacted as well.
- The literal token, ticket, password, and cookie-pair values are scrubbed wherever they appear.
- Absolute `/home/<name>` paths become `/home/USER`.
- In `--plan2` mode, foreign sessions and projects (anything other than the session/project the
  capture itself created) additionally have identifying fields (`title`, `preview`, `text`,
  `name`, `path`, `cwd`, `folder`, `root`, `label`, and similar) redacted.

Safety: both capture modes create a live session on the target dashboard, and `--plan2` mutates
and deletes sessions and a project. Point them only at a throwaway dashboard. Redaction is
key-based and best-effort, so always review the full fixture diff before committing, and prefer
`--reapply` when you only need to re-scrub already-captured files.

### `tools/conduit-pair`

Prints a `conduit://connect?…` pairing link as a QR code for scanning into the app.

```sh
tools/conduit-pair [--url URL] [--user NAME]
```

| Flag | Effect |
| --- | --- |
| `--url URL` | Dashboard URL embedded in the link. Default is a hardcoded personal tailnet URL (`tools/conduit-pair:4`) |
| `--user NAME` | Username embedded in the link. Default is a hardcoded personal username (`tools/conduit-pair:5`) |
| `-h`, `--help` | Print usage to stderr, exit 0. An unknown argument prints usage and exits 2 |

The defaults are the maintainer's own, so `--url` and `--user` are effectively mandatory: always
pass yours. Password handling: if `CONDUIT_PAIR_PASSWORD` is set and non-empty it is used;
otherwise the script prompts silently (`read -rs`). Internally the script exports
`CONDUIT_PAIR_URL`, `CONDUIT_PAIR_USER`, and `CONDUIT_PAIR_PASSWORD` for its inline Python, then
exports the built `CONDUIT_PAIR_LINK` (`conduit://connect?url=…&username=…&password=…`, with
empty username/password parts omitted) for the QR renderer. QR rendering tries, in order:
Python 3 with the `qrcode` module installed (ASCII output), then the `qrencode` command
(`qrencode -t ansiutf8`); if neither exists it exits 1 and advises `pip install --user qrcode`.

Security caveats: the link contains your dashboard password in plain text, so the QR code and
any terminal scrollback showing it are secrets. Setting `CONDUIT_PAIR_PASSWORD` in the
environment also exposes it to other processes on the same machine while the script runs;
prefer the silent prompt on a shared machine.

## Localization Pipeline (`tools/l10n/`)

Android UI text is keyed by its English source string. `tools/l10n/l10n.py` copies translations
from the iOS app's String Catalogs into Android resources; nothing is machine translated. The
contributor summary is in [CONTRIBUTING.md](../CONTRIBUTING.md#localization); this section is the
full reference. The three modules are `l10n.py` (the `wrap`/`gen`/`rest` modes), `catalog.py`
(iOS catalog loading/filtering), and `ktlex.py` (the Kotlin string tokenizer), with unit tests in
`tools/l10n/test_l10n.py`.

### `gen`: regenerate resources from the iOS catalogs

```sh
python3 tools/l10n/l10n.py gen --ios <hermes-conduit checkout>
```

`--ios` is required for every mode. `gen` runs `cmd_gen` and then `cmd_report`:

1. Load the iOS catalog (`catalog.py`, below), then merge the hand-written `OVERRIDES` table:
   entries present in the catalog get their zh-Hans/zh-Hant values replaced; Android-only
   entries (no iOS key) are synthesized from the English pattern plus the `OVERRIDES`
   translations.
2. Scan every `.kt` file under `app/src/main/java/app/conduit/android/`. A pattern is *used*
   when a string literal's pattern (`pattern_of`, below) is in the catalog, or when an explicit
   `tr()`/`trf()` literal pattern (`tr_patterns`, which joins `+` concatenations and trusts
   explicit calls even for fragments/newlines a bare literal would fail) is in the catalog.
3. Name each used pattern `l_` + the first 12 hex characters of its SHA-1 (`res_name`); a
   collision aborts generation. This must stay byte-identical with the runtime's
   `AppStrings.resourceName` (a unit test pins `tr("Pinned")` → `l_f9312169efb2`).
4. Write `values/l10n_strings.xml` (English defaults; plural patterns become one
   `name_<category>` entry per English plural form, with the English `other` form as fallback)
   and one `l10n_strings.xml` per shipped folder (`values-de`, `values-es`, `values-fr`,
   `values-in`, `values-it`, `values-ja`, `values-ko`, `values-pl`, `values-pt-rBR`,
   `values-ru`, `values-tr`, `values-b+zh+Hans`, `values-b+zh+Hant`), marked
   `formatted="false"` and "Do not edit by hand". iOS specifiers (`%@`, `%lld`, `%ld`, `%d`,
   `%u`, `%lu`, optionally positional) are converted to `%s`/`%N$s`. A translation whose
   placeholder count mismatches the pattern (exact match, or at most the pattern count for
   plurals) is dropped, counted, and printed (first 10) instead of written. Plural categories
   that exist in a locale but not in English still get a default-locale entry (the English
   `other` text) so release lint does not flag them as `ExtraTranslation`.
5. Rewrite `res/xml/locales_config.xml` (`en` plus the 13 language tags, for Android 13+ system
   settings) and `res/raw/keep_l10n.xml` (`tools:keep="@string/l_*"`, so the generated names
   survive resource shrinking).
6. Print `strings:` / `languages:` / `dropped (placeholder mismatch):` counts, then write the
   report **`docs/superpowers/L10N-untranslated.md`** with two sections: strings found in UI
   positions that the iOS catalogs have no entry for (shown in English everywhere), and strings
   that are translated but built once at launch in top-level/class `val` initializers or enum
   entries (`stale_scope` hits in `ui/`), which a language change cannot reach. Review that
   report diff together with the resource diff.

**Keys iOS dropped are kept, not silently dropped** (`preserved_entries`). Because a pattern only
counts as *used* when the iOS catalogs also have it, a key that is still `tr()`'d on the Android
side but was removed or reworded iOS-side used to vanish from every locale file on the next `gen`
— the UI fell back to English and the diff looked like ordinary churn. Such a key now keeps its
existing default and locale entries verbatim, and `gen` prints
`kept (iOS catalog dropped this key): l_… = <English pattern>` plus a `· kept: N` count. A key
whose `tr()` was genuinely removed from the sources is still dropped — that is dead cleanup, not
drift. Delete the Android string, or restore the iOS key, to retire a kept entry.

Adding a language means keeping four lists in sync: `catalog.py` `LANGS`, `l10n.py` `FOLDER`
(and the `tags` list in `cmd_gen`), and `check_repo.py` `LOCALE_FOLDERS`.

### `catalog.py` filtering rules

`catalog.load(ios)` reads every `Conduit/**/*.xcstrings` recursively, skipping files whose path
contains `InfoPlist` or `AppShortcuts`. Per key it keeps a language only when the localization
is a plain `stringUnit`, or a `variations` value that is exactly `{plural}` with every category
a `stringUnit` and an `other` form present. It then applies:

- **All-13-languages gate:** unless translations were collected for all 13 languages
  (`de`, `es`, `fr`, `id`, `it`, `ja`, `ko`, `pl`, `pt-BR`, `ru`, `tr`, `zh-Hans`, `zh-Hant`),
  the whole key is skipped (this drops device variations and anything iOS has not fully
  translated). English is added from the `en` `stringUnit`, the English plural forms, or the
  key itself.
- **`%`-format skips:** a key containing a `%` specifier outside the allowlist
  (`@`, `lld`, `ld`, `d`, `u`, `lu`, `%%`, optionally positional like `%1$@`) is skipped
  entirely (for example `%f`); a multi-placeholder plural entry is also skipped.
- **Placeholder normalization:** keys are normalized by rewriting every iOS specifier to `%s`
  (`norm`), so Android patterns match iOS keys; the first catalog entry for a normalized key
  wins.

### `ktlex.py` tokenizer

`ktlex.lex(src)` returns every top-level Kotlin string literal as a `Lit` (start/end offsets
plus decoded `('t', text)` and template `('e', expression)` parts; `has_tpl` marks templates).
It decodes `\n`, `\t`, `\r`, `\b`, `\"`, `\'`, `\\`, `\$`, and `\uXXXX` (an unknown escape drops
the literal), handles `$name` and `${…}` templates with nested braces, nested strings, and char
literals, and skips `//` comments, nested `/* … */` comments, char literals, and triple-quoted
raw strings entirely (so UI text inside a raw string is invisible to `gen`/`wrap`). Unit tests
(`KtLexTest`, plus `CatalogTest` and `L10nHelpersTest` for `norm`, `res_name`, `pattern_of`,
`tr_patterns`, `kstr`, and `stale_scope`) run with
`python3 -m unittest discover -s tools/l10n -p "test_*.py" -v`, via `check.sh --repo` locally
and the CI `repo-checks` job.

`pattern_of` turns a literal into a catalog pattern (`"Next run $time"` → `Next run %s`) and
rejects non-display text: literals containing a `%` other than `%s`, a bare `%s` or a string with no
letter, identifier-like text (`[a-z0-9_.-/]+`, such as `chat_session_id`), and text with
leading/trailing whitespace or a newline.

### `wrap` and `rest` one-off codemods

```sh
python3 tools/l10n/l10n.py wrap --ios <hermes-conduit checkout>
python3 tools/l10n/l10n.py rest --ios <hermes-conduit checkout>
```

These are historical one-off codemods that already ran; do not re-run them blindly.

- **`wrap`** walks `ui/` only (skipping `AppLanguageController.kt` and
  `AppearanceSettingsScreen.kt`) and rewrites bare literals whose pattern is in the catalog into
  `tr()`/`trf()` calls, adding the `data.tr` import where needed. It skips literals already
  wrapped, literals in non-display contexts (logging, headers, `getString`/`putString`/
  `putExtra`, `testTag`, `split`/`Regex`/`replace`, `Uri.parse`, formatters, exception
  constructors, `id`/`key`/`route`/`path`/`url`-style assignments, annotations, `const val`),
  literals in comparisons (`==`, `!=`, `when` branches, `.equals`, `to`, `in`), and literals in
  launch-time initializers (`stale_scope`: top-level/class-member `val`s and enum entries),
  skipping and reporting each category.
- **`rest`** walks `ui`, `calls`, `voice`, `push`, `data`, `proto`, and `net` (skipping
  `AppLanguageController.kt`, `AppearanceSettingsScreen.kt`, `AppStrings.kt`,
  `AppLanguage.kt`, `ProfileSettings.kt`, and `Parse.kt`), applying `wrap` plus two structural
  fixes: `fix_consts` turns a matching `const val`/`val` string into a `val … get() = tr(…)`
  getter, and `fix_enums` renames matching enum `String` constructor properties to private
  `…En` fields with a `tr(…En)` getter.

Hazards: a wrapped string that is also compared or stored as an id (routes, preference keys,
wire values, persisted state) will break, because the call-site text changes with the language;
initializers and enums are built once at class load, so wrapping there freezes the launch
language (the report lists these); and the `const`/`enum` rewrites change initialization timing
and shape. If you ever run them again, read the full diff file by file and run
`./tools/check.sh --android` plus `./tools/check.sh --repo` before committing.

### Partial translation is by design

The English text is the key: a `tr()`/`trf()` lookup with no match shows the English text.
`gen` writes a locale entry only when the iOS catalogs (or the zh `OVERRIDES` table) provide
one, so untranslated keys are simply absent from that locale file and Android falls back to the
English default at runtime. Lint tolerates this on purpose (`MissingTranslation` is disabled,
above), and `check_repo.py` enforces placeholder parity only for keys that are present. The
`OVERRIDES` table translates Android-only wording into zh-Hans/zh-Hant only (the maintainer's
languages) until iOS has a translation to copy; every other language keeps English, so do not add
translations of your own there. The current gaps are listed in
`docs/superpowers/L10N-untranslated.md`; refresh it with `gen` whenever wrapped text changes.
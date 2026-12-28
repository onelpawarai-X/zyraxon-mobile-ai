# ZYRAXON — agent notes

**Repository map:** `STRUCTURE.md` is the full structural profile — every
directory, package, asset group and the payload layout, with file counts. Read
it to find where something lives; read this file for the rules and decisions.

## Architecture (read this first)

The APK is a **native Jetpack Compose** app. The runtime path is:

`Compose UI → ZyraxonViewModel → ZyraxonAiEngine.streamAiResponse()`

- `app/src/main/java/ai/zyraxon/assistant/ai/ZyraxonAiEngine.kt` — the engine (prompt building, streaming, agentic loop, failover, judge).
- `ai/ToolRegistry.kt` — the native tool set for the APK (`defs` list + `execute()` dispatch).
- `ai/OpenAiSse.kt` — SSE streaming; parses `delta.content` **and** reasoning deltas (`reasoning_content` / `reasoning` / `thinking`) into `StreamedTurn.reasoning`.
- `ai/ProviderCatalog.kt` — provider endpoints. `zyraxon` = built-in proprietary endpoint (`zyraxonaix.lovable.app`) — **keep it, do not delete**; it will be enabled later. `speedRank` orders providers fastest-first (Groq 1, Gemini 2, …).
- `update/Updater.kt` — in-app update (GitHub releases → PackageInstaller). `installPackage(apk, appPackageName)` installs **any** APK; the name is passed only for a self-update.
- `viewer/DocViewer.kt` + `viewer/PdfPages.kt` — render Word, Excel, PowerPoint, PDF, pictures, Markdown, CSV and code as a page the Preview's WebView can draw. `tools/PreviewBridge.kt` holds `openFile()`, which turns a file into that page and brings the Preview tab forward.
- The agent's `open_file` tool hands a file to the phone's own viewer through a `FileProvider` link (`in="app"`, the default) or shows it in the Preview (`in="preview"`). `ToolRegistry.resolve()` returns the path the agent asked for — an absolute path outside the workspace is **not** rewritten; the phone's own permissions decide and a refusal is reported as it is.
- `shell/SystemShell.kt` — Shizuku system shell (uid 2000 / root). `shell/ShizukuBundle.kt` — installs the bundled Shizuku app.

**Links must point somewhere real.** The project's site is `https://zyraxonaix.lovable.app`
and support is the issue tracker at `https://github.com/onelpawarai-X/zyraxon-mobile-ai/issues`.
A release once shipped `https://zyraxon.dev` in the ZYRAXON OS banner and `os-release`, and that
domain does not resolve — everyone who followed it reached nothing. Before writing a URL into
a string, a prompt or an asset, check that it resolves; do not invent a domain that reads well.

**The old `app/src/main/assets/js|css/*` web/PWA layer was deleted** (dead weight for the APK). Only `aura/aura.html` is loaded in a WebView. Do not recreate the JS layer; port anything needed to Kotlin.

## System prompts — three mode files
Runtime prompts do **not** ship in the app. They live in the website repository under `mobile-bolt/src/` as exactly eight files: `mode-agent.txt`, `mode-build.txt` and `character-{lover,boyfriend,friend,assistant,cyber,philosopher}.txt`. The app fetches the sealed bundle from `https://zyraxonaix.lovable.app/mobile-bolt/manifest.json` on first open (`sealed/PromptStore.kt`), decrypts it, and keeps it under `filesDir/prompts/`. Agent, Build, the on-device model, the cloud agent, live voice and phone-call screening all read one of the two mode contracts — there is no separate cloud, offline or live prompt. Seal with `python3 mobile-bolt/seal.py` in the website repo. Tool access is gated in code per mode (`ToolRegistry.allowed/schemas(mode)`), never by prompt text alone.

## System prompt (legacy md) — kept for tests

**All prompt text lives on the website:** `mobile-bolt/src/` in the website repo, as the eight files above. Nothing prompt-shaped belongs in this repo.

- It holds BOTH the text contract and the live speech-to-speech contract, separated by the marker:
  `<!-- ==================== LIVE VOICE ==================== -->`
- `ZyraxonAiEngine.bundledContract` reads the whole file; `liveVoiceContract` slices from the marker to the end.
- The old `zyraxon-live-voice-prompt.md` was deleted on purpose — do not recreate it.

**Do not inject tool names into the prompt.** Tools are sent as real OpenAI tool schemas every turn (`ToolRegistry.schemas()` + MCP tools). The prompt says in prose that the tools exist, that a terminal exists, and that `setup_shizuku` is the way to system access.

## Shizuku (system access)

- The official Shizuku release is **bundled inside the APK** at `app/src/main/assets/shizuku/shizuku-13.6.0.apk` (Apache-2.0, so shipping it is allowed) plus `LICENSE-APACHE-2.0.txt`.
- `shell/ShizukuBundle.kt` copies it to the cache and installs it as a **separate app** via `Updater.installPackage(apk)` (no `appPackageName` for a fresh install).
- UI lives in the **Updates** section (`Sheets.kt → UpdatePane → ShizukuCard`), not in Permissions.
- Agent tool `setup_shizuku(action: status|install|open|request)`. Android reserves two taps for the user: the Install confirm and Shizuku's Allow. Never claim the app can do those.

## In-app update behaviour

`checkForUpdates()` **stages** the APK in the background the moment a newer release is found (`Updater.stage`, stored under `filesDir/updates/`, not cache). The user only taps Install. `file_paths.xml` exposes `files-path updates/` for the installer.

**The updater picks the APK by the phone's own CPU list.** `Updater.pickApk(assets, abis)`
matches `-arm64.apk` against `arm64-v8a` and `-arm32.apk` against `armeabi-v7a`/`armeabi`,
falls back to `-universal.apk` for a family the release does not carry, and only then to the
first APK, so a single-APK release still updates.

This is not a nicety. GitHub returns release assets in **name order**, so `-arm32` arrives
before `-arm64`; taking the first APK — which the code did until 6.24.6 — handed a 64-bit
phone the 32-bit build, which installs and then runs as the wrong architecture. Do not
"simplify" this back to `assets.first { it.name.endsWith(".apk") }`.

`check()` passes `Build.SUPPORTED_ABIS`; `parseLatest(json)` with no `abis` keeps the
first-APK behaviour, which is what the unit tests and a single-APK release want.

## Build

Toolchain: JDK 21 (`/usr/lib/jvm/java-21-openjdk-amd64`), Gradle 9.3.1 (`/opt/gradle-9.3.1`), Android SDK (`/opt/android-sdk`, platform 36 + build-tools 36.0.0), `local.properties` with `sdk.dir=/opt/android-sdk`.

The container has been reset before and can be again — if `gradle`/`java`/`/opt/android-sdk` are missing, reinstall:

```
sudo apt-get install -y openjdk-21-jdk-headless unzip
curl -sSL -o /tmp/g.zip https://services.gradle.org/distributions/gradle-9.3.1-bin.zip && sudo unzip -q -o /tmp/g.zip -d /opt
sudo mkdir -p /opt/android-sdk/cmdline-tools && curl -sSL -o /tmp/c.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
sudo unzip -q -o /tmp/c.zip -d /opt/android-sdk/cmdline-tools && sudo mv /opt/android-sdk/cmdline-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest
yes | sudo -E /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --licenses
sudo -E /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"
sudo chown -R "$USER" /opt/android-sdk
```

Run: `gradle :app:testDebugUnitTest` (412 tests) and `gradle :app:assembleDebug`.

## Release

GitHub Actions `.github/workflows/release.yml` ("Build & Release APK") builds the
signed release on a `v*` tag push (or manual dispatch) and attaches **three** APKs:

| Asset | For |
| --- | --- |
| `ZYRAXON-vX.Y.Z-arm64.apk` | 64-bit phones (`arm64-v8a`), ~229 MB |
| `ZYRAXON-vX.Y.Z-arm32.apk` | 32-bit phones (`armeabi-v7a`), ~210 MB |
| `ZYRAXON-vX.Y.Z-universal.apk` | either arm phone — both families in one file, ~406 MB |

Plus a `SHA256SUMS` asset covering all three. Bump `versionCode`/`versionName` in
`app/build.gradle.kts`, commit, push `main`, push the tag. The release is created
with a default title/body — edit it afterwards with `gh release edit` for a
proper title and notes.

### Three APKs: two per-family, one universal

The ZYRAXON OS payload is a whole operating system: **165–183 MB per architecture**.
Two per-family APKs keep a phone from carrying a second system it could never
start, and they download faster. The universal APK carries both arm families so
a user who cannot name their phone's family still gets a working file.

The choice is made at build time with `-PzyraxonAbi=arm64`, `-PzyraxonAbi=arm32`
or `-PzyraxonAbi=universal`. It drives two things, and they must stay in step:

1. `ndk { abiFilters }` — which native libraries are packed.
2. The `sourceSets` block — which payload folder is added as an asset directory.

Each payload lives in its own source set, and only the matching one is added:

```
app/src/payload64/assets/system/aarch64   <- -PzyraxonAbi=arm64
app/src/payload32/assets/system/arm       <- -PzyraxonAbi=arm32
app/src/payloadx64/assets/system/x86_64   <- local builds only, never a phone
```

`-PzyraxonAbi=universal` adds both arm payloads and both arm `abiFilters`, and
nothing else — the x86 libraries and the x86_64 payload stay out, because no
phone runs them.

With no `-PzyraxonAbi`, every payload is added and the build is universal
(~599 MB) — that is what a plain `assembleDebug` and the unit tests get, so
nothing about local development changed. The paths are relative to the `:app`
module, so the source sets must sit under `app/src/`, not at the repo root.

A third payload for `i686` is **not** vendored, so a 32-bit x86 device finds no
payload and the terminal reports that rather than failing obscurely.

`scripts/verify-apk-abi.sh <apk> <arm64|arm32|universal>` reads an APK's own
member list and fails if the CPU family or the ZYRAXON OS payload inside does not
match the variant it claims. Both `release.yml` and `TEST-CI.yml` run it on every
variant they build, so a wrong `abiFilters` case or a wrong payload source set
fails the build instead of the phone. `TEST-CI.yml` builds and checks all three
variants as debug APKs, so a release mistake is caught before a tag is pushed.

**The `-arm64` / `-arm32` / `-universal` suffix is a contract, not a label.** The
updater reads it to choose the file for a phone (see *In-app update behaviour*),
so renaming a variant, or publishing one without its family in the name, silently
sends phones the wrong build. `release.yml` writes the names, `verify-apk-abi.sh`
checks what each one carries, and `Updater.pickApk` matches on them — change one
and you must change all three.

## UI strings and translation

- UI text is the **Bengali source string as the key**. `t("...")` looks the key up in
  `assets/i18n/<code>.json`; `bn.json` is the identity map.
- After adding or rewording any `t("...")` literal, run `python3 tools/translate_missing.py`.
  It unions the Kotlin literals with `tools/runtime_keys.json`, fills only the gaps, and
  is cheap to re-run. Two passes are often needed: the endpoint returns the source text
  under load, and a value equal to its Bengali key counts as missing, so the second run
  repairs it.
- **`assets/i18n/languages.json` is the language picker's own file, not a stray table.**
  Deleting it makes `LocalizationTest` fail on "the picker lists every language". It must
  list exactly the codes that have a table.
- `LocalizationTest` enforces the contract: every non-`as` language must differ from the
  Bengali source for every Bengali key. Check before pushing:
  `python3 -c "import json,glob,re;b=re.compile('[\u0980-\u09FF]');print([f for f in glob.glob('app/src/main/assets/i18n/*.json') if (lambda d:[k for k,v in d.items() if b.search(k) and v==k])(json.load(open(f,encoding='utf-8')))])"`

## Buttons carry icons

Every button that has a label draws an icon beside it, through `AppIcon(AppIcons.x, …)`
rather than raw `Icon(...)`, so an unknown key renders nothing instead of crashing.
`AppIcons.kt` holds the registry (`val x = Icons.Rounded.X` plus a `put(x, "key", "emoji")`).
Add the key in both places, or the emoji fallback path and the vector path disagree.

## Decisions locked by the user

- Native Compose only. No WebView JS app.
- Language: the user speaks Bangla; replies in the user's language, never English unless the user writes English. Code/identifiers/comments stay English.
- `zyraxonaix.lovable.app` stays (built-in proprietary, to be enabled later).
- MCP tools keep auto-injecting as schemas; the model inspects them itself with `mcp_list`.
- **No animation may ever be cut or removed.** Performance work must not delete motion; only the boot intro duration and unit-test-only guards may change. The one
  deliberate exception is the **background scene**, removed on the user's own
  instruction when the matte-grain material replaced it (see *The material*
  below). That was a change of design, not a performance cut, and it did not
  touch any UI motion — the aura, the cursor, the tool spinner, the section
  fades and the lock screens all still animate.

## The material — matte micro-grain and glass (v6.25.14)

The user rejected the soft "cotton" look (translucent clouds of colour, raised
pillow buttons, fire and stars). Do not bring it back.

- `ui/theme/Grain.kt` is the whole background: **one flat colour plus a tile of
  single-pixel noise**, drawn at device-pixel scale and repeated. Every pixel of
  the tile is independent, which is what makes the repeat seamless — there is no
  low-frequency structure for the eye to line up. `MatteBackground()` paints it.
- `GrainPaint` holds two noise tiles (a dark speck and a light speck) and the
  alpha each is drawn at, chosen per look in `GRANULAR`. The strength is
  deliberately low: the texture is felt, not seen, and must never fight text.
- `ui/theme/GlassPane.kt` is the only pane recipe: translucent `fill`, the grain
  at half strength (`drawBehind`), a one-pixel `Glass.border` hairline and the
  neutral `Glass.shadow`. `glassPane()` for controls, `glassPanel()` for large
  panes. **No gradient is used for any surface** — a gradient reads as a light
  source, which is exactly the thing the material forbids.
- The horror look is a deep blood-black matte, not a scene: no veins, vignette,
  scan sweep, dripping blood, glowing title or pulsing frame. `SheetGrain()` is
  what a sheet or the terminal puts behind its content.
- The chat bubbles were hard-coded blood red in every theme (light mode
  included). They now use the theme: tinted glass for the user, neutral glass for
  the reply.
- Deleted on purpose: `SoftBackdrop.kt`, `FireSmokeFx.kt` and the `AnimatedBackground`
  scene (only `MatrixRainBackground` is left, for the terminal). `BgAnimationMode`
  and `customBgUrl` still exist in the view model and prefs so old installs keep
  loading, but nothing paints them and their controls were removed from Settings.
  Do not re-add a "shader mode" picker that does nothing.

## Build & verify (works without GitHub Actions)

Toolchain used in this container:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH=$JAVA_HOME/bin:/opt/gradle/gradle-9.3.1/bin:$PATH
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
base64 -d debug.keystore.base64 > debug.keystore   # debug build needs it
gradle :app:testDebugUnitTest :app:assembleDebug -x lintVitalRelease -x lintVitalAnalyzeRelease
```

`gradlew` is NOT in the repo; `gradle` 9.3.1 + AGP 9.1.1 + JDK 21 are required.
Run long builds with `nohup ... &` and poll the log: a foreground command is
capped below the 1200 s idle-cleanup window.

The debug APK is ~480 MB because every ABI's ZYRAXON OS payload is bundled. Build a
per-ABI APK with `-PzyraxonAbi=arm64` or `-PzyraxonAbi=arm32` to get the size a
real phone downloads. That is why the release workflow needs `timeout-minutes: 90`.

## ZYRAXON OS / proot (why it works on targetSdk 28)

`compileSdk` is 36 (the app compiles and links against the newest APIs) but
`targetSdk` is deliberately **28**. This is not an oversight and must not be
raised casually: Android 10+ blocks `execve` of files in the app's data dir, and
the guest system executes binaries from there. `targetSdk 28` keeps the legacy
behaviour that permits it. Raising
`targetSdk` to 29+ would break `execve` inside app storage and take the whole
ZYRAXON OS path down with it. If the target ever has to move, the payload has to move
to `jniLibs` (as proot already does) or be reworked first.

Android 10+ blocks `execve` of files in the app's data dir. proot and its
loader therefore ship as `jniLibs` (`libproot.so`, `libproot-loader.so`), which
Android does allow executing. proot never execs the guest anyway: it `mmap`s the
binary and branches to its entry point (`src/loader/loader.c`), so the block
never applies. The whole system runs as the app's own uid, inside and out: no
`-0`, no `--change-id`, exactly like a container in proot-distro.
That is also what lets the guest's `pkg`/`apt` run at all, since they refuse
uid 0.

The proot argv follows proot-distro's defaults, which are the reference for
"does this work on a phone":

- `--kill-on-exit` reaps the traced tree, so a finished command cannot leave
  children behind holding the pipes open.
- `--link2symlink` emulates hard links. `dpkg` unpacks control files as hard
  links, so without it an install fails partway and corrupts the package db.
- `-L` corrects the size `lstat` reports for a symlink, which `dpkg` reads.
- `--sysvipc` is proot-distro's non-minimal default.

Commands run with **no timeout** (`timeoutMs = 0` in `ShellRuntime.awaitProcess`
means "wait forever"). An interactive session has none either; a bound cut
`apt upgrade` off mid-transaction. Because there is no timeout, Ctrl-C must
work: while a command runs it stops it, otherwise it clears the line. The live
process handle (`ShellRuntime.LiveProcess`) carries both the input pipe and the
stop, so a prompt can be answered by typing into the running command.

- `LD_LIBRARY_PATH` must NOT contain the native library dir: Android's `libc.so`
  lives there and a guest binary that loads it dies immediately. proot finds its
  own libs through its `$ORIGIN` runpath.
- The guest prefix shown to the user is `/usr`; the payload's real build path
  (`/data/data/ai.zyraxon/files/usr`) is bound too, because the binaries embed it.
- Symlinks are created with `android.system.Os.symlink` (kernel direct), not
  `java.nio.file.Files` (API 26+; minSdk is 21). Absolute targets on the build
  path are rewritten to `/usr`. The busybox `ln` is only a fallback.
- **Unpacking a `.deb` must never use `copyRecursively`.** It follows a symlink
  and copies what it points at, and it stops the whole copy at the first link
  whose target is not written yet. Both silently drop the SONAME links the
  loader needs — `libreadline.so.8.3` asks for `libncursesw.so.6` while the
  archive holds only `libncursesw.so.6.5` — and the guest then fails at
  `bash` with `CANNOT LINK EXECUTABLE ... Library "libncursesw.so.6" not found`.
  `mergeTree` recreates links with `Os.symlink` and classifies entries by
  `Os.lstat` `st_mode`, so a dangling link is still a link.
- A guest installed by an older build is repaired once, before the first
  command: `ensureBranding` rebuilds the links from the manifest inside the APK
  (not from the guest's copy) and, if a library target is missing, rebuilds the
  tree from the payload. The `.zyraxon-configured-vN` marker is bumped whenever
  that repair has to run again.
- The system is unpacked in the background on first launch; there is no install
  step for the user. Nothing needs Shizuku to run the Terminal.

## Terminal fonts

`FontFamily.Monospace` has no Bengali glyphs, so Bengali rendered as garbage.
The Terminal uses JetBrains Mono followed by Noto Sans Bengali in one
`FontFamily`; Compose falls through per glyph, keeping code monospaced while
shaping Bengali correctly.

## The payload's branding

The bundled ZYRAXON OS payload reads as ZYRAXON everywhere a user can look: paths,
RUNPATHs, `dpkg` metadata, mirror URLs, shell scripts and man pages. A user must
never meet a second name in the Terminal, in `pkg`, in a package listing or in
the filesystem.

Two byte-level rules keep the payload working, and the verifier checks both
before a release:

- **A symbol name is never rewritten.** Names in `.dynstr` are hashed by
  `.gnu.hash`; changing one byte makes the library fail to load. The names in
  `libzyrxon-core_nos_c_tre.so` and `libzyrxon-exec_nos_c_tre.so` are internal
  symbols, no user ever sees them, and they keep their exact bytes.
- **A signing key is never rewritten.** The `.gpg` files under
  `share/zyrxon-keyring/` are binary signatures, not text; changing their bytes
  invalidates them. The keyring file names read ZYRAXON; the key bytes stay.

Everything else — `copyright` files, `licenses/` text, the handle in
`var/lib/dpkg/status` and the mirror hosts — reads ZYRAXON. A legal file also
carries the ZYRAXON copyright header, so the distribution states its own
authorship on top of the component's text.

**The repository address is not compiled in.** The payload no longer ships a
mirror catalogue: `etc/zyrxon/mirrors/*` was inherited from the distribution
this system was forked from and is deleted on install, because a list of hosts
nobody maintains is a list of failures waiting to be picked. What replaces it is
one address, read at runtime from `https://zyraxonaix.lovable.app/pkgs/source.json`
by `PackageRepo`, so the repository can move without a new APK.

Two rules keep `pkg` able to install:

- Nothing is written until `<repo>/zyrxon-main/dists/stable/Release` has actually
  answered. A `sources.list` naming a host that does not answer breaks every
  install, and that is the exact fault this replaced.
- If nothing answers, the guest's own `sources.list` is left alone. Working is
  worth more than tidy.

Until the in-point is live the payloads still carry the fork's own seed line, so
a phone that has never resolved the manifest can still install. That seed is the
last foreign hostname in the product and it exists on purpose:
`scripts/set-package-inpoint.sh <https://host>` replaces it in all three
`bootstrap.zip` files after probing the in-point, and
`scripts/verify-package-sources.sh --repo <https://host>` then asserts no other
host remains. Run both when the worker is deployed — not before, because a
payload pointed at an address that does not answer is worse than the seed.

`ZyraxonOs` binds the guest at `COMPAT_PREFIX` (`/data/data/ai.zyraxon/files/usr`),
which equals the app's own data path, so the payload's absolute paths resolve on
disk. One path covers everything.

## Release process (GitHub Actions)

Two workflows, deliberately separate:

- `TEST-CI.yml` — manual (`workflow_dispatch`). Runs unit tests, builds a
  **debug** APK, uploads it as a run artifact. `permissions: contents: read` and
  no tag trigger, so it can never publish a release. This is the build to hand
  to someone for testing on a phone.
- `release.yml` — triggers on a `v*` tag (or by hand). Builds the signed release
  APK and publishes it to the release for that tag.

To ship a version, write the release notes into the tag itself:

```bash
git tag -a vX.Y.Z -F notes.md && git push origin vX.Y.Z
```

The workflow reads that annotation and uses it as the release note.

(`gh release create --notes-from-tag` cannot be combined with `--repo`, which
the workflow needs, so the annotation is read with `git tag -l --format='%(contents)'`
and passed as `--notes-file` instead.)

If a release already exists with the wrong body, patch it:

```bash
python3 - <<'PY'
import json,urllib.request,os
req=urllib.request.Request(
 "https://api.github.com/repos/onelpawarai-X/zyraxon-mobile-ai/releases/<id>",
 data=json.dumps({"body":open('notes.md').read(),"name":"ZYRAXON vX.Y.Z — ..."}).encode(),
 headers={"Authorization":f"Bearer {os.environ['GH_TOKEN']}",
          "Accept":"application/vnd.github+json","Content-Type":"application/json"},
 method="PATCH")
print(json.load(urllib.request.urlopen(req))['html_url'])
PY
```

Bump `versionCode` for every shipped build or the APK will not install over the
previous one.

### Version numbers — `VERSIONS.md` is the source of truth

`VERSIONS.md` in the repository root is the version ledger: every version, which
is published, which is next, and the full release notes for each. **Read it
before choosing a version.** The next version comes from that file, never from
the working tree and never from memory.

**The number is a serial: last published + one, in its last part.** Published
`6.25.2` means the next release is `6.25.3`, whatever it contains — a one-line
fix or a whole rewrite. Do **not** jump (`6.25.2` → `6.26.0` is wrong) and do
**not** go back to a number that was passed over. Only a change that breaks old
settings or stored data steps the first part (`6.25.4` → `7.0.0`); that is the
only jump there is. A "reserved" row in the ledger is a note, not a version — if
it is passed over it is dropped, not returned to.

`scripts/verify-version.sh` enforces the match and runs in both workflows, so a
version that is not written down fails CI before anything is built. It checks
that:

- `versionName` is a plain `X.Y.Z` with no suffix,
- `VERSIONS.md` carries a table row for it,
- `VERSIONS.md` carries a `## vX.Y.Z` section for it (the release body comes from
  there — see below), and
- the `versionCode` in that section, when stated, matches `build.gradle.kts`.

`versionCode` is one more than the last published `versionCode` and never
decreases; Android compares it, and a code that is not greater will not install
over the build on the phone. `versionName` and `versionCode` always move together.

Do **not** invent versions (that produced a jump from 6.23.2 to 6.23.7), and do
**not** add a suffix such as `-test1` to a release tag. Every release carries the
plain `vX.Y.Z` form. A test build is produced by `TEST-CI.yml`, which publishes no
release at all — the release workflow is the only thing that tags.

**The app version and the native engine version are two different things.** The
app version is `versionName`; the native engine version is the
`ZYRAXON Native Engine vX.Y.Z` label in `Sheets.kt`, and it moves on its own. A
change to the phone's own voice engine bumps that label, not `versionName`; the
app version still steps by the rules above, and `VERSIONS.md` records that the
engine moved with it.

### Release notes come from `VERSIONS.md`

The release body is **not** the tag annotation — that is one line, which is why
every release used to look empty. It is the version's `## vX.Y.Z` section in
`VERSIONS.md`, pulled out by `scripts/release-notes.sh`. Write the real
description there, in English, and the release shows it; write nothing and the
release workflow stops rather than publishing an empty body.

Preview what a release will say before tagging:

```bash
scripts/release-notes.sh 6.25.0
```

The release APKs are ~229 MB (arm64) and ~210 MB (arm32), because each carries
its own ZYRAXON OS payload. Any step that builds an APK needs a generous timeout.

Do not put a token in the git remote URL. Pass it per command:
`git -c credential.helper= push https://x-access-token:$GH_TOKEN@github.com/...`

## Cloud agent → phone tool bridge (verified against the live API)

The cloud conversation API accepts a `client_tools` array on
`POST /api/v1/app-conversations`, using `ClientToolSpec` shape:
`{name, description, parameters}` where `parameters` is a JSON Schema object.
Tools declared there get registered as real tools of the conversation
(`ClientAction_<name>` appears in the agent-server OpenAPI and in the event log).

Verified round trip (Python probe, live endpoint):
1. create conversation with `client_tools` + `sandbox_id` → 200
2. open WS `wss://<host>/sockets/events/<conv_id>` with header
   `X-Session-API-Key: <session_api_key>` (from `GET /app-conversations?ids=<id>`)
3. send a message asking for the client tool
4. receive `ActionEvent` whose `action.kind` is `ClientAction_<name>`
5. the server immediately emits its own stub `ObservationEvent`
   ("Tool call dispatched to client.") and finishes the run
6. to continue, send the real result back as a normal user message and run again

So one turn can end several times; the bridge must not treat a `finished` status
that follows a phone-tool call as the end of the turn.

Two things that wasted time, now known:
- WS handshake can return 403 for a few seconds right after the sandbox starts.
  Retry the connect; it succeeds on its own.
- `sandbox_id` must be passed when reusing a warm sandbox, otherwise a new
  sandbox is provisioned and can hit the daily sandbox limit.

## Cloud continuity — what happens while the phone is away

A cloud turn does not stop when the phone does: the sandbox keeps working. The
phone only sees what its socket delivers, and the socket only lives while the
app does, so continuity is a *persisted* problem, not a transport one.

- The read cursor is the position in a conversation's event log, written down by
  `CloudStore.setCursor` as the read advances and cleared by `unbind` with the
  binding. It is deliberately **not** kept in memory: a relaunch, a killed
  process and a lost network all destroy memory, and the cursor is exactly the
  thing that must survive them.
- `CloudBridge.catchUp(apiKey, chatId)` reads every event after the cursor and
  reports `running` (still working) alongside them. A chat with **no** cursor is
  skipped — its transcript is pulled whole by the history import, and reading it
  here too would show everything twice.
- `CloudBridge.attachTurn` re-attaches the socket and REST tail to a turn already
  in flight. It sends nothing and re-runs nothing: a phone tool the cloud asked
  for while the phone was away is shown as a line, never replayed.
- Triggers are: chat open, `onResume`, and a `registerDefaultNetworkCallback`
  that fires when connectivity returns. The network one is the only way a phone
  that lost signal mid-turn learns the turn is still going.
- `CloudStore.setRunning/runningFor` persists the "working" marker for the same
  reason. Without it a relaunched chat opens looking idle while the cloud works.
  Offline must **not** clear it — no network is not evidence the turn stopped.

Reads are inclusive, so a page opens with the cursor event itself; that one event
is skipped by timestamp, the same way the live REST tail does it.

## Cloud transport — everything goes through the ZYRAXON gateway

The app never talks to an upstream host. `CloudClient.CLOUD` is
`https://zyraxonaix.lovable.app/api/oh/v1`, and the website's gateway forwards
from there. Two upstreams sit behind it and they are not interchangeable:

- the **account API** (`/api/oh/v1/*`) creates, lists, reads, deletes and sends;
- a **per-conversation agent server** (`/api/oh/agent/*`) carries the live
  socket, the interrupt and the confirmation policy.

The agent host is a per-sandbox name that changes on every resume, so the
gateway cannot match it against a fixed upstream: it rewrites the origin of the
`conversation_url` in every account reply to `<gateway>/api/oh/agent` and keeps
the path. The app derives `agentBase` by cutting at `/api/conversations/`, so
rewriting that one field is what redirects every later agent call.

Consequence for callers: **agent calls must carry the account token as well as
the session key** (`Authorization: Bearer <token>` plus `X-Session-API-Key`).
The session key proves the caller may drive the conversation; only the account
token can say *where* that conversation lives. The gateway stores neither.

Do not add an upstream host to the app, its strings, its i18n files or its
prompts. The i18n bundles under `app/src/main/assets/i18n/` key their entries by
the Bengali source string, so changing a user-facing string changes the key in
all 120 files at once.

## Sandbox lifecycle — measured live (a chat must never look dead)

Probed with a throwaway conversation through the gateway, not the user's own:

- The cloud **pauses an idle sandbox on its own**. A send to a paused one answers
  `409 {"detail":"Sandbox is PAUSED. Use POST /api/v1/sandboxes/<id>/resume …"}`.
- Waking it takes **13–26s** (`POST /sandboxes/<id>/resume` → poll
  `GET /app-conversations?ids=<id>` until `sandbox_status == "RUNNING"`).
- The conversation **survives the pause**: same id, same title, whole event log.
  Only the sandbox sleeps, and the `session_api_key` rotates on resume, so the
  socket must re-read the conversation before reconnecting.
- After a wake, send is accepted immediately (200, ~0.4s warm).

Two traps that were live bugs in this app:
- `POST` with no body: OkHttp refuses `method("POST", null)`, and the refusal was
  swallowed by `runCatching`, so `resume()` silently never left the phone. A
  body-less POST now sends `{}`.
- `GET /app-conversations?ids=<id>` can answer with a bare JSON array as well as
  `{"items":[…]}`. Both are normalised in `CloudClient.call`.

The recovery lives in `CloudClient.sendMessage` (a 409 is woken through and
the message is resent) and `ensureRunning` (wake, then wait for RUNNING). The
overlay's 90s heartbeat and `refreshCloud()` keep a bound conversation warm.

## One message starts exactly one conversation — measured live

A message once left **three** conversations on the account. Two separate causes,
both now removed, and both worth not reintroducing:

1. **`startConversation` retried inside itself.** A `repeat(2)` loop restarted the
   whole start when the first attempt failed. The failure it was written for was a
   *reused* sandbox that had since been reclaimed (`"Sandbox not found"`), so the
   retry started a **second** task — a second conversation, a second sandbox — for
   one message. The loop is gone. A start that fails now fails once, with the
   reason, and the caller decides.

2. **A remembered sandbox id was offered for reuse.** `store.takeWarmSandbox()`
   handed over an id from an earlier chat, which may have been reclaimed in the
   meantime. That is precisely the failure above. Only a sandbox the account
   reports as live right now (`findWarmSandbox`) is reused; a cold start always
   works, so a bad reuse is strictly worse than not reusing at all.

Three paths can each start a conversation — `prewarm`, `runTurn`, and the
launch-time sync — so a per-chat lock guards the start, and the first to get
there wins.

**Measured, so the timeouts are chosen rather than guessed.** One start, from
`POST /app-conversations` to a real `app_conversation_id`:

| Stage | Time |
| --- | --- |
| `POST /app-conversations` returns a task id | 0.2 s |
| `WORKING` | 0.3 s |
| `SETTING_UP_SKILLS` (sandbox id assigned ~3 s in) | 3–27 s |
| `READY` with a conversation id | **25–40 s**, varying run to run |

`START_TIMEOUT_MS` and `WAKE_TIMEOUT_MS` are both **180 s**: the common case is
under 30 s, but the service is shared and a busy moment stretches it, so the wait
is set well above the common case rather than at it. A start still working is not
an error.

Verified against the live API: one start → **one** new conversation, twice.

## A cloud chat must show its messages

The history import used to run once, immediately on session load, and that is the
one moment it could not work: the chat is bound to its cloud conversation in a
separate coroutine, so `conversationFor(id)` was still empty, the import returned
at once, and the session was marked loaded. The chat then stayed **empty forever**,
however many times it was opened.

Three things fix it and all three are needed:
- the import is re-tried on every `switchChat`, so the attempt that lands after
  the binding exists is the one that works;
- it is skipped only once it has actually imported something, not merely because
  the row count is above zero — a chat showing a greeting has a row too;
- it is idempotent (`saveMessages` writes with `REPLACE`), so re-running is free.

The sidebar was duplicating for a related reason: the launch-time sync adopted
**every** cloud conversation, including the ones this phone had just started, so
one chat appeared twice. Only conversations with no binding are adopted, and the
binding is written **before** the adoption check so the two never race.

## Phone tools must be published to the cloud with a prefix

The cloud agent already has its own tools called `read_file`, `write_file`,
`edit_file`, `list_dir`, `git`, `terminal_run`, `run_shell`, `grep_files` and
`find_files`. Handing it a client tool with one of those names makes its own server
reject the **whole conversation** with `422` before the first turn starts. Measured
live, twice, with controls:

```
client_tools: [read_file, write_file, git, terminal_run]  → 422 (conversation dies)
client_tools: [zzz_alpha, zzz_beta, zzz_gamma, zzz_delta] → accepted
client_tools: [phone_read_file, phone_write_file, …]      → accepted
client_tools: all 79 phone tools, prefixed                → accepted
```

So every phone tool is published as `phone_<name>` (`CloudBridge.PHONE_PREFIX`,
`publishedName`/`localName`) and the prefix is stripped before the app runs it.
Nothing else uses that prefix, so a collision is impossible rather than unlikely.
MCP tools keep their own `server__tool` names — a server cannot collide with the
agent's built-ins — but are sent in the flat spec shape the cloud wants.

## How the cloud agent sees the phone (measured live)

The cloud conversation API takes **text only**. Probed against the live endpoint:

```
POST /app-conversations/<id>/send-message
  content: [{type:"text",…}, {type:"image_url",…}]
→ 422  "Input should be 'text'"   (loc: body.content.1.type)
```

So "send a picture when the model supports vision" is **not possible for the
cloud**, whatever model it runs — the endpoint rejects an image part outright.
The cloud model also has no eyes by default (measured: `zyraxon/deepseek-v4.1-
flash`), so a screenshot would be a blob it cannot read even if it were accepted.

What works instead, and what is implemented:

- `ai/CloudScreen.kt` turns the accessibility tree into a digest — every element's
  own label with the centre of its bounds, e.g. `- "Send" @(540,1820) [tap]`.
  Android supplies the labels, so Bangla arrives as Bangla with no OCR step, and
  the same coordinates that name a button also tap it.
- `ai/ScreenOcr.kt` (ML Kit, on-device) adds words drawn *inside* a picture, which
  the tree cannot see. It runs only when the frame actually changed.
- The digest is refreshed every 2s (`LIVE_FRAME_INTERVAL_MS`) while a cloud turn
  runs and is attached to the opening message **and every tool result**, so the
  agent acts on the screen as it is now. `CloudBridge.runTurn(screenDigest)`.
- Local providers are routed by `ai/VisionSupport.kt`: a picture for a model that
  can see, text for one that cannot (an image part to a text-only model is a hard
  400 that fails the turn).

## Building: use GitHub Actions, not the local container

The local container lost its JDK/Android SDK/Gradle after a restart and building
the APK there costs ~480 MB of memory, which has caused restarts mid-build. The
supported path is the `TEST-CI` workflow (`workflow_dispatch`):

Unit tests, though, do run locally and are worth running before a push — they
catch a compile error or a broken assertion in ~3 minutes instead of a full CI
round-trip. The toolchain sits under `/workspace/tools` and
`/workspace/gradle-home`, not `/opt`:

```bash
export JAVA_HOME=/workspace/tools/amazon-corretto-21.0.13.0.11-linux-x64
export ANDROID_HOME=/workspace/android-sdk ANDROID_SDK_ROOT=/workspace/android-sdk
export GRADLE_USER_HOME=/workspace/gradle-home
export PATH=$JAVA_HOME/bin:/workspace/tools/gradle-9.3.1/bin:$PATH
cd /workspace/zx3 && gradle --offline :app:testDebugUnitTest
```

Run it in the background and poll the log: the full suite takes about three
minutes, which is longer than a foreground command is allowed to sit.

```bash
curl -s -X POST -H "Authorization: Bearer $GITHUB_TOKEN" \
  -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/onelpawarai-X/zyraxon-mobile-ai/actions/workflows/TEST-CI.yml/dispatches" \
  -d '{"ref":"main","inputs":{"note":"what to test"}}'
```

It runs `:app:testDebugUnitTest` then builds and uploads a debug APK artifact.
The Unit tests step gates everything: a failing test means no APK, so the suite
must be green before a test build is worth dispatching.

Two tests were already broken on `main` before the Apex work and were repaired:
- `ThoughtSignatureTest` read `arguments` without calling `finalizeArgs()`, which
  every production reader calls first — the assertion was wrong, not the code.
- `SettingsPersistenceTest` asserted a round trip for `AppTab.TOOLS`, but TOOLS
  is folded into the chat panel now and never comes back as a tab.
- `MicButtonUiTest` referenced `BottomComposer`, renamed away in v6.21.0. The
  microphone control had been dropped from the app entirely; it is now
  `ComposerMicButton` in `ui/shell/Composer.kt`.

### Never cache setup on a process-wide flag that Robolectric can invalidate

A hang, not a failure, is the trap here: Gradle waits forever and the job is
cancelled only by the 90-minute timeout, with no useful log. The cause in
`ShellRuntime` was a process-wide `ready` flag: Robolectric hands each test class
a fresh data directory, so the applet farm was never rebuilt for the new
`filesDir`, commands fell through to `/system/bin/sh` (absent on the CI host),
every poll returned exit `-1`, and the `wait` tool's `until` loop spun with no end.
Key any such cache on the directory it was built for (`readyDir`), not a bare
boolean. When the Unit tests step hangs, take a thread dump of the Gradle test
worker (`jstack <GradleWorkerMain pid>`) and look at the `SDK <n> Main Thread`
stack — it names the exact test and line still running.

Stale voice/link tests were also cleared in the same pass: the segmenter now
keeps an English loanword inside its Bangla sentence on purpose, a URL is spoken
as a natural phrase, and a chat link tap always fires `ACTION_VIEW`.

## Localisation (assets/i18n)

Every UI string is a Bengali key looked up through `t(...)` /
`Loc.t(...)` (`i18n/Localization.kt`). The tables live in
`app/src/main/assets/i18n/<code>.json`, one per language in
`languages.json`, and Bengali is the identity table.

Pipeline: `tools/localize_ui.py` wraps raw Bengali literals in `t(...)`,
then `tools/translate_missing.py` fills the tables. The two tools must
agree on how a string is tokenised, so both use
`translate_ui.braced_end` / `translate_ui.tokenize`.

Three traps, each of which silently leaves Bengali on screen:

* A Kotlin interpolation can nest braces — `${a.count { it.x }.takeIf { it > 0 } ?: ""}`
  is real code here. Match braces with `braced_end`, never with `\{[^}]*\}`;
  a wrong match rewrites the call into one the compiler rejects.
* A failed translation is stored as the Bengali source. A check that only
  asks whether the key exists sees that as translated, so the failure
  becomes permanent. `translate_missing.py` repairs any entry whose value
  still equals its Bengali key, and scans the whole table rather than just
  the keys the current code looks up.
* The endpoint rewrites or drops positional tokens. `{0}` comes back
  renumbered in several languages and `__0__` loses an underscore in
  others, so the mask is `[[N]]` (`translate_ui.protect`/`restore` accept
  one or two brackets). The product name is masked the same way, because
  the endpoint transliterates it — into Cyrillic, katakana, or the
  trademark `Xerox`; `guard_brand`/`restore_brand` hold it.

Runtime display strings (enum titles, view-model status, `OverlayChatService`)
are looked up with `t(...)` too, but they are not literals in the `ui/`
package, so `localize_ui.py` cannot see them. Keep `tools/runtime_keys.json`
current and re-run `translate_missing.py` after adding one.

Audit after any change: all 60 tables must carry the same key set as
`bn.json`, with no blank value, no `{N}` mismatch, and no value still equal
to its Bengali key except where the word is genuinely the same (Assamese).

`localize_ui.py` only wraps *literals*; a `t("… $var …")` written by hand
still compiles but never matches a table key, because Kotlin evaluates the
`$` before `t()` runs. Grep for it before a build:

```bash
grep -rn 't(".*\$' app/src/main/java --include=*.kt
```

Every hit must become `t("… {0} …", var)`.

## The bundled guide and hub (assets-src/help, assets-src/i18n/hub)

The Documentation screen shows 21 chapters per language from
`assets-src/help/<code>/`, and the Automation hub's own words come from
`assets-src/i18n/hub/<code>.json`. Both are bundled in the APK — nothing is
translated on the phone and nothing is fetched at read time. `HelpText.load`
is a sealed-asset read that falls back to English; `HelpTranslator` and the
`help_i18n` cache directory are gone with the on-phone path.

Every language in `languages.json` ships all 21 chapters and the full hub
table. Six are written by hand — `en`, `bn`, `hi`, `ar`, `es`, `fr` — and the
tools refuse to touch them (`HAND_WRITTEN` in `tools/translate_help.py`).
Arabic is in that set for a second reason: it deliberately uses no `→`, so a
shape check that counts arrows reads a correct file as broken.

Two tools fill the rest, and both protect what must survive a translation:

* `tools/translate_help.py` — a chapter is sent line by line, with the `## `
  and `- ` markers removed first, and every backticked tool name, arrow,
  `{N}` placeholder, URL, number and product name replaced by a `[[N]]`
  marker. After each chapter it checks the line, heading, bullet, backtick
  and arrow counts against the English. A line that fails is retried one
  request per line, and then by translating only the words between markers,
  which is the only method the endpoint cannot mangle.
* `tools/translate_hub.py` — the hub table is keyed by Bengali, so the keys
  are never sent; only the English values are, and only for the keys a
  language still lacks (`--fill`). An existing value is never replaced.

Add a chapter to `HelpIndex.chapters` and it must exist in all 60 help
folders; the shape check in `translate_help.py` reports any that is short.

## Reading a screenshot

`tools/read_screenshot.py` OCRs an image in English and Bengali and prints what
it found. Use it whenever a screenshot is the evidence — a crash dialog, a
settings screen, a chat transcript — instead of guessing from the description.

```bash
python3 tools/read_screenshot.py shot.png              # whole page + bands
python3 tools/read_screenshot.py shot.png --crop 40 300 1040 430
```

It needs `tesseract-ocr` with the `eng` and `ben` language packs and Pillow.

Two things it does that a plain `tesseract shot.png stdout` does not:

* It upscales first. Tesseract wants ~30 px of glyph height; a 1080 px phone
  screenshot carries 12-14 px UI text, so native-size OCR drops exactly the
  small labels that matter.
* It reads the page in overlapping horizontal bands as well as whole. On a chat
  screen the text sits on coloured bubbles whose local contrast is far below the
  page's, so a whole-page pass (psm 3) segments the layout and skips a bubble
  entirely. The band pass (psm 6, per-band autocontrast) recovers those lines.

Beware of one trap when *making* a test image: drawing English text with a
Bengali-only font renders every Latin glyph as a box, and tesseract then reports
`HOU QUOUUU YO UO YOUU` — which looks like an OCR failure and is not one.

## The automation gate (who decides what the agent may do)

* `permission/AutomationPolicy.kt` is the gate, and it is code, not advice. The
  level lives in `zyraxon_automation` prefs and is read on **every** tool call
  inside `ZyraxonViewModel.runTool`, before the tool runs. A prompt cannot widen
  what it allows, and a model that names a gated tool still cannot run it.
* Four levels: `LOCKED` (1, ask before anything that changes the phone),
  `SUPERVISED` (2, the default — ask for system and personal), `BALANCED` (3, ask
  only for system), `AUTOMATIC` (4, never ask). Tools are classified into three
  sets: `SAFE_TOOLS` (read-only and workspace-local — no level ever asks, because
  a level that asked here would teach the user to tap through without reading),
  `PERSONAL_TOOLS` (the user's own data and the phone in front of them) and
  `SYSTEM_TOOLS` (shell, build, publish, delete, lock). **A tool in none of the
  three sets is treated as system-level**, so an MCP tool or a tool added later
  asks rather than slips through.
* `isSystem` must test the three sets **directly**. Routing it through a helper
  that itself calls `isSystem` makes the two recurse until the stack overflows,
  and the failure appears only when a tool is classified — that is, on the first
  real turn, not at compile time.
* When the level says "ask", the turn is **suspended** on a `CompletableDeferred`
  and `pendingApproval` goes non-null. `ToolApprovalCard` renders it and
  `resolveApproval` completes the deferred. Nothing runs behind the card, and a
  refusal returns `{"ok": false, "error": "user-declined"}` to the model so it
  can take another route instead of retrying blindly.
* "On-device only" (`AutomationPolicy.onDeviceOnly`) is checked **first**, before
  the level, because a tool that would send data off the phone is refused
  outright — asking would suggest it could be allowed. `isNetwork` covers the
  named network tools plus any `server__tool` MCP name.
* With no API key at all the engine must not die: `ZyraxonAiEngine` routes the
  turn to the on-device model when there is no key, not only when there is no
  internet, and says so in the status line. A user who closed the key prompt gets
  an answer, and a clear next step when no on-device model is downloaded either.

## The first-run notice and the optional key

* `ui/components/FirstRunNotice.kt` is shown **once**, on the first launch after
  install, and remembered in `zyraxon_first_run` prefs. It carries the warning
  (the agent acts on its own, the user carries the responsibility), points at
  Settings → Automation, and holds a language selector, because a warning in a
  language the reader does not have is worth nothing.
* `ApexKeyPrompt` is **offered, not demanded**: the cross closes it and the app
  runs on the on-device model and the local tools. A dismissal is remembered in
  `key_prompt_dismissed`, so it is shown once and never again. Do not turn this
  back into a blocking gate — that is the regression this change exists to fix.
* `ZyraxonApp`'s `ToolApprovalCard` sits above every panel and below the app
  lock, so a gated tool waits on the user no matter which screen they are on.

## Testing traps

* `JSONArray(listOf("""{"id":"e1"}"""))` stores each element as a **string**,
  not an object, and `optJSONObject(i)` then returns null for every one. A
  fixture written that way answers every page empty, which looks exactly like
  a client that drops events. Parse each event into a `JSONObject` first:
  `JSONArray(events.map { JSONObject(it) })`.
* `MockWebServer` runs its dispatcher on its **own thread**, while the test
  writes the fixture on the test thread. Fields the dispatcher reads must be
  `@Volatile`, or it can answer from the stale default and the failure looks
  like a client bug.
* Answer a request from the **query it carries**, not from a queue popped in
  arrival order. A client that pages makes more than one request, and a queue
  silently pairs an answer with the wrong question — a wrong read then looks
  correct.
* The build logs a failing assertion as `AssertionError at File.kt:line` with
  no values by default. `app/build.gradle.kts` now sets
  `exceptionFormat = FULL`, so a failure prints what it actually saw. Do not
  remove it: without it every diagnosis is a guess.

## Icon traps

* A tool row's icon is an `AppIcons` **registry key**, resolved by the UI through
  `AppIcons.of`. It used to hold an emoji, and when the emoji were stripped from
  the UI the map was emptied along with them: every tool card then drew a blank
  where its icon belongs, and no test caught it because an empty string is a
  valid string. When removing a glyph, put the vector key in its place in the
  same change.
* `toolIcon`'s `else` branch must return a key that exists. `AppIcons.of`
  returns null for an unknown key, so the call site falls back to `build`; a
  key with no icon is a silent blank, not a compile error.

## Chat links and spoken text

* A link in a reply — `[label](url)` or a bare `https://…` / `www.…` — is a real
  link: `inline()` in `ChatBlocks.kt` marks the range with `LinkAnnotation.Url`
  plus a listener that fires `ACTION_VIEW`. That opens the phone's real browser.
  The in-app preview browser is for the pages the agent is *building*; a link the
  agent hands the user is not one of those, so it never goes there.
* `SpeechTextCleaner` drops every backticked span whole rather than unwrapping it.
  Tool names (`run_shell`), model ids (`gpt-4o`) and file names live in backticks,
  and unwrapping them made the speaker read "run shell ok" mid-sentence. Only
  prose is spoken.
* It also drops bare URLs. An engine spells a link out letter by letter, so the
  address is removed from the spoken copy and left in the on-screen text.

## Bangladesh funding route — researched notes (2026-11)

Kept for a later application push. Two distinct doors, not one:

**1. iDEA (Innovation Design and Entrepreneurship Academy) — grants, no equity.**
ICT Division body, E-14/X ICT Tower (14th floor), Agargaon, Dhaka-1207.
Phone 02-55007016 / 02-55007017. contact@idea.gov.bd, admin@idea.gov.bd.
Pre-Seed Startup Grant: up to BDT 10 lakh, non-equity and non-repayable.
Open to Bangladeshi entrepreneurs, teams, innovators or early-stage startups with
ICT-based ideas — a registered company is *not* a stated precondition, which makes
this the more accessible door for us. Process: online application, preliminary
screening, pitching, final selection, agreement, disbursement — 2-3 months.
Needs: NID/passport copy, written idea description, short video pitch, pitch deck,
prototype if available, contact details. Video pitch at most 5 minutes, avi or mp4,
no reading off slides; deck follows their PowerPoint template.
Grant is spent on prototype development, product design, marketing, legal setup,
operations and team building, with periodic progress reports and committee-set KPIs.
Already having taken an iDEA grant makes a second one ineligible.
Apply at apply.idea.gov.bd; SOP at apply.idea.gov.bd/SOP.pdf.

**2. Startup Bangladesh Limited — equity investment, the successor to the iDEA
investment arm.** ICT Tower (Level-14), Plot E-14/X, Agargaon, Dhaka-1207.
Phone +880255006433. info@startupbangladesh.gov.bd; pitches to
investment@startupbangladeshvc.gov.bd. Equity or quasi-equity in seed, early and
growth stage companies *registered in Bangladesh*. Ticket BDT 25 lakh to BDT 5 crore
per round, at most 49 percent stake, exit expected in 5-8 years. Sectors include
core technology/AI/deep tech and enterprise software. Intake is continuous; no reply
within two months means the application missed the current criteria, and a reapply is
invited after four further months. Term-sheet negotiation runs 1-4 months.
Documentation expected: pitch deck with financial projections, plus Trade License,
e-TIN, VAT registration, Certificate of Incorporation, and MoA/AoA.

**3. National Startup and Entrepreneur Platform (startup.ictd.gov.bd)** — ICT Division
launchpad with four stages and a self-check for which stage fits:
01 idea and prototyping (BDT 50,000-1 lakh grant, campus space),
02 MVP, testing and validation (up to BDT 10 lakh, fab lab, coworking),
03 bridging and acceleration (BDT 10-50 lakh, bridge fund, pitch training),
04 fundraising and expansion (BDT 50 lakh-5 crore, investor introductions).
Stage 03 and 04 preconditions name a registered limited company and consistent
month-over-month growth.

Also noted: the Bangladesh Fund of Funds, BDT 400 crore, run by Startup Bangladesh
Limited, routes public capital through professional VC fund managers rather than
directly into individual startups.

Practical read: the iDEA grant is the realistic first step because it does not demand
an incorporated company, and its stated evaluation criteria — innovation, scalability,
team capability, business model, market potential, impact, feasibility — match what
this project already demonstrates. Equity money from Startup Bangladesh can follow
once the company is registered.

## Team and preparation plan — before the iDEA application

The founder's plan: finish exams, enter college, build a five-person team there,
then apply to iDEA together. Recorded here so the groundwork starts now rather
than on application day.

**Five roles, chosen so no two overlap.** iDEA scores team capability as one of
seven criteria; five friends who each "know tech" reads weak, five who each own a
different piece reads strong.

1. Tech lead — Android/Compose, the bridge, the tool system. Can read the code and
   repair it when it breaks.
2. Backend and infrastructure — server side, API keys, MCP servers, model
   orchestration, cost control.
3. Product and design — the agent's experience, the voice, the languages. The
   multilingual reach is a differentiator that lives here.
4. Growth and content — distribution, demos, social. The presenting skill is
   separate from the building skill, and the pitch needs both.
5. Business, finance and legal — company registration, grant paperwork, financial
   projections, pitch deck.

**The founder is 16 now, so the runway is about two years.** Not a waiting
period — the window to build real usage, gather installs and record the agent
working, and to assemble the team at college. NID is issued at 18.

**What to accumulate before turning 18.** The strongest evidence for a grant is not
a polished demo but real usage: real installs, real sessions, real things the agent
did. Screen recordings of the agent genuinely working are worth more than a scripted
video, and iDEA's video-pitch rule ("do not read from the slides") fits real footage
naturally. The pitch deck can be pre-filled now because iDEA publishes the exact
template: Introduction/Company, Problem & Solution, Market Size, Competitive
Advantage, What is your need, Technology Strategy, Business Strategy, Financial
Strategy, Management Team.

**Why the timing lines up.** NID is issued at 18 and iDEA asks for an NID or
passport copy. Below 18 an agreement is void, so forming the team now and signing
later is the correct order, not a delay. A Bangladeshi private limited company needs
at least two shareholders and two directors, which a five-person team satisfies from
the start.

**One page to write on day one.** Who does what, and how much each person owns. It
costs nothing and it is the single thing whose absence breaks young teams from the
inside.

## Hardening a release build (learned the hard way)

Three separate things leak a Kotlin release build, and fixing one does not fix
the others. Check all three after any change to the build config.

1. **Class names.** Handled by `isMinifyEnabled = true` plus a tight
   `proguard-rules.pro`. R8 renames them, so `ZyraxonAiEngine` is gone. A
   blanket `-keep class <big package>.** { *; }` undoes this silently and also
   pins the code paths you are trying to remove. Only keep the names that are
   looked up by string at run time (reflection, `@JavascriptInterface`,
   manifests) and list them explicitly.

2. **Source-file names.** The Compose compiler bakes `<fn> (File.kt:line)`
   strings into the dex and R8 cannot rename them. Two switches, and you need
   both: `includeSourceInformation` covers the markers the Layout Inspector
   reads, while the strings actually found in the dex come from the trace
   markers handed to `ComposerKt.isTraceInProgress`, controlled by
   **`includeTraceMarkers = false`**. The `composeCompiler { }` block does reach
   the compiler through AGP's own wiring, so setting both there is enough — do
   not also pass `-P plugin:...:sourceInformation=false`, the duplicate option
   fails the build.

3. **The prompt and the tool text.** They are plain assets unless encrypted.
   This project keeps them in `assets-src/` and seals them into
   `assets/sealed/` at build time (AES-GCM, PBKDF2 key); the app decrypts in
   memory. A readable `*.txt`/`*.md`/`*.json` under `knowledge/` or `i18n/` in
   a release APK is the leak.

`scripts/verify-hardening.sh <apk>` checks all three and exits non-zero on any
failure. Run it on every release; CI and the release workflow already do. When
you tighten the build, tighten the check in the same commit — the check once
used a hard-coded list of four class names and 28 leaked file names passed it.

## Secrets and the app lock (v6.25.4)

- **Never write a secret with `prefs.edit().putString(...)`.** Provider keys,
  the GitHub token and every MCP token go through
  `security/Secrets.kt`, which seals them with `SecureStore`
  (AES-256-GCM, key in the Android keystore; a per-install key on API 21–22).
  A legacy plaintext value is migrated on first read and the old copy deleted.
- **The lock is one secret plus an optional spoken word.** `AppLockStore` holds
  a pattern *or* a PIN (setting one replaces the other) and an optional
  lock/unlock word that stacks on top. Lock screens live in
  `ui/components/AppLockScreen.kt`; the settings pane is the `"lock"` branch in
  `Sheets.kt`.
- **New UI strings must be added to all 60 tables in `assets-src/i18n/`.**
  `LocalizationTest` fails if any language falls back to the Bengali source
  (Assamese excepted).

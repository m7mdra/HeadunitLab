<img src="app/icons/icon.png" width="96" alt="Headunit Lab icon">

# Headunit Lab

A desktop app and CLI (macOS / Linux / Windows, Kotlin + Compose Multiplatform) for running the Android Auto
**Desktop Head Unit (DHU)** against many adb devices and emulators at the same time, and for driving those head
units: day/night, driving restrictions, vehicle sensors, GPX routes, voice commands, screenshots.
Everything in the app is also available from the **`hlab`** command line, built for scripts and LLM agents.
For people in a terminal, `hlab ui` opens the same functions as [screens](#terminal-interface).

| Dark | Light |
|---|---|
| ![Headunit Lab, dark theme](docs/assets/app-dark.webp) | ![Headunit Lab, light theme](docs/assets/app-light.webp) |

## Features
- Lists every adb device and emulator with its adb state (online / unauthorized / offline / no permissions…)
  and whether the Android Auto **head unit server** is listening on it (checked through `/proc/net/tcp`
  on the device, with `netstat`/`ss` as a fallback).
- **Start**: forwards a host port to the device's head unit server (`adb -s <serial> forward tcp:<host> tcp:5277`),
  launches `desktop-head-unit --adb=<host>` with the device's profile, and brings the DHU window to the front.
- **Many devices at once**: each session gets its own host port. Ports already used by other sessions, by any
  `adb forward`, or by another process are skipped.
- **Reuses existing forwards**: if `adb forward --list` already shows `<serial> tcp:N tcp:5277`, port N is
  reused and left in place on Stop.
- **Per-device profiles with every DHU option**: display (resolution, DPI, frame rate, margins, insets…),
  input (touch / rotary / hybrid, touchpad), windows (instrument cluster, playback status, window position,
  always on top), vehicle (driver position, fuel types, EV connectors) and all `[sensors]`. Each option can be
  left at *Default*. Raw `.ini` text can be added for anything else (e.g. a `[display:cluster]` section), and an
  existing `.ini` can be imported into the profile's fields. See [DHU profiles](#dhu-profiles).
- Preferred host port, device port, argument template and emulator forwarding mode (`adb forward` or
  `adb emu redir`) per profile.
- **Open Android Auto**: shown when the head unit server isn't running. It asks the device's package manager
  (`cmd package resolve-activity`) which Android Auto activity handles the settings intent and starts it with
  `am start -n`, so it keeps working if Google renames activities. Android 10+ has no Android Auto launcher icon,
  so a plain launcher intent isn't enough there. The user then picks ⋮ → *Start head unit server*; the status
  updates on the next poll.
- **Screen mirroring**: if a working [scrcpy](https://github.com/Genymobile/scrcpy) is installed (`brew install scrcpy`),
  each device gets a Mirror button. scrcpy is started with the same adb as the app (`ADB` environment variable),
  and its path and arguments can be changed in Settings. The button only appears when the binary runs `--version` and reports scrcpy.
- **Stop / cleanup**: kills DHU and removes the forwards the app created. This also happens when a device
  disconnects and when the app quits. A start that is still in progress (including the first image build of the
  embedded display) can be cancelled the same way.
- **Session windows**: Start opens a controls window per device, docked to the left of its DHU window, so each
  head unit appears with its controls attached. The DHU window stays fully native (touch, rotary, smooth video).
  Moving or resizing the controls window moves DHU with it (*Keep together*: macOS via System Events, which needs
  the Accessibility permission; Linux via `xdotool`; Windows via `SetWindowPos`). Pairs are placed in free screen
  space around the main window (never on top of it) and cascade when the screen is full. If the main window is in
  the way, it docks to the right edge as a compact device list and returns to its old size and place when the
  last session stops (Settings → "Dock this window…"). Focusing the controls window brings its DHU up right behind it.
  Closing the controls window stops the session (DHU closes too); the card's ↗ button raises the pair.
  Can be turned off in Settings (controls then show as a side panel in the main window).
- **Embedded display (per profile)**: DHU runs in a small Linux container (Docker Desktop, OrbStack, or Docker Engine on Linux) and is shown
  *inside* the session window, next to the controls, over a built-in VNC view: mouse, drag, wheel and keyboard
  go to DHU. Nothing to dock or keep together. The app builds the image itself on first use (a few minutes:
  Debian 12 slim + DHU downloaded from Google) and removes the containers on Stop / quit. Costs about one CPU core
  per head unit (on Apple Silicon DHU runs under Rosetta with software rendering); no audio. Profiles →
  General → Display → *Embedded*. Details in [`docker/dhu/README.md`](docker/dhu/README.md).
- **Device card ⋮ menu**: profile, screen mirroring (scrcpy), rename, auto-start, install APK, logcat, Open
  Android Auto, screenshot. The card itself keeps only status and Start/Stop.
- **Head unit controls** (in the session window, or `hlab`): Day/Night, Drive/Park
  (restrictions, gear, parking brake), head unit keys, speed / gear / fuel / parking brake, voice samples
  (`mic play`), screenshots and a raw DHU console. Commands go to DHU's stdin. If a command needs a sensor that
  the profile doesn't enable, you get a warning instead of silently ignored data.
- **GPX routes**: plays a track in real time (or ×5 / ×20): car `location` + `speed` through DHU every second
  and, on emulators, the phone's own GPS as well (`adb emu geo fix`), so apps reading either source move together.
- **Auto-start**: per device, DHU starts when the device connects and the server is up, and restarts after a crash
  (3 tries in a minute, then it gives up until you start it yourself or reconnect the device). A manual Stop is
  respected until you start it again or reconnect.
- **Start all / Stop all**, **window tiling** (each DHU gets its own position unless the profile sets one) and
  **device names** (aliases, also usable as CLI targets).
- **Wireless debugging**: discover (mDNS), pair with a code and connect (Android 11+), from the Wi-Fi button or `hlab`.
- **Install APKs** by dropping them on a device card (or ⋮ → Install APK…, or `hlab install all app.apk`).
- **Logcat** filtered to Android Auto and your app packages (Settings), in a Logcat tab next to the DHU log.
- **USB (AOA) transport** per profile: `--usb=<serial>`, no head unit server or port forward needed.
- Compact main window (820×560 by default): device list with Start all, Wi-Fi pairing and one ⚙ menu for
  Profiles and Settings. The log pane is optional (Settings → "Show log in this window"); every session window has
  its own DHU / Logcat log.
- Light / dark / system theme (Settings → Appearance).
- **Updates**: once a day the engine asks github.com for the latest release. When there is a newer one, the window says
  so, and `hlab` too after a command in a terminal. The app's Update button or `hlab update` installs it. Nothing is
  downloaded before you ask for it. Turn the check off under Settings → Updates, or with
  `"settings": {"checkForUpdates": false}` in the config file.

## Install
Download from the [latest release](https://github.com/m7mdra/HeadunitLab/releases/latest), or use the script
(macOS / Linux):
```bash
curl -fsSL https://github.com/m7mdra/HeadunitLab/releases/latest/download/install.sh | sh -s -- --gui
```
Or with the GitHub CLI (once: `brew install gh && gh auth login`):
```bash
gh release download -R m7mdra/HeadunitLab -p install.sh -O - | sh -s -- --gui
```
The script downloads with `gh` when you're logged in, else with a `GITHUB_TOKEN` / `GH_TOKEN` if set, else
anonymously.

| Choice | What you get | Files |
|---|---|---|
| `--gui` | The Headunit Lab app (includes the engine). macOS → `/Applications`, Linux → `.deb` via apt. | `.dmg` / `.deb` / `.msi` |
| `--core` | Engine + `hlab` CLI only, no window: for CI machines, servers, SSH. Needs Java 17+. Installed in `~/.local/share/headunit-lab`, `hlab` linked into `~/.local/bin`. | `headunit-lab-core-<version>.zip` |
| `--all` (default) | Both | |

Options: `--version 1.2.0` for a specific release, `--from DIR` to install already-downloaded files. Downloads are
checked against `SHA256SUMS` and refused if it has no entry for them. On Windows, run the `.msi`, or unzip the core and use `bin\hlab.bat`.

### Update
- `hlab update` installs the latest release of `hlab`, and of the app if it is installed. Quit the app first. An engine
  that runs without the app is stopped, and its head units with it. An `hlab` built from source can't update itself.
- On macOS the app updates itself: **Update…** in the notice above the device list downloads the release, then the app
  restarts. If that fails, the old version comes back and the notice names the log.
- On Linux the app's package needs your password: run `hlab update`, or install the new `.deb` if you don't have `hlab`.
  On Windows, run the new `.msi`.

Both install with the release's own `install.sh`, after checking the files against `SHA256SUMS`. Version 1.3.0 and older
can't update themselves: quit the app, run `hlab engine stop`, then run the script above again.

## Requirements
- JDK 17+ (only needed to build).
- Android SDK with **platform-tools** and **Android Auto Desktop Head Unit**
  (Android Studio → SDK Manager → SDK Tools). Paths are auto-detected from `ANDROID_HOME`,
  `ANDROID_SDK_ROOT` or `~/Library/Android/sdk`; you can override them in Settings.
- Android Auto on each device, with developer mode on (Android Auto → tap *Version* 10×).

## Run / package
```bash
./gradlew :app:run
```
```bash
./gradlew :app:packageDmg   # macOS  -> app/build/compose/binaries/main/dmg/
```
```bash
./gradlew :app:packageDistributionForCurrentOS   # dmg / msi / deb for the current OS
```
```bash
./gradlew test
```

Package with a vendor JDK such as Amazon Corretto (`brew install --cask corretto@21`), not Homebrew's `openjdk`
formula, whose runtime can crash once bundled (JetBrains/compose-multiplatform#3107).

## Releases (GitHub Actions)
`.github/workflows/installers.yml` runs the tests, then builds on GitHub's runners with Corretto 21: `.dmg`
(macOS, Apple Silicon), `.msi` (Windows), `.deb` (Linux) and the core `.zip`.
- Every push to `main`: download the files from the run's *Artifacts*. Their version counts on from the latest
  release: 14 commits after 1.2.0 it is 1.2.14.
- **Publish a release** — on GitHub: *Actions → Installers → Run workflow*, enter a version such as `1.3.0`.
  It builds everything, creates tag `v1.3.0` on that commit and publishes the release with all files,
  `SHA256SUMS`, `install.sh` and the notes from `docs/releases/v1.3.0.md` (write that file first; without it,
  GitHub generates notes from the commits). Badly formatted or already-released versions are refused.
  Pushing a tag (`git tag v1.3.0 && git push origin v1.3.0`) does the same.
  The version is passed as `-PappVersion`; `hlab --version` reports it.

## macOS permission for "bring to front"
On macOS the DHU window is focused through AppleScript (System Events). The first time, macOS asks for
permission. If focusing does nothing, allow Headunit Lab (or your terminal when using `./gradlew :app:run`) under
**System Settings → Privacy & Security → Accessibility** and **Automation**.

## DHU arguments template
The default is `--adb={port} -c {config}`. Placeholders: `{port}` (host port), `{config}` (profile `.ini`),
`{serial}`. If the profile has no config, the `-c {config}` part is dropped. Relative config paths resolve
against the DHU folder (e.g. `config/default_720p.ini`).

## `hlab` — command line

`hlab` talks to the running app. If none is running, it starts a **headless engine** in the background
(no window), so it also works on CI machines and over SSH. The GUI and `hlab` always share one state: a session
started from the CLI shows up in the window and the other way round.

```bash
./gradlew :cli:installDist
```
This builds `cli/build/install/hlab/bin/hlab`. Put that folder on your PATH (zsh), then rerun `installDist` after
pulling to update it:
```bash
echo 'export PATH="$HOME/StudioProjects/HeadunitLab/cli/build/install/hlab/bin:$PATH"' >> ~/.zshrc && source ~/.zshrc
```
`hlab` needs Java 17+ (`export JAVA_HOME=$(/usr/libexec/java_home -v 21)` if it can't find one).

```text
hlab ui                             the terminal interface, see below
hlab status                         devices, servers, sessions, routes
hlab start all | stop all           or a TARGET: serial, alias, unique part of the model, "all"
hlab night pixel | hlab day pixel
hlab drive pixel | hlab park pixel   restrictions + gear + parking brake
hlab speed pixel 80                 km/h      hlab gear pixel D      hlab fuel pixel 20 --range 90
hlab location pixel 24.7136 46.6753   negative values work too
hlab key pixel home                 home, back, media, navigation, call, …
hlab mic pixel navhome              DHU voice samples (hlab mic --list)
hlab route pixel trip.gpx -x 5      play a GPX route (--loop, --kmh 50 when no timestamps)
hlab screenshot pixel [file.png]
hlab send pixel "restrict all; speed 15"   any DHU console command
hlab install all app.apk | hlab logcat pixel | hlab logs pixel --logcat -f
hlab discover | hlab pair 192.168.1.23:41235 123456 | hlab connect 192.168.1.23:37145
hlab profiles | hlab assign pixel "Nav test" | hlab alias R58M12ABCDE pixel | hlab autostart pixel on
hlab mirror pixel [--off] | hlab open-aa pixel
hlab engine status | stop | run     hlab rpc help   (raw API)
hlab update [--check]               install the latest release, or only tell if there is one
```

**For LLM agents and scripts:** add `--json` to any command for structured output. Exit code is `1` if anything
failed. Human output uses `[ok]` / `[FAIL]` / `warning:` prefixes. `hlab rpc help` lists every API method.

The engine listens on `127.0.0.1` only, on a random port, with a random token. Both are written to
`control.json` in the app data folder (owner-only permissions). The app can also run without a window:
`open -a "Headunit Lab" --args --headless` (or `./gradlew :app:run --args=--headless`). If the app is opened while a headless engine runs, the app takes over.

### Terminal interface
`hlab ui` shows the devices with their sessions and logs, and has screens for the head unit controls, profiles,
settings and Wi-Fi pairing. It works over SSH too; the head units open on the computer that runs the engine.
Quitting leaves them running. On Windows, an engine that was started over SSH ends with the connection.

The bottom line lists the keys of each screen, every control of a device shows its own, and `?` on the device list
opens a help page. Some to start with:

| Key | |
|---|---|
| `enter` | open the selected device: controls, route, profile, screenshot, mirroring |
| `s` | start or stop its head unit |
| `shift+s`, `shift+x` | start all, stop all |
| `p`, `w`, `o` | profiles, Wi-Fi, settings |
| `tab` | switch between head unit log, logcat and app log |
| `esc`, `q` | back, quit |

The embedded display and the window next to each head unit are only in the app. The terminal needs at least 60 × 16
characters.

## DHU profiles
DHU accepts several `-c` files and later ones override earlier ones. On every Start the app writes the profile's
options to its own data folder (`…/HeadunitLab/generated/<profile>.ini`) and launches:

```
desktop-head-unit --adb=<port> -c <base .ini, optional> -c <generated .ini> [-t]
```

`~/.android/headunit.ini` and the sample files in the SDK's `config/` folder are only ever read, never changed.
The profile editor shows the exact command and the generated `.ini`.

## Shared config (loaded at startup)
Settings, profiles and device assignments are one JSON file. At startup the first match wins:

1. `--config <file>`, e.g. `./gradlew :app:run --args="--config team/headunit-lab.json"`
   or `open -a "Headunit Lab" --args --config ~/team/headunit-lab.json`
2. the `HEADUNIT_LAB_CONFIG` environment variable
3. `headunit-lab.json` in the folder the app is started from
4. the per-user file (below)

Changes made in the app are saved back to that file, so it can be committed and shared with your team.
If the file can't be read (e.g. a typo after editing it by hand), the app says so, starts with defaults and copies
the file to `<name>.bad-<time>` before it saves anything.
Settings → *Configuration file* shows which file is in use, can **Export…** the current setup, and can
**Import profiles…** from another file. Importing only adds: your own profiles, including Default, stay as they are,
and an imported profile with the same id as one of yours is added next to it. Unset options are left out, so the file
stays small.
See [`docs/headunit-lab.example.json`](docs/headunit-lab.example.json).

Formerly *HeadunitManager* / `hum`: the old `headunit-manager.json` file name and `HEADUNIT_MANAGER_CONFIG`
variable still work, and existing data is moved to the new folder on first launch.

## Where data is stored
Per-user default (when no shared config is used); generated DHU `.ini` files go in `generated/` next to it.
- macOS: `~/Library/Application Support/HeadunitLab/state.json`
- Linux: `~/.config/HeadunitLab/state.json`
- Windows: `%APPDATA%\HeadunitLab\state.json`

## Code layout
```
core/  engine, no UI dependencies
  engine/    DeviceManager (devices, sessions, auto-start, routes, mirroring, logcat), DhuCommands,
             PortAllocator, WindowTiler
  control/   localhost control API: ControlServer/Client, EngineRpc (methods), EngineHost (GUI/headless)
  adb/       AdbClient, parsers, LogcatStream, wireless (mDNS/pair/connect)
  dhu/       DhuLauncher (stdin commands), DhuArgs, DhuIni
  route/     GPX parsing, route plan + playback
  update/    latest release on GitHub, daily check
  model/ store/ platform/ mirror/
app/   Compose desktop UI (device list, control panel, profile editor, dialogs); `--headless` mode
cli/   `hlab` (Clikt), a thin client of the control API
tui/   the terminal interface behind `hlab ui` (Mordant for keys and terminal size), also a client of the control API.
       A library: it reaches the engine through the `Engine` interface that `cli` implements
```

## License
[MIT](LICENSE).

# HeadunitManager

A desktop app (macOS / Linux / Windows, Kotlin + Compose Multiplatform) for running the Android Auto
**Desktop Head Unit (DHU)** against many adb devices and emulators at the same time.

| Dark | Light |
|---|---|
| ![Dark theme](docs/screenshot-dark.png) | ![Light theme](docs/screenshot-light.png) |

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
  disconnects and when the app quits.
- Per-device DHU log pane (terminal style, collapsible).
- Light / dark / system theme, switchable from the header or Settings → Appearance.

## Requirements
- JDK 17+ (only needed to build).
- Android SDK with **platform-tools** and **Android Auto Desktop Head Unit**
  (Android Studio → SDK Manager → SDK Tools). Paths are auto-detected from `ANDROID_HOME`,
  `ANDROID_SDK_ROOT` or `~/Library/Android/sdk`; you can override them in Settings.
- Android Auto on each device, with developer mode on (Android Auto → tap *Version* 10×).

## Run / package
```bash
./gradlew run
```
```bash
./gradlew packageDmg        # macOS  -> build/compose/binaries/main/dmg/
```
```bash
./gradlew packageDistributionForCurrentOS   # dmg / msi / deb for the current OS
```
```bash
./gradlew test
```

## macOS permission for "bring to front"
On macOS the DHU window is focused through AppleScript (System Events). The first time, macOS asks for
permission. If focusing does nothing, allow HeadunitManager (or your terminal when using `./gradlew run`) under
**System Settings → Privacy & Security → Accessibility** and **Automation**.

## DHU arguments template
The default is `--adb={port} -c {config}`. Placeholders: `{port}` (host port), `{config}` (profile `.ini`),
`{serial}`. If the profile has no config, the `-c {config}` part is dropped. Relative config paths resolve
against the DHU folder (e.g. `config/default_720p.ini`).

## DHU profiles
DHU accepts several `-c` files and later ones override earlier ones. On every Start the app writes the profile's
options to its own data folder (`…/HeadunitManager/generated/<profile>.ini`) and launches:

```
desktop-head-unit --adb=<port> -c <base .ini, optional> -c <generated .ini> [-t]
```

`~/.android/headunit.ini` and the sample files in the SDK's `config/` folder are only ever read, never changed.
The profile editor shows the exact command and the generated `.ini`.

## Shared config (loaded at startup)
Settings, profiles and device assignments are one JSON file. At startup the first match wins:

1. `--config <file>`, e.g. `./gradlew run --args="--config team/headunit-manager.json"`
   or `open -a HeadunitManager --args --config ~/team/headunit-manager.json`
2. the `HEADUNIT_MANAGER_CONFIG` environment variable
3. `headunit-manager.json` in the folder the app is started from
4. the per-user file (below)

Changes made in the app are saved back to that file, so it can be committed and shared with your team.
Settings → *Configuration file* shows which file is in use, can **Export…** the current setup, and can
**Import profiles…** from another file. Unset options are left out, so the file stays small.
See [`docs/headunit-manager.example.json`](docs/headunit-manager.example.json).

## Where data is stored
Per-user default (when no shared config is used); generated DHU `.ini` files go in `generated/` next to it.
- macOS: `~/Library/Application Support/HeadunitManager/state.json`
- Linux: `~/.config/HeadunitManager/state.json`
- Windows: `%APPDATA%\HeadunitManager\state.json`

## Code layout
```
model/     AdbDevice, HeadunitProfile, AppSettings, statuses
adb/       ProcessRunner, AdbClient (devices, forward, emu redir, port probe), AdbParser (pure, unit-tested)
dhu/       DhuLauncher + DhuArgs (template expansion), DhuIni (.ini render/import)
mirror/    scrcpy launcher and detection
core/      DeviceManager (polling, sessions, cleanup), PortAllocator
store/     JSON persistence
platform/  SDK auto-detection, window focusing per OS
ui/        Compose screens: device list, profile editor, settings, log
```

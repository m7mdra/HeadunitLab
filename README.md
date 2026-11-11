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
- **Per-device profiles**: DHU `.ini` config, preferred host port, device port, argument template, and
  emulator forwarding mode (`adb forward` or `adb emu redir`).
- **Open Android Auto**: shown when the head unit server isn't running. It asks the device's package manager
  (`cmd package resolve-activity`) which Android Auto activity handles the settings intent and starts it with
  `am start -n`, so it keeps working if Google renames activities. Android 10+ has no Android Auto launcher icon,
  so a plain launcher intent isn't enough there. The user then picks ⋮ → *Start head unit server*; the status
  updates on the next poll.
- **Screen mirroring**: if [scrcpy](https://github.com/Genymobile/scrcpy) is installed (`brew install scrcpy`),
  each device gets a Mirror button. scrcpy is started with the same adb as the app (`ADB` environment variable),
  and its path and arguments can be changed in Settings. The button is hidden when scrcpy isn't found.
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

## Where data is stored
- macOS: `~/Library/Application Support/HeadunitManager/state.json`
- Linux: `~/.config/HeadunitManager/state.json`
- Windows: `%APPDATA%\HeadunitManager\state.json`

## Code layout
```
model/     AdbDevice, HeadunitProfile, AppSettings, statuses
adb/       ProcessRunner, AdbClient (devices, forward, emu redir, port probe), AdbParser (pure, unit-tested)
dhu/       DhuLauncher + DhuArgs (template expansion)
core/      DeviceManager (polling, sessions, cleanup), PortAllocator
store/     JSON persistence
platform/  SDK auto-detection, window focusing per OS
ui/        Compose screens: device list, profiles, settings, log
```

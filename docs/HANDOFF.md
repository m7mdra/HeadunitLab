# Handoff — Headunit Lab

Context for continuing this work in a Claude Code session that runs on the Mac (with adb, Docker and the
phones attached). Written at the end of a cloud session; the cloud sandbox had no phones.

## Project
**Headunit Lab** (formerly HeadunitManager): Kotlin + Compose Multiplatform desktop app and `hlab` CLI that run
Google's Android Auto **Desktop Head Unit (DHU)** against many adb devices/emulators and drive it (day/night,
driving restrictions, sensors, GPX routes, voice, screenshots). Repo: `m7mdra/headunitmanager`.

Modules: `core/` (engine, control API, no UI), `app/` (Compose UI, `--headless`), `cli/` (`hlab`, Clikt).
Packages `com.headunitlab.*`. README has the full feature list and the `hlab` command reference.

## Conventions the owner asked for
- Commits authored `m7mdra <m7mdra@users.noreply.github.com>`, **no co-author / attribution trailers**.
- Work on a branch, push, merge into `main` (fast-forward) only when asked.
- CI (`.github/workflows/installers.yml`) runs on **push to main** and on `v*.*.*` tags only — no per-PR checks.
- Package with a vendor JDK (Corretto 21), not Homebrew's `openjdk`.

## Branch state
| Branch | State |
|---|---|
| `main` | Everything shipped: rename + icon (A1), engine/CLI, companion session windows, placement, compact UI, CI. |
| `dhu-container-spike` | **Open experiment** (this file lives here): DHU in a Linux container shown over VNC. Not merged. |
| `ci-installers`, `ci-merge-trigger` | Leftovers, already in main / superseded. Safe to delete on GitHub. |

## Local setup on the Mac
- Repo at `~/StudioProjects/HeadunitManager`. App: `./gradlew :app:run`. CLI: `./gradlew :cli:installDist`,
  PATH → `.../cli/build/install/hlab/bin` (was `.../hum/bin`).
- `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` (Corretto).
- Devices seen: `R9AMC1BF8VJ` (Samsung A20s, USB), `ac6a4cf9` (USB), `192.168.100.160:39923`
  (M2102J20SG, Wi-Fi), `emulator-5554`. macOS 27, Apple Silicon (Mac mini). Docker Desktop installed;
  TigerVNC Viewer installed (`brew install --cask tigervnc-viewer`).

## The container spike (`docker/dhu/`)
**Goal:** embed DHU inside the Headunit Lab window. A real DHU window can't be embedded on macOS, and
screenshot polling (`screenshot` command, even headless `-h`) was rejected as too slow/not controllable.
Idea: run DHU in a Linux container on a virtual display and stream it with VNC (real input: taps, swipes, keys).

```
Mac:       adb -s <serial> forward tcp:<port> tcp:5277
container: socat 127.0.0.1:5277 → host.docker.internal:<port>
           Xvnc :1 (TigerVNC, VncAuth, password "headunit") → published 127.0.0.1:<vnc>:5900
           desktop-head-unit --adb=5277 -c /opt/dhu/container.ini  < /tmp/dhu.in (FIFO, never closes)
```
Run: `docker/dhu/run.sh <serial> <host-port> <vnc-port>`, view with TigerVNC at `localhost:<vnc-port>`
(macOS Screen Sharing refuses `localhost`). Commands: `docker exec <c> sh -c 'echo night > /tmp/dhu.in'`.

### Findings so far
- ✅ DHU 2.1 (Linux x86_64, from `dl.google.com`, preview channel) runs on Debian 12 under **Rosetta** on the Mac.
- ✅ It **renders** with Mesa software GL inside Xvnc — the VNC viewer shows DHU's "Waiting for phone" screen.
- ✅ Container → host path works: `socat` reaches `host.docker.internal:<port>`; the Mac's adb forward accepts.
- ✅ Fixed: DHU quits when stdin hits EOF (exit 0 right after start) → now fed from an open FIFO.
- ✅ Fixed: macOS Screen Sharing needs a VNC password → VncAuth (`headunit`, `VNC_PASSWORD` to change).
- ⚠️ **Stale connections block the phone's head unit server.** When the phone still holds a half-closed one
  (`CLOSE_WAIT` on port 5277 in `adb shell cat /proc/net/tcp6`), new connections get "connected." but no
  reply. Restart the server (Android Auto ⋮ → Stop / Start head unit server). After a clean disconnect
  (container removed or restarted) it accepts a new connection without a restart.
- ✅ **A phone projects into the container** (`ac6a4cf9`): version 1.7, TLS, Android Auto renders over VNC.
  Taps and drags in TigerVNC work. ~97% CPU (about one core), ~150 MiB. The first connection after a
  server restart may drop right after TLS; the entrypoint's retry connects 3 s later.
- ✅ Fixed: `docker start`/`restart` left a stale `/tmp/.X1-lock`, so Xvnc refused to start and DHU failed
  with `SDL_CreateWindowRenderer failed`.
- ✅ Fixed: invisible pointer (Xvnc's root cursor is blank) → `xsetroot -cursor_name left_ptr`.
- ✅ Fixed: black area below DHU → the screen is sized to DHU's window and viewers can't resize it.
- ❓ Still to judge: fps/latency against the native DHU window.

### Running it
1. Nothing else may hold the phone's server: quit Headunit Lab / `hlab engine stop`, remove other `hl-dhu-*`.
2. `docker/dhu/run.sh ac6a4cf9 5278 5902`, then
   `docker logs -f hl-dhu-ac6a4cf9-5278 2>&1 | grep -E "connected|Phone reported|SSL|failed"`.
3. Expect `Phone reported protocol version 1.7` and `SSL negotiation finished`; then TigerVNC → `localhost:5902`.

Optional relay check (uses up the server's connection — restart it afterwards):
```bash
docker run --rm --platform linux/amd64 --add-host=host.docker.internal:host-gateway --entrypoint sh headunit-lab-dhu -c "printf '\000\003\000\006\000\001\000\001\000\007' | timeout 5 socat - TCP:host.docker.internal:5278 | od -An -tx1"
```
Expected reply `00 03 00 08 00 02 00 01 00 07 00 00` (version response, 1.7, OK).

### Built into the app (branch `embedded-dhu`)
- Profile option **Display: Window | Embedded** (`HeadunitProfile.display`).
- `core/container/ContainerRuntime`: finds `docker` (PATH, Docker Desktop, OrbStack), builds the image from the
  bundled `docker/dhu` files (tag = hash of those files, so changes rebuild), runs one container per session
  (`docker run --rm -t`, label `com.headunitlab.dhu=1`, random VNC password, VNC on a free 127.0.0.1 port),
  mounts the generated profile `.ini` (and an absolute base `.ini`), removes leftovers on startup.
- `ContainerDhu` implements the same `HeadUnit` interface as the native `DhuProcess`: console commands go
  through `docker exec -i … cat > /tmp/dhu.in`, so controls, routes, sensors and `hlab` all work. Screenshots
  are copied out with `docker cp`; voice samples use the copies in the image.
- `core/vnc/RfbClient`: own RFB 3.8 client (VNC auth, Raw/CopyRect/DesktopSize, pointer/keys); tested
  against a real TigerVNC Xvnc. `app/ui/VncView`: draws the framebuffer (aspect-fit), maps mouse/wheel/keys.
- Session window in embedded mode = controls + DHU picture side by side; no window docking/raise needed.
- Entrypoint now runs Xvnc with `-noreset` (otherwise every DHU restart drops all VNC viewers).
- Verified in the Linux sandbox with a stand-in phone: container start, DHU "Waiting for phone" shown inside
  the app, pointer mapping, console commands, stop/cleanup. Still to verify on the Mac with a real phone.

## Open items besides the spike
- The Debian image was only built on the Mac; the cloud sandbox couldn't reach `deb.debian.org` (tested an
  Ubuntu 24.04 variant there instead).
- Intel Mac `.dmg` in CI (only Apple Silicon now); code signing/notarization when a Developer ID exists.
- Optional: rename the GitHub repo to `headunit-lab` (GitHub redirects the old URL).

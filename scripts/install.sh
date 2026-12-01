#!/bin/sh
# Headunit Lab installer for macOS and Linux.
#
#   curl -fsSL https://raw.githubusercontent.com/m7mdra/headunitmanager/main/scripts/install.sh | sh -s -- --gui
#
# Choose what to install:
#   --core   engine + `hlab` CLI only (no window; runs headless). Needs Java 17+.
#   --gui    the Headunit Lab app (macOS .dmg → /Applications, Linux .deb via apt).
#   --all    both (default).
# Options:
#   --version 1.2.0   a specific release (default: latest)
#   --from DIR        install from already-downloaded release files instead of GitHub
#   --prefix DIR      where the core goes (default ~/.local/share/headunit-lab); `hlab` is linked into ~/.local/bin
set -eu

REPO="m7mdra/headunitmanager"
MODE="all"
VERSION=""
FROM=""
PREFIX="${HOME}/.local/share/headunit-lab"
BIN_DIR="${HOME}/.local/bin"

say()  { printf '\033[1m==>\033[0m %s\n' "$*" >&2; }
warn() { printf '\033[33mwarning:\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

while [ $# -gt 0 ]; do
  case "$1" in
    --core) MODE="core" ;;
    --gui)  MODE="gui" ;;
    --all)  MODE="all" ;;
    --version) VERSION="${2#v}"; shift ;;
    --from) FROM="$2"; shift ;;
    --prefix) PREFIX="$2"; shift ;;
    -h|--help) sed -n '2,17p' "$0" 2>/dev/null || true; exit 0 ;;
    *) die "unknown option: $1 (try --help)" ;;
  esac
  shift
done

OS="$(uname -s)"
ARCH="$(uname -m)"
case "$OS" in Darwin|Linux) ;; *) die "this script supports macOS and Linux; on Windows use the .msi / core .zip from the release page" ;; esac

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# ---------------------------------------------------------------- release files

ASSETS=""   # newline-separated download URLs (or local paths with --from)
if [ -n "$FROM" ]; then
  [ -d "$FROM" ] || die "--from: $FROM is not a folder"
  ASSETS="$(find "$FROM" -maxdepth 1 -type f)"
  [ -n "$VERSION" ] || VERSION="$(printf '%s\n' "$ASSETS" | sed -n 's/.*headunit-lab-core-\(.*\)\.zip$/\1/p' | head -n1)"
else
  command -v curl >/dev/null || die "curl is required"
  if [ -n "$VERSION" ]; then API="https://api.github.com/repos/$REPO/releases/tags/v$VERSION"
  else API="https://api.github.com/repos/$REPO/releases/latest"; fi
  say "Looking up ${VERSION:+v$VERSION}${VERSION:-the latest release}…"
  JSON="$(curl -fsSL "$API")" || die "couldn't read $API"
  ASSETS="$(printf '%s' "$JSON" | grep -o '"browser_download_url": *"[^"]*"' | sed 's/.*"\(https[^"]*\)"$/\1/')"
  [ -n "$ASSETS" ] || die "the release has no files yet (is the build still running?)"
  if [ -z "$VERSION" ]; then
    VERSION="$(printf '%s' "$JSON" | grep -o '"tag_name": *"[^"]*"' | head -n1 | sed 's/.*"v\{0,1\}\([^"]*\)"$/\1/')"
  fi
fi

# pick <suffix-regex>: the first release file whose name matches
pick() { printf '%s\n' "$ASSETS" | grep -E "$1" | head -n1; }

# fetch <url-or-path>: copies into $WORK, prints the local path, checks SHA256SUMS when available
fetch() {
  name="$(basename "$1")"
  if [ -n "$FROM" ]; then cp "$1" "$WORK/$name"
  else say "Downloading $name"; curl -fL --progress-bar -o "$WORK/$name" "$1"; fi
  sums="$(pick 'SHA256SUMS$' || true)"
  if [ -n "$sums" ]; then
    [ -f "$WORK/SHA256SUMS" ] || { if [ -n "$FROM" ]; then cp "$sums" "$WORK/SHA256SUMS"; else curl -fsSL -o "$WORK/SHA256SUMS" "$sums"; fi; }
    expected="$(grep " \*\{0,1\}$name\$" "$WORK/SHA256SUMS" | cut -d' ' -f1 || true)"
    if [ -n "$expected" ]; then
      if command -v sha256sum >/dev/null; then actual="$(sha256sum "$WORK/$name" | cut -d' ' -f1)"
      else actual="$(shasum -a 256 "$WORK/$name" | cut -d' ' -f1)"; fi
      [ "$expected" = "$actual" ] || die "checksum mismatch for $name"
    fi
  fi
  printf '%s\n' "$WORK/$name"
}

# ---------------------------------------------------------------- core (engine + hlab)

java_major() {
  # prints the major version of `java` (JAVA_HOME first), or nothing
  j="java"; [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ] && j="$JAVA_HOME/bin/java"
  command -v "$j" >/dev/null 2>&1 || return 0
  "$j" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n1
}

install_core() {
  zip="$(pick 'headunit-lab-core-.*\.zip$')"
  [ -n "$zip" ] || die "no core .zip in this release"
  command -v unzip >/dev/null || die "unzip is required"

  major="$(java_major)"
  if [ -z "$major" ] && [ "$OS" = Darwin ] && /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then major=17; fi
  if [ -z "$major" ] || [ "$major" -lt 17 ]; then
    warn "hlab needs Java 17 or newer (found: ${major:-none})."
    if [ "$OS" = Darwin ]; then warn "  brew install --cask corretto@21"; else warn "  sudo apt install openjdk-21-jre   (or your distribution's equivalent)"; fi
  fi

  file="$(fetch "$zip")"
  mkdir -p "$PREFIX" "$BIN_DIR"
  unzip -q -o "$file" -d "$PREFIX"
  dir="$PREFIX/$(basename "$file" .zip)"
  [ -x "$dir/bin/hlab" ] || die "unexpected archive layout"
  ln -sf "$dir/bin/hlab" "$BIN_DIR/hlab"
  say "Installed the core: $dir  (hlab → $BIN_DIR/hlab)"
  case ":$PATH:" in *":$BIN_DIR:"*) ;; *)
    warn "$BIN_DIR is not on your PATH. Add it, e.g.:"
    warn "  echo 'export PATH=\"$BIN_DIR:\$PATH\"' >> ~/.zshrc && source ~/.zshrc" ;;
  esac
}

# ---------------------------------------------------------------- GUI app

install_gui_mac() {
  [ "$ARCH" = arm64 ] || warn "the macOS app is built for Apple Silicon; on Intel Macs use --core"
  dmg="$(pick '\.dmg$')"
  [ -n "$dmg" ] || die "no .dmg in this release"
  file="$(fetch "$dmg")"
  mnt="$WORK/mnt"; mkdir -p "$mnt"
  hdiutil attach -nobrowse -quiet -mountpoint "$mnt" "$file"
  app="$(find "$mnt" -maxdepth 1 -name '*.app' | head -n1)"
  [ -n "$app" ] || { hdiutil detach -quiet "$mnt"; die "no app inside the .dmg"; }
  dest="/Applications"; [ -w "$dest" ] || dest="$HOME/Applications"
  mkdir -p "$dest"
  rm -rf "$dest/$(basename "$app")"
  cp -R "$app" "$dest/"
  hdiutil detach -quiet "$mnt"
  # Not code-signed: clear the download quarantine so it opens without the "damaged" warning.
  xattr -dr com.apple.quarantine "$dest/$(basename "$app")" 2>/dev/null || true
  say "Installed $(basename "$app") in $dest"
}

install_gui_linux() {
  deb="$(pick '\.deb$')"
  [ -n "$deb" ] || die "no .deb in this release"
  [ "$ARCH" = x86_64 ] || warn "the .deb is built for x86_64"
  command -v apt-get >/dev/null || die "the GUI package is a .deb (Debian/Ubuntu). On other distributions use --core."
  file="$(fetch "$deb")"
  SUDO=""; [ "$(id -u)" -eq 0 ] || SUDO="sudo"
  say "Installing $(basename "$file") with apt (may ask for your password)"
  $SUDO apt-get install -y "$file"
  say "Installed Headunit Lab (menu: Headunit Lab, or /opt/headunit-lab/bin/Headunit Lab)"
}

# ---------------------------------------------------------------- go

say "Headunit Lab ${VERSION:-} — installing: $MODE"
case "$MODE" in
  core) install_core ;;
  gui)  if [ "$OS" = Darwin ]; then install_gui_mac; else install_gui_linux; fi ;;
  all)  if [ "$OS" = Darwin ]; then install_gui_mac; else install_gui_linux; fi; install_core ;;
esac
say "Done. Needs adb and the Android Auto Desktop Head Unit from the Android SDK (or Docker for the embedded display)."

#!/bin/sh
# Headunit Lab installer for macOS and Linux.
#
#   Public repo:   curl -fsSL https://raw.githubusercontent.com/m7mdra/HeadunitLab/main/scripts/install.sh | sh -s -- --gui
#   Private repo:  gh api repos/m7mdra/HeadunitLab/contents/scripts/install.sh -H "Accept: application/vnd.github.raw" | sh -s -- --gui
#
# Access, first that works: the GitHub CLI if logged in (`gh auth login`), a token in GITHUB_TOKEN / GH_TOKEN,
# else anonymous (public repos only).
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

REPO="m7mdra/HeadunitLab"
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
    --version|--from|--prefix)
      [ -n "${2:-}" ] || die "$1 needs a value (try --help)"
      case "$1" in --version) VERSION="${2#v}" ;; --from) FROM="$2" ;; --prefix) PREFIX="$2" ;; esac
      shift ;;
    -h|--help) sed -n '2,21p' "$0" 2>/dev/null || true; exit 0 ;;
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

ASSETS=""        # newline-separated file names (or local paths with --from)
ASSET_TABLE=""   # "name<TAB>api-url" per release file
AUTH="none"
TOKEN="${GITHUB_TOKEN:-${GH_TOKEN:-}}"
if [ -z "$FROM" ]; then
  if command -v gh >/dev/null 2>&1 && gh auth status -h github.com >/dev/null 2>&1; then AUTH="gh"
  elif [ -n "$TOKEN" ]; then AUTH="token"; fi
fi

# api_get <path>: GitHub REST API GET with the best available credentials
api_get() {
  case "$AUTH" in
    gh)    gh api "$1" ;;
    token) curl -fsSL -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" "https://api.github.com/$1" ;;
    *)     curl -fsSL -H "Accept: application/vnd.github+json" "https://api.github.com/$1" ;;
  esac
}

if [ -n "$FROM" ]; then
  [ -d "$FROM" ] || die "--from: $FROM is not a folder"
  ASSETS="$(find "$FROM" -maxdepth 1 -type f)"
  [ -n "$VERSION" ] || VERSION="$(printf '%s\n' "$ASSETS" | sed -n 's/.*headunit-lab-core-\(.*\)\.zip$/\1/p' | head -n1)"
else
  [ "$AUTH" = gh ] || command -v curl >/dev/null || die "curl is required"
  if [ -n "$VERSION" ]; then path="repos/$REPO/releases/tags/v$VERSION"; else path="repos/$REPO/releases/latest"; fi
  if [ -n "$VERSION" ]; then what="v$VERSION"; else what="the latest release"; fi
  say "Looking up $what (access: $AUTH)…"
  JSON="$(api_get "$path")" || {
    [ "$AUTH" = none ] && die "couldn't read the release. If the repository is private: run 'gh auth login' (or set GITHUB_TOKEN) and try again."
    die "couldn't read $path"
  }
  # Each release asset lists its API url right before its name; release-level/uploader urls aren't asset urls.
  ASSET_TABLE="$(printf '%s' "$JSON" | tr ',{}' '\n\n\n' | awk '
    /"url": *"https:\/\/api\.github\.com\/repos\/[^"]*\/releases\/assets\/[0-9]+"/ {
      match($0, /https:[^"]*/); u = substr($0, RSTART, RLENGTH); next }
    /"name": *"/ && u != "" { n = $0; sub(/^[^:]*: *"/, "", n); sub(/".*$/, "", n); print n "\t" u; u = "" }')"
  ASSETS="$(printf '%s\n' "$ASSET_TABLE" | cut -f1)"
  [ -n "$ASSET_TABLE" ] || die "the release has no files yet (is the build still running?)"
  TAG="$(printf '%s' "$JSON" | grep -o '"tag_name": *"[^"]*"' | head -n1 | sed 's/.*"\([^"]*\)"$/\1/')"
  [ -n "$VERSION" ] || VERSION="${TAG#v}"
fi

# pick <regex>: the first release file (name, or path with --from) that matches
pick() { printf '%s\n' "$ASSETS" | grep -E "$1" | head -n1; }

# download <name> → $WORK/<name>
download() {
  url="$(printf '%s\n' "$ASSET_TABLE" | awk -F '\t' -v n="$1" '$1 == n { print $2; exit }')"
  case "$AUTH" in
    gh)    gh release download "$TAG" -R "$REPO" -p "$1" -D "$WORK" --clobber ;;
    token) curl -fL --progress-bar -H "Authorization: Bearer $TOKEN" -H "Accept: application/octet-stream" -o "$WORK/$1" "$url" ;;
    *)     curl -fL --progress-bar -H "Accept: application/octet-stream" -o "$WORK/$1" "$url" ;;
  esac
}

# fetch <name-or-path>: gets it into $WORK, checks it against the release's SHA256SUMS, prints the path.
# A download without a checksum is refused; for files the user already has (--from) that is only a warning.
fetch() {
  name="$(basename "$1")"
  if [ -n "$FROM" ]; then cp "$1" "$WORK/$name"
  else say "Downloading $name"; download "$name" >&2; fi
  if [ ! -f "$WORK/SHA256SUMS" ]; then
    sums="$(pick '(^|/)SHA256SUMS$' || true)"
    if [ -z "$sums" ]; then : > "$WORK/SHA256SUMS"
    elif [ -n "$FROM" ]; then cp "$sums" "$WORK/SHA256SUMS"
    else download SHA256SUMS >/dev/null 2>&1 || die "couldn't download SHA256SUMS"; fi
  fi
  # "<sum>  <name>" or "<sum> *<name>"; a name can contain spaces.
  expected="$(awk -v n="$name" '{ f = $0; sub(/^[^ ]+ [ *]/, "", f) } f == n { print $1; exit }' "$WORK/SHA256SUMS")"
  if [ -z "$expected" ]; then
    [ -n "$FROM" ] || die "the release has no checksum for $name, so it can't be verified"
    warn "no checksum for $name in $FROM: installing it unverified"
  else
    if command -v sha256sum >/dev/null; then actual="$(sha256sum "$WORK/$name" | cut -d' ' -f1)"
    else actual="$(shasum -a 256 "$WORK/$name" | cut -d' ' -f1)"; fi
    [ "$expected" = "$actual" ] || die "checksum mismatch for $name"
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
  name="$(basename "$app")"
  # Copy first, then swap: if the copy fails, the installed app is still there.
  new="$dest/.$name.new"
  rm -rf "$new"
  cp -R "$app" "$new" || { rm -rf "$new"; hdiutil detach -quiet "$mnt"; die "couldn't copy $name to $dest"; }
  hdiutil detach -quiet "$mnt"
  # Not code-signed: clear the download quarantine so it opens without the "damaged" warning.
  xattr -dr com.apple.quarantine "$new" 2>/dev/null || true
  rm -rf "${dest:?}/$name"
  mv "$new" "$dest/$name"
  say "Installed $name in $dest"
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

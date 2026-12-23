#!/bin/sh
# Env: ADB_HOST (default host.docker.internal), ADB_PORT (host port forwarded to the phone, default 5277),
#      GEOMETRY (virtual screen, default: DHU's window size), VNC_PASSWORD (default "headunit"; macOS Screen
#      Sharing refuses servers without a password). Extra args go to desktop-head-unit (e.g. -c config/default_720p.ini).
#      HOST_NETWORK=1 when run with --network host (Docker Engine on Linux); then VNC_PORT is the VNC server's port.
ADB_HOST="${ADB_HOST:-host.docker.internal}"
ADB_PORT="${ADB_PORT:-5277}"
cd /opt/dhu || exit 1

# The screen is exactly DHU's window: the resolution of the last -c config, else DHU's default 800x480.
RESOLUTION=800x480
prev=""
for arg in "$@"; do
  case "$prev" in
    -c|--config)
      r=$(sed -n 's/^[[:space:]]*[Rr]esolution[[:space:]]*=[[:space:]]*\([0-9]*x[0-9]*\).*/\1/p' "$arg" 2>/dev/null | head -n 1)
      [ -n "$r" ] && RESOLUTION="$r" ;;
  esac
  prev="$arg"
done
GEOMETRY="${GEOMETRY:-$RESOLUTION}"

if [ -n "$HOST_NETWORK" ]; then
  # The adb forward is on our own loopback. Ports and X displays are shared with the host and with other
  # containers, so the display number follows the VNC port, and VNC listens on the loopback only.
  DHU_PORT="$ADB_PORT"
  SCREEN=$((VNC_PORT - 5800))
  LOCAL_ONLY=yes
else
  # DHU connects to localhost:5277 inside the container; relay that to the adb forward on the host.
  DHU_PORT=5277
  SCREEN=1
  VNC_PORT=5900
  LOCAL_ONLY=no
  socat TCP-LISTEN:5277,fork,reuseaddr,bind=127.0.0.1 "TCP:${ADB_HOST}:${ADB_PORT}" &
fi

# Virtual display + VNC server. Classic VNC password auth (what macOS Screen Sharing speaks);
# run.sh publishes the port on 127.0.0.1 only. Viewers can't resize the screen away from DHU's size.
# -noreset: without it the X server resets whenever DHU exits (retry loop), dropping every VNC viewer.
printf '%s\n' "${VNC_PASSWORD:-headunit}" | vncpasswd -f > /tmp/vncpasswd
# `docker start` keeps /tmp; a stale lock from the previous Xvnc would stop this one from starting.
rm -f "/tmp/.X$SCREEN-lock" "/tmp/.X11-unix/X$SCREEN"
Xvnc ":$SCREEN" -geometry "$GEOMETRY" -depth 24 -SecurityTypes VncAuth -PasswordFile /tmp/vncpasswd \
  -localhost "$LOCAL_ONLY" -rfbport "$VNC_PORT" -AlwaysShared -AcceptSetDesktopSize=0 -noreset -desktop "Headunit Lab DHU" &
export DISPLAY=":$SCREEN"
sleep 1
# Xvnc's root cursor is blank and DHU doesn't set one, so the pointer would be invisible over DHU.
xsetroot -cursor_name left_ptr

# DHU reads console commands from stdin and quits when stdin ends, so give it a pipe that never closes.
# It doubles as a command channel:  docker exec <container> sh -c 'echo night > /tmp/dhu.in'
[ -p /tmp/dhu.in ] || mkfifo /tmp/dhu.in
exec 3<> /tmp/dhu.in

# DHU exits when no phone is reachable; keep retrying so the VNC display stays up.
while true; do
  ./desktop-head-unit --adb="$DHU_PORT" -c /opt/dhu/container.ini "$@" <&3
  echo "[container] DHU exited ($?), retrying in 3 s — is the head unit server running and port ${ADB_PORT} forwarded on the host?"
  sleep 3
done

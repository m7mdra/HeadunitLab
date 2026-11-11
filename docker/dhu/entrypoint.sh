#!/bin/sh
# Env: ADB_HOST (default host.docker.internal), ADB_PORT (host port forwarded to the phone, default 5277),
#      GEOMETRY (virtual screen, default: DHU's window size), VNC_PASSWORD (default "headunit"; macOS Screen
#      Sharing refuses servers without a password). Extra args go to desktop-head-unit (e.g. -c config/default_720p.ini).
ADB_HOST="${ADB_HOST:-host.docker.internal}"
ADB_PORT="${ADB_PORT:-5277}"
cd /opt/dhu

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

# DHU connects to localhost:5277 inside the container; relay that to the adb forward on the host.
socat TCP-LISTEN:5277,fork,reuseaddr,bind=127.0.0.1 "TCP:${ADB_HOST}:${ADB_PORT}" &

# Virtual display + VNC server on :5900. Classic VNC password auth (what macOS Screen Sharing speaks);
# run.sh publishes the port on 127.0.0.1 only. Viewers can't resize the screen away from DHU's size.
# -noreset: without it the X server resets whenever DHU exits (retry loop), dropping every VNC viewer.
printf '%s\n' "${VNC_PASSWORD:-headunit}" | vncpasswd -f > /tmp/vncpasswd
# `docker start` keeps /tmp; a stale lock from the previous Xvnc would stop this one from starting.
rm -f /tmp/.X1-lock /tmp/.X11-unix/X1
Xvnc :1 -geometry "$GEOMETRY" -depth 24 -SecurityTypes VncAuth -PasswordFile /tmp/vncpasswd \
  -localhost no -rfbport 5900 -AlwaysShared -AcceptSetDesktopSize=0 -noreset -desktop "Headunit Lab DHU" &
export DISPLAY=:1
sleep 1
# Xvnc's root cursor is blank and DHU doesn't set one, so the pointer would be invisible over DHU.
xsetroot -cursor_name left_ptr

# DHU reads console commands from stdin and quits when stdin ends, so give it a pipe that never closes.
# It doubles as a command channel:  docker exec <container> sh -c 'echo night > /tmp/dhu.in'
[ -p /tmp/dhu.in ] || mkfifo /tmp/dhu.in
exec 3<> /tmp/dhu.in

# DHU exits when no phone is reachable; keep retrying so the VNC display stays up.
while true; do
  ./desktop-head-unit --adb=5277 -c /opt/dhu/container.ini "$@" <&3
  echo "[container] DHU exited ($?), retrying in 3 s — is the head unit server running and port ${ADB_PORT} forwarded on the host?"
  sleep 3
done

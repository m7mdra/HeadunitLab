#!/bin/sh
# Env: ADB_HOST (default host.docker.internal), ADB_PORT (host port forwarded to the phone, default 5277),
#      GEOMETRY (virtual screen, default 1280x800), VNC_PASSWORD (default "headunit"; macOS Screen
#      Sharing refuses servers without a password). Extra args go to desktop-head-unit (e.g. -c config/default_720p.ini).
ADB_HOST="${ADB_HOST:-host.docker.internal}"
ADB_PORT="${ADB_PORT:-5277}"
GEOMETRY="${GEOMETRY:-1280x800}"

# DHU connects to localhost:5277 inside the container; relay that to the adb forward on the host.
socat TCP-LISTEN:5277,fork,reuseaddr,bind=127.0.0.1 "TCP:${ADB_HOST}:${ADB_PORT}" &

# Virtual display + VNC server on :5900. Classic VNC password auth (what macOS Screen Sharing speaks);
# run.sh publishes the port on 127.0.0.1 only.
printf '%s\n' "${VNC_PASSWORD:-headunit}" | vncpasswd -f > /tmp/vncpasswd
# `docker start` keeps /tmp; a stale lock from the previous Xvnc would stop this one from starting.
rm -f /tmp/.X1-lock /tmp/.X11-unix/X1
Xvnc :1 -geometry "$GEOMETRY" -depth 24 -SecurityTypes VncAuth -PasswordFile /tmp/vncpasswd \
  -localhost no -rfbport 5900 -AlwaysShared -desktop "Headunit Lab DHU" &
export DISPLAY=:1
sleep 1
# Xvnc's root cursor is blank and DHU doesn't set one, so the pointer would be invisible over DHU.
xsetroot -cursor_name left_ptr

cd /opt/dhu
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

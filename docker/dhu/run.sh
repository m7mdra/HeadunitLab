#!/bin/sh
# Usage: docker/dhu/run.sh [serial] [host-port] [vnc-port]
#   Forwards host-port to the phone's head unit server, builds the image once, runs DHU in a container
#   and publishes its screen on vnc://localhost:<vnc-port>.
set -e
SERIAL="${1:-}"
PORT="${2:-5277}"
VNC="${3:-5901}"
DIR="$(cd "$(dirname "$0")" && pwd)"

ADB_S=""; [ -n "$SERIAL" ] && ADB_S="-s $SERIAL"
adb $ADB_S forward "tcp:$PORT" tcp:5277

docker build --platform linux/amd64 -t headunit-lab-dhu "$DIR"
NAME="hl-dhu-${SERIAL:-default}-$PORT"
docker rm -f "$NAME" >/dev/null 2>&1 || true
# -t: a terminal makes DHU flush each log line immediately (otherwise `docker logs` lags behind).
docker run -d -t --name "$NAME" --platform linux/amd64 \
  --add-host=host.docker.internal:host-gateway \
  -e ADB_PORT="$PORT" -p "127.0.0.1:$VNC:5900" headunit-lab-dhu
echo "DHU container $NAME started. Open vnc://localhost:$VNC (Finder → Go → Connect to Server), password: headunit"
echo "Logs: docker logs -f $NAME    Stop: docker rm -f $NAME"

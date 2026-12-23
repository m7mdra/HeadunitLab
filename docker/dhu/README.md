# DHU in a container (spike)

Runs Google's Desktop Head Unit inside a small Linux container and shows it over VNC, as a first step
towards embedding DHU in the Headunit Lab window.

```
host:  adb forward tcp:5277 → phone head unit server
container (linux/amd64, Debian 12 slim):
  socat  localhost:5277 → host.docker.internal:5277
  Xvnc   virtual display :1 + VNC server :5900
  desktop-head-unit --adb=5277   (retries until a phone answers)
```

## Try it (macOS, Docker Desktop or OrbStack)
1. Start the head unit server on the phone (Android Auto ⋮ → Start head unit server).
2. From the repo root:
   ```bash
   docker/dhu/run.sh <serial> 5277 5901
   ```
3. TigerVNC Viewer → `localhost:5901`, password `headunit` (set `VNC_PASSWORD` to change it; the port is only
   published on 127.0.0.1). macOS Screen Sharing refuses `localhost`.
4. Tap, swipe and type in the VNC window; check smoothness. Logs: `docker logs -f hl-dhu-<serial>-5277`.
5. DHU console commands go through a pipe in the container:
   ```bash
   docker exec hl-dhu-<serial>-5277 sh -c 'echo night > /tmp/dhu.in'
   ```

DHU quits when its stdin ends, so the entrypoint feeds it from a FIFO that stays open.

The VNC screen is exactly DHU's window: 800x480, or the `resolution` of the last `-c` config passed to the
container (`GEOMETRY` overrides it). Viewers can't resize it. Xvnc's root cursor is blank, so the entrypoint
sets an arrow; otherwise the pointer is invisible over DHU.

DHU for Linux is x86_64 only, so on Apple Silicon it runs under Rosetta (enable "Use Rosetta for x86/amd64
emulation" in Docker Desktop → Settings → General; OrbStack does it automatically). There is no GPU in the
container: DHU renders with Mesa (software). No audio/microphone.

DHU is downloaded from Google when the image is built (`DHU_ZIP` build arg; 2.1 is the preview channel,
`desktop-head-unit-linux-x64_r02.0.zip` is stable). It isn't redistributed.

On Linux with plain Docker Engine, `host.docker.internal` is the bridge address and doesn't reach the adb forward, which
listens on 127.0.0.1. The app then starts the container with `--network host` and `HOST_NETWORK=1`: DHU connects to the
forward directly, and VNC listens on 127.0.0.1 at `VNC_PORT`. `run.sh` is for Docker Desktop and OrbStack only.
Rootless Docker isn't supported.

## Verified so far (Apple Silicon Mac, Rosetta, Xiaomi M2102J20SG over USB)
- A phone projects into the container: version 1.7, TLS, Android Auto renders in the VNC view.
- Taps and drags in TigerVNC reach the phone.
- ~1 CPU core (~97%) while projecting, ~150 MiB RAM.
- `docker restart` brings Xvnc and DHU back and DHU reconnects.

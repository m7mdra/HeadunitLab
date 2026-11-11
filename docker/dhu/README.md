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
3. Finder → Go → Connect to Server → `vnc://localhost:5901`, password `headunit` (set `VNC_PASSWORD` to change it;
   the port is only published on 127.0.0.1).
4. Tap, swipe and type in the VNC window; check smoothness. Logs: `docker logs -f hl-dhu-<serial>-5277`.
5. DHU console commands go through a pipe in the container:
   ```bash
   docker exec hl-dhu-<serial>-5277 sh -c 'echo night > /tmp/dhu.in'
   ```

DHU quits when its stdin ends, so the entrypoint feeds it from a FIFO that stays open.

DHU for Linux is x86_64 only, so on Apple Silicon it runs under Rosetta (enable "Use Rosetta for x86/amd64
emulation" in Docker Desktop → Settings → General; OrbStack does it automatically). There is no GPU in the
container: DHU renders with Mesa (software). No audio/microphone.

DHU is downloaded from Google when the image is built (`DHU_ZIP` build arg; 2.1 is the preview channel,
`desktop-head-unit-linux-x64_r02.0.zip` is stable). It isn't redistributed.

## Verified so far (Linux x86_64 sandbox, no phone)
- DHU 2.1 starts in the container; its connection reaches the host through the relay (Android Auto version
  request, protocol 1.7), and it retries until a phone answers.
- Xvnc serves the display (RFB 3.8); a VNC client can capture it.
- Not yet verified: rendering once a phone connects, and speed under Rosetta.

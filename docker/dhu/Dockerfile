# Headunit Lab: Google's Desktop Head Unit in a small Linux container, shown over VNC.
# DHU for Linux is x86_64 only; on Apple Silicon this runs under Rosetta (Docker Desktop / OrbStack).
# Build/run with --platform linux/amd64 (run.sh does): DHU for Linux is x86_64 only.
FROM debian:bookworm-slim

# Xvnc = virtual X display + VNC server in one process. Mesa = software OpenGL (no GPU in containers).
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      tigervnc-standalone-server tigervnc-tools libgl1-mesa-dri libglx-mesa0 libegl1 \
      libc++1 libc++abi1 libasound2 libx11-6 libxext6 libxrandr2 libxi6 libxcursor1 libxinerama1 \
      x11-xserver-utils socat curl unzip ca-certificates \
 && rm -rf /var/lib/apt/lists/*

# DHU is downloaded from Google when the image is built (not redistributed). 2.1 = preview channel.
ARG DHU_ZIP=desktop-head-unit-linux-x64_r02.1.zip
RUN curl -fsSL -o /tmp/dhu.zip "https://dl.google.com/android/repository/${DHU_ZIP}" \
 && mkdir -p /opt/dhu && unzip -q /tmp/dhu.zip -d /opt/dhu && rm /tmp/dhu.zip \
 && chmod +x /opt/dhu/desktop-head-unit

COPY container.ini /opt/dhu/container.ini
COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh

EXPOSE 5900
ENTRYPOINT ["/entrypoint.sh"]

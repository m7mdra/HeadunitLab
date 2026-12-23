package com.headunitlab.engine

import com.headunitlab.adb.AdbClient
import com.headunitlab.container.ContainerRuntime
import com.headunitlab.dhu.DhuLauncher
import com.headunitlab.mirror.MirrorLauncher
import java.io.File

/** The external programs an engine drives. */
class EngineTools(
    val adb: AdbClient,
    val launcher: DhuLauncher,
    val mirror: MirrorLauncher,
    /** DHU in a Linux container, for profiles with the embedded display. */
    val containers: ContainerRuntime,
) {
    companion object {
        /** The installed programs. Their paths are read from [engine]'s settings on every call. */
        fun installed(engine: DeviceManager, dataDir: File) = EngineTools(
            adb = AdbClient(adbPath = engine::resolvedAdbPath),
            launcher = DhuLauncher(dhuPath = engine::resolvedDhuPath, generatedConfigDir = File(dataDir, "generated")),
            mirror = MirrorLauncher(mirrorPath = engine::resolvedMirrorPath, adbPath = engine::resolvedAdbPath),
            containers = ContainerRuntime(dockerPathSetting = { engine.settings.value.dockerPath }, workDir = dataDir),
        )
    }
}

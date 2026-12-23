package com.headunitlab.control

import com.headunitlab.store.StateStore
import java.io.Closeable
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/**
 * Makes sure there is one engine per user: an engine holds this file lock for as long as it lives. The
 * operating system drops the lock when the process ends, however it ends.
 */
class EngineLock private constructor(private val channel: FileChannel) : Closeable {
    override fun close() = channel.close()

    /** What to do before a try for the lock. */
    enum class Next { TRY, WAIT, GIVE_UP }

    companion object {
        /** The lock, or null if another engine still has it after [waitMs] or [before] a try says to give up. */
        fun acquire(waitMs: Long = 0, dir: File = StateStore.appDataDir(), before: () -> Next = { Next.TRY }): EngineLock? {
            dir.mkdirs()
            val channel = FileChannel.open(File(dir, "engine.lock").toPath(), CREATE, WRITE)
            val end = System.nanoTime() + waitMs * 1_000_000
            while (true) {
                val next = before()
                val lock = if (next == Next.TRY) try { channel.tryLock() } catch (_: OverlappingFileLockException) { null } else null
                if (lock != null) return EngineLock(channel)
                if (next == Next.GIVE_UP || System.nanoTime() >= end) { channel.close(); return null }
                Thread.sleep(100)
            }
        }
    }
}

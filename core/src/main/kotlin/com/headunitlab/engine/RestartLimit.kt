package com.headunitlab.engine

/**
 * Limits automatic starts of one device to [max] in any [windowMs], at least [gapMs] apart. After that it
 * gives up for good; a manual start or a reconnect begins with a new limit.
 */
class RestartLimit(private val max: Int = 3, private val windowMs: Long = 60_000, private val gapMs: Long = 5_000) {
    enum class Decision { START, WAIT, GIVE_UP }

    private val starts = ArrayDeque<Long>()
    private var gaveUp = false

    /** [nowMs] comes from a monotonic clock. [Decision.GIVE_UP] is returned once, then only [Decision.WAIT]. */
    @Synchronized
    fun next(nowMs: Long): Decision {
        if (gaveUp) return Decision.WAIT
        while (starts.isNotEmpty() && nowMs - starts.first() >= windowMs) starts.removeFirst()
        if (starts.isNotEmpty() && nowMs - starts.last() < gapMs) return Decision.WAIT
        if (starts.size >= max) {
            gaveUp = true
            return Decision.GIVE_UP
        }
        starts.addLast(nowMs)
        return Decision.START
    }
}

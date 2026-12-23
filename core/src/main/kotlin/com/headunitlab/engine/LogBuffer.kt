package com.headunitlab.engine

/** The last [MAX_LINES] lines of a log. [total] counts every line ever added, so it also grows once old lines drop off. */
class LogBuffer(val lines: List<String> = emptyList(), val total: Long = 0) {
    operator fun plus(line: String) = LogBuffer(if (lines.size < MAX_LINES) lines + line else lines.drop(lines.size - MAX_LINES + 1) + line, total + 1)

    /** The lines added since [total] was [seen], as far as they are still here. */
    fun since(seen: Long): List<String> = if (seen > total) lines else lines.takeLast((total - seen).coerceAtMost(lines.size.toLong()).toInt())

    fun cleared() = LogBuffer(total = total)

    companion object {
        const val MAX_LINES = 2000
    }
}

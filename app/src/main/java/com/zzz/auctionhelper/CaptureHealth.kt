package com.zzz.auctionhelper

/**
 * Main-thread state for one projection. A single request owns its image until
 * copy returns. A failed reader is replaced without requesting another token.
 */
internal class CaptureHealth {
    var failures = 0
        private set
    private var emptySince: Long? = null
    val retryDelayMs get() = when (failures) {
        0, 1 -> 180L
        2 -> 420L
        3 -> 900L
        else -> 2000L
    }

    fun reset() {
        failures = 0
        emptySince = null
    }

    fun failure() {
        failures++
        emptySince = null
    }

    fun stalled(now: Long): Boolean {
        val since = emptySince ?: now.also { emptySince = it }
        return now - since >= 2300L
    }

    fun <I : AutoCloseable, T : Any> read(acquire: () -> I?, copy: (I) -> T): T? {
        val image = acquire() ?: return null
        return image.use(copy)
    }
}

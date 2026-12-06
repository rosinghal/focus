package app.focus.core

const val GRACE_MS = 60_000L
const val BYPASS_MS = 15 * 60_000L
const val UNLOCK_DELAY_MS = 30_000L

fun unlockDelayRemainingMs(requestedAt: Long?, nowMs: Long): Long =
    if (requestedAt == null) UNLOCK_DELAY_MS else maxOf(0L, requestedAt + UNLOCK_DELAY_MS - nowMs)

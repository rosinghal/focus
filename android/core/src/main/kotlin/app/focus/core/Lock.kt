package app.focus.core

import java.time.LocalDateTime
import java.time.ZoneId

data class LockState(
    val bypassUntil: Long = 0,
    val graceUsedAt: Long = 0,
    val unlockUsedAt: Long = 0,
    val unlockRequestedAt: Long? = null,
)

sealed interface UnlockResult {
    data class Granted(val state: LockState) : UnlockResult
    data class TooSoon(val waitMs: Long) : UnlockResult
    data object Invalid : UnlockResult
}

fun epochMs(time: LocalDateTime, zone: ZoneId): Long = time.atZone(zone).toInstant().toEpochMilli()

fun usedThisPeriod(usedAt: Long, now: LocalDateTime, schedule: Schedule, zone: ZoneId): Boolean {
    val start = blockPeriodStart(now, schedule) ?: return false
    return usedAt >= epochMs(start, zone)
}

fun isLockRequired(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState, configured: Boolean): Boolean =
    configured && shouldLock(now, epochMs(now, zone), schedule, state.bypassUntil)

const val PREVIEW_MS = 5 * 60_000L

fun canStartPreview(now: LocalDateTime, schedule: Schedule): Boolean = !isInBlockWindow(now, schedule)

fun isPreviewActive(now: LocalDateTime, nowMs: Long, schedule: Schedule, previewUntil: Long): Boolean =
    previewUntil > nowMs && canStartPreview(now, schedule)

fun isLockShown(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState, configured: Boolean, previewUntil: Long): Boolean =
    isLockRequired(now, zone, schedule, state, configured) || isPreviewActive(now, epochMs(now, zone), schedule, previewUntil)

fun graceAvailable(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState): Boolean =
    isInBlockWindow(now, schedule) && !usedThisPeriod(state.graceUsedAt, now, schedule, zone)

fun unlockAvailable(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState): Boolean =
    isInBlockWindow(now, schedule) && !usedThisPeriod(state.unlockUsedAt, now, schedule, zone)

fun grantGrace(state: LockState, nowMs: Long): LockState =
    state.copy(bypassUntil = nowMs + GRACE_MS, graceUsedAt = nowMs)

fun requestUnlock(state: LockState, nowMs: Long): LockState = state.copy(unlockRequestedAt = nowMs)

fun grantUnlock(state: LockState, nowMs: Long): UnlockResult {
    val waitMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
    if (waitMs > 0) return UnlockResult.TooSoon(waitMs)
    return UnlockResult.Granted(state.copy(bypassUntil = nowMs + BYPASS_MS, unlockUsedAt = nowMs, unlockRequestedAt = null))
}

fun lockCovers(foreground: String, sleepBlocked: Set<String>, essential: Set<String>): Boolean =
    foreground in sleepBlocked && foreground !in essential

const val SKIP_BUDGET_MS = 4 * 60 * 60_000L
const val SKIP_MIN_MINUTES = 15
val SKIP_PRESET_MINUTES = listOf(30, 60, 120, 240)

/** Skipped time already used in this night, counting a running skip in full until it is ended early. */
fun skipUsedMs(events: List<HistoryEvent>, now: LocalDateTime, schedule: Schedule, zone: ZoneId): Long {
    val start = blockPeriodStart(now, schedule) ?: return 0
    val from = epochMs(start, zone)
    val to = from + scheduleLengthMs(schedule)
    return events.filter { it.kind == EventKind.SKIP }
        .sumOf { (minOf(it.endMs, to) - maxOf(it.startMs, from)).coerceAtLeast(0) }
}

fun skipRemainingMs(events: List<HistoryEvent>, now: LocalDateTime, schedule: Schedule, zone: ZoneId): Long =
    if (isInBlockWindow(now, schedule)) (SKIP_BUDGET_MS - skipUsedMs(events, now, schedule, zone)).coerceAtLeast(0) else 0

fun skipAvailable(remainingMs: Long): Boolean = remainingMs >= SKIP_MIN_MINUTES * 60_000L

/** Longest skip that fits what is left tonight, in whole minutes. */
fun maxSkipMinutes(remainingMs: Long): Int = (remainingMs / 60_000L).toInt().coerceAtMost((SKIP_BUDGET_MS / 60_000L).toInt())

fun grantSkip(state: LockState, nowMs: Long, minutes: Int, remainingMs: Long): UnlockResult {
    val waitMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
    if (waitMs > 0) return UnlockResult.TooSoon(waitMs)
    if (minutes < SKIP_MIN_MINUTES || minutes > maxSkipMinutes(remainingMs)) return UnlockResult.Invalid
    return UnlockResult.Granted(state.copy(bypassUntil = nowMs + minutes * 60_000L, unlockRequestedAt = null))
}

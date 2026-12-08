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

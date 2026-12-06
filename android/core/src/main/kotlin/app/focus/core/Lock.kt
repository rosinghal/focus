package app.focus.core

import java.time.LocalDateTime
import java.time.ZoneId

data class LockState(
    val bypassUntil: Long = 0,
    val graceUsedAt: Long = 0,
    val passcodeUsedAt: Long = 0,
    val passcodeRequestedAt: Long? = null,
    val attempts: Attempts = Attempts(),
)

sealed interface PasscodeOutcome {
    data class Unlocked(val state: LockState) : PasscodeOutcome
    data class TooSoon(val waitMs: Long) : PasscodeOutcome
    data class Rejected(val result: CheckResult, val state: LockState) : PasscodeOutcome
}

fun epochMs(time: LocalDateTime, zone: ZoneId): Long = time.atZone(zone).toInstant().toEpochMilli()

fun usedThisPeriod(usedAt: Long, now: LocalDateTime, schedule: Schedule, zone: ZoneId): Boolean {
    val start = blockPeriodStart(now, schedule) ?: return false
    return usedAt >= epochMs(start, zone)
}

fun isLockRequired(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState, configured: Boolean): Boolean =
    configured && shouldLock(now, epochMs(now, zone), schedule, state.bypassUntil)

fun graceAvailable(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState): Boolean =
    isInBlockWindow(now, schedule) && !usedThisPeriod(state.graceUsedAt, now, schedule, zone)

fun passcodeAvailable(now: LocalDateTime, zone: ZoneId, schedule: Schedule, state: LockState): Boolean =
    isInBlockWindow(now, schedule) && !usedThisPeriod(state.passcodeUsedAt, now, schedule, zone)

fun grantGrace(state: LockState, nowMs: Long): LockState =
    state.copy(bypassUntil = nowMs + GRACE_MS, graceUsedAt = nowMs)

fun requestPasscode(state: LockState, nowMs: Long): LockState = state.copy(passcodeRequestedAt = nowMs)

fun submitPasscode(state: LockState, record: PasscodeRecord?, input: String, nowMs: Long): PasscodeOutcome {
    val waitMs = passcodeDelayRemainingMs(state.passcodeRequestedAt, nowMs)
    if (waitMs > 0) return PasscodeOutcome.TooSoon(waitMs)
    val result = checkPasscode(record, input, state.attempts, nowMs)
    if (result !is CheckResult.Ok) return PasscodeOutcome.Rejected(result, state.copy(attempts = result.attempts))
    return PasscodeOutcome.Unlocked(
        state.copy(
            bypassUntil = nowMs + BYPASS_MS,
            passcodeUsedAt = nowMs,
            passcodeRequestedAt = null,
            attempts = result.attempts,
        ),
    )
}

fun lockCovers(foreground: String, allowed: Set<String>): Boolean = foreground !in allowed

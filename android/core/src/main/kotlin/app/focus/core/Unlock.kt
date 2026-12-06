package app.focus.core

import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

const val GRACE_MS = 60_000L
const val BYPASS_MS = 15 * 60_000L
const val MAX_ATTEMPTS = 5
const val LOCKOUT_MS = 60_000L
const val PASSCODE_DELAY_MS = 30_000L

private const val PBKDF2_ITERATIONS = 120_000
private val PASSCODE_PATTERN = Regex("^\\d{4}$")

data class PasscodeRecord(val salt: String, val hash: String)

data class Attempts(val failures: Int = 0, val lockedUntil: Long = 0)

sealed interface CheckResult {
    val attempts: Attempts

    data class Ok(override val attempts: Attempts) : CheckResult
    data class Wrong(val attemptsLeft: Int, override val attempts: Attempts) : CheckResult
    data class LockedOut(val waitMs: Long, override val attempts: Attempts) : CheckResult
}

fun isValidPasscode(passcode: String): Boolean = PASSCODE_PATTERN.matches(passcode)

private fun hashPasscode(passcode: String, salt: String): String {
    val spec = PBEKeySpec(passcode.toCharArray(), salt.toByteArray(), PBKDF2_ITERATIONS, 256)
    return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        .joinToString("") { "%02x".format(it) }
}

fun createPasscodeRecord(passcode: String, salt: String) = PasscodeRecord(salt, hashPasscode(passcode, salt))

fun passcodeMatches(record: PasscodeRecord?, input: String): Boolean {
    if (record == null || !isValidPasscode(input)) return false
    return MessageDigest.isEqual(record.hash.toByteArray(), hashPasscode(input, record.salt).toByteArray())
}

fun passcodeDelayRemainingMs(requestedAt: Long?, nowMs: Long): Long =
    if (requestedAt == null) PASSCODE_DELAY_MS else maxOf(0L, requestedAt + PASSCODE_DELAY_MS - nowMs)

fun lockoutRemainingMs(attempts: Attempts, nowMs: Long): Long = maxOf(0L, attempts.lockedUntil - nowMs)

private fun registerFailure(attempts: Attempts, nowMs: Long): Attempts {
    val failures = attempts.failures + 1
    return if (failures >= MAX_ATTEMPTS) Attempts(0, nowMs + LOCKOUT_MS) else attempts.copy(failures = failures)
}

fun checkCode(matches: () -> Boolean, attempts: Attempts, nowMs: Long): CheckResult {
    val waitMs = lockoutRemainingMs(attempts, nowMs)
    if (waitMs > 0) return CheckResult.LockedOut(waitMs, attempts)
    if (matches()) return CheckResult.Ok(Attempts())
    val next = registerFailure(attempts, nowMs)
    val nextWaitMs = lockoutRemainingMs(next, nowMs)
    return if (nextWaitMs > 0) CheckResult.LockedOut(nextWaitMs, next)
    else CheckResult.Wrong(MAX_ATTEMPTS - next.failures, next)
}

fun checkPasscode(record: PasscodeRecord?, input: String, attempts: Attempts, nowMs: Long): CheckResult =
    checkCode({ passcodeMatches(record, input) }, attempts, nowMs)

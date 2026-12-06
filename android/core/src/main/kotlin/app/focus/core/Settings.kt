package app.focus.core

data class Config(
    val schedule: Schedule = Schedule(),
    val entertainment: Entertainment = Entertainment(),
    val extraAllowed: Set<String> = emptySet(),
    val setupDone: Boolean = false,
)

fun isConfigured(config: Config): Boolean = config.setupDone

fun settingsErrors(schedule: Schedule, fingerprintAvailable: Boolean): List<String> =
    buildList {
        if (!isValidTime(schedule.start)) add("Start time must be HH:MM.")
        if (!isValidTime(schedule.end)) add("End time must be HH:MM.")
        if (schedule.start == schedule.end) add("Start and end time must differ.")
        if (!fingerprintAvailable) add("Add a fingerprint in Android settings first. Focus needs it to confirm changes.")
    }

fun needsApproval(before: Config, after: Config): Boolean = before.setupDone && before != after.copy(setupDone = true)

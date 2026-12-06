package app.focus.core

data class Config(
    val schedule: Schedule = Schedule(),
    val passcode: PasscodeRecord? = null,
    val entertainment: Entertainment = Entertainment(),
    val extraAllowed: Set<String> = emptySet(),
)

fun isConfigured(config: Config): Boolean = config.passcode != null

fun settingsErrors(schedule: Schedule, newPasscode: String, confirmPasscode: String, hasPasscode: Boolean): List<String> =
    buildList {
        if (!isValidTime(schedule.start)) add("Start time must be HH:MM.")
        if (!isValidTime(schedule.end)) add("End time must be HH:MM.")
        if (schedule.start == schedule.end) add("Start and end time must differ.")
        if (!hasPasscode && newPasscode.isEmpty()) add("Set a 4-digit passcode.")
        if (newPasscode.isNotEmpty() && !isValidPasscode(newPasscode)) add("Passcode must be exactly 4 digits.")
        if (newPasscode != confirmPasscode) add("New passcodes do not match.")
    }

fun needsApproval(before: Config, after: Config): Boolean {
    if (before.passcode == null) return false
    return scheduleLoosened(before.schedule, after.schedule) ||
        after.passcode != before.passcode ||
        !after.entertainment.categories.containsAll(before.entertainment.categories) ||
        !after.entertainment.alwaysBlocked.containsAll(before.entertainment.alwaysBlocked) ||
        !before.extraAllowed.containsAll(after.extraAllowed)
}

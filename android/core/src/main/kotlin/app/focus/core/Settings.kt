package app.focus.core

data class Config(
    val schedule: Schedule = Schedule(),
    val definitions: Entertainment = Entertainment(),
    val modes: List<Mode> = defaultModes(),
    val extraAllowed: Set<String> = emptySet(),
    val sleep: Entertainment = Entertainment(),
    val homeApps: Set<String> = emptySet(),
    val homeNames: Map<String, String> = emptyMap(),
    val showMessages: Boolean = true,
    val skipBreakMinutes: Int = MIN_BREAK_MINUTES,
    val websiteBlocking: Boolean = true,
    val radiosOff: Boolean = false,
    val setupDone: Boolean = false,
)

fun isConfigured(config: Config): Boolean = config.setupDone

fun settingsErrors(schedule: Schedule, authAvailable: Boolean, modes: List<Mode> = emptyList()): List<String> =
    buildList {
        if (!isValidTime(schedule.start)) add("Start time must be HH:MM.")
        if (!isValidTime(schedule.end)) add("End time must be HH:MM.")
        if (schedule.start == schedule.end) add("Start and end time must differ.")
        if (modes.size > MAX_MODES) add("Keep it to $MAX_MODES modes.")
        modes.firstNotNullOfOrNull { modeNameError(modes, it.name, it.id)?.let { error -> "Mode \"${it.name}\": $error" } }?.let(::add)
        if (!authAvailable) add("Set up a screen lock or fingerprint in Android settings first. Focus uses it to confirm changes.")
    }

fun needsApproval(before: Config, after: Config): Boolean = before.setupDone && before != after.copy(setupDone = true)

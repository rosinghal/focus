package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsTest {
    private val base = Config(
        modes = listOf(Mode("entertainment", "Entertainment", selection = Entertainment(categories = setOf(AppCategory.GAMES), alwaysBlocked = setOf("com.x")))),
        extraAllowed = setOf("com.notes"),
        sleep = Entertainment(alwaysBlocked = setOf("com.social")),
        setupDone = true,
    )

    @Test
    fun `needs a phone lock to save`() {
        assertTrue(settingsErrors(Schedule(), authAvailable = true).isEmpty())
        assertEquals(1, settingsErrors(Schedule(), authAvailable = false).size)
    }

    @Test
    fun `validates the schedule`() {
        assertEquals(3, settingsErrors(Schedule("25:00", "25:00"), authAvailable = true).size)
        assertEquals(1, settingsErrors(Schedule("22:00", "22:00"), authAvailable = true).size)
    }

    @Test
    fun `validates mode names`() {
        val ok = listOf(Mode("a", "Work"), Mode("b", "Study"))
        assertTrue(settingsErrors(Schedule(), authAvailable = true, modes = ok).isEmpty())
        assertEquals(1, settingsErrors(Schedule(), true, ok + Mode("c", " ")).size)
        assertEquals(1, settingsErrors(Schedule(), true, ok + Mode("c", "work")).size)
        assertEquals(1, settingsErrors(Schedule(), true, List(MAX_MODES + 1) { Mode("m$it", "Mode $it") }).size)
    }

    @Test
    fun `first save needs no approval`() {
        assertFalse(needsApproval(Config(), base))
    }

    @Test
    fun `sleep blocking follows categories and shared definitions`() {
        val apps = listOf(InstalledApp("com.game", AppCategory.GAMES), InstalledApp("com.dialer", AppCategory.GAMES), InstalledApp("com.notes", null))
        val config = Config(
            definitions = Entertainment(categoryOverrides = mapOf("com.notes" to AppCategory.GAMES)),
            sleep = Entertainment(categories = setOf(AppCategory.GAMES), neverBlocked = setOf("com.game")),
        )
        assertEquals(setOf("com.notes"), sleepBlockedPackages(apps, config, setOf("com.dialer")))
    }

    @Test
    fun `saving without changes needs no approval`() {
        assertFalse(needsApproval(base, base))
    }

    @Test
    fun `any change after setup needs approval`() {
        assertTrue(needsApproval(base, base.copy(schedule = Schedule("21:00", "08:00"))))
        assertTrue(needsApproval(base, base.copy(schedule = Schedule("19:00", "09:00"))))
        val mode = base.modes.single()
        assertTrue(needsApproval(base, base.copy(modes = listOf(mode.copy(selection = mode.selection.copy(categories = emptySet()))))))
        assertTrue(needsApproval(base, base.copy(modes = listOf(mode.copy(selection = mode.selection.copy(categories = setOf(AppCategory.GAMES, AppCategory.VIDEO)))))))
        assertTrue(needsApproval(base, base.copy(modes = base.modes + Mode("work", "Work", ModeKind.BLOCK))))
        assertTrue(needsApproval(base, base.copy(modes = emptyList())))
        assertTrue(needsApproval(base, base.copy(extraAllowed = base.extraAllowed + "com.game")))
        assertTrue(needsApproval(base, base.copy(sleep = Entertainment())))
        assertTrue(needsApproval(base, base.copy(websiteBlocking = false)))
    }
}

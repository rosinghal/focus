package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsTest {
    private val record = createPasscodeRecord("1234", "salt")
    private val base = Config(
        passcode = record,
        entertainment = Entertainment(categories = setOf(AppCategory.GAMES), alwaysBlocked = setOf("com.x")),
        extraAllowed = setOf("com.notes"),
    )

    @Test
    fun `first setup needs a passcode`() {
        assertTrue("Set a 4-digit passcode." in settingsErrors(Schedule(), "", "", hasPasscode = false))
        assertTrue(settingsErrors(Schedule(), "", "", hasPasscode = true).isEmpty())
    }

    @Test
    fun `validates schedule and passcode confirmation`() {
        val errors = settingsErrors(Schedule("25:00", "25:00"), "12a", "999", hasPasscode = true)
        assertEquals(5, errors.size)
    }

    @Test
    fun `first save needs no approval`() {
        assertFalse(needsApproval(Config(), base.copy(schedule = Schedule("22:00", "06:00"))))
    }

    @Test
    fun `tightening needs no approval`() {
        val tighter = base.copy(
            schedule = Schedule("19:00", "09:00"),
            entertainment = base.entertainment.copy(categories = setOf(AppCategory.GAMES, AppCategory.VIDEO)),
            extraAllowed = emptySet(),
        )
        assertFalse(needsApproval(base, tighter))
    }

    @Test
    fun `loosening needs approval`() {
        assertTrue(needsApproval(base, base.copy(schedule = Schedule("21:00", "08:00"))))
        assertTrue(needsApproval(base, base.copy(passcode = createPasscodeRecord("4321", "salt"))))
        assertTrue(needsApproval(base, base.copy(entertainment = base.entertainment.copy(categories = emptySet()))))
        assertTrue(needsApproval(base, base.copy(entertainment = base.entertainment.copy(alwaysBlocked = emptySet()))))
        assertTrue(needsApproval(base, base.copy(extraAllowed = base.extraAllowed + "com.game")))
    }
}

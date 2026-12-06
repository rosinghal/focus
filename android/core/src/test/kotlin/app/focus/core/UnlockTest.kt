package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals

class UnlockTest {
    @Test
    fun `waits the delay after requesting an unlock`() {
        assertEquals(UNLOCK_DELAY_MS, unlockDelayRemainingMs(null, 100))
        assertEquals(10_000, unlockDelayRemainingMs(0, 20_000))
        assertEquals(0, unlockDelayRemainingMs(0, 40_000))
    }
}

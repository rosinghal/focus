package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsageTest {
    private fun resume(pkg: String, at: Long) = UsageEvent(pkg, true, at)
    private fun pause(pkg: String, at: Long) = UsageEvent(pkg, false, at)

    @Test
    fun `adds up foreground time per app`() {
        val events = listOf(resume("a", 0), pause("a", 60_000), resume("b", 60_000), pause("b", 90_000), resume("a", 100_000), pause("a", 160_000))
        assertEquals(mapOf("a" to 120_000L, "b" to 30_000L), foregroundMs(events, 200_000))
    }

    @Test
    fun `an app still open counts until now and a repeated resume is ignored`() {
        val events = listOf(resume("a", 0), resume("a", 10_000))
        assertEquals(mapOf("a" to 50_000L), foregroundMs(events, 50_000))
    }

    @Test
    fun `a pause with no resume counts nothing`() {
        assertEquals(emptyMap(), foregroundMs(listOf(pause("a", 5_000)), 10_000))
    }

    @Test
    fun `labels minutes and hours`() {
        assertEquals("<1m", usageLabel(30_000))
        assertEquals("12m", usageLabel(12 * 60_000L))
        assertEquals("1h 05m", usageLabel(65 * 60_000L))
    }

    @Test
    fun `folds www and m subdomains into one site`() {
        assertEquals("youtube.com", siteKey("www.youtube.com"))
        assertEquals("youtube.com", siteKey("m.youtube.com"))
        assertEquals("music.youtube.com", siteKey("music.youtube.com"))
        assertNull(siteKey("search words"))
    }

    @Test
    fun `site time sums the last 24 hours and drops older buckets`() {
        val now = 100 * HOUR_MS
        var buckets = addSiteTime(emptyMap(), "youtube.com", now - 30 * HOUR_MS, 5_000)
        buckets = addSiteTime(buckets, "youtube.com", now - 2 * HOUR_MS, 60_000)
        buckets = addSiteTime(buckets, "youtube.com", now, 30_000)
        buckets = addSiteTime(buckets, "reddit.com", now, 10_000)
        assertEquals(mapOf("youtube.com" to 90_000L, "reddit.com" to 10_000L), siteUsage(buckets, now))
        assertEquals(3, buckets.size)
    }

    @Test
    fun `split screen keeps both apps visible until each pauses`() {
        val both = visibleAfter(visibleAfter(emptySet(), "a/A", true), "b/B", true)
        assertEquals(setOf("a/A", "b/B"), both)
        assertEquals(setOf("b/B"), visibleAfter(both, "a/A", false))
    }
}

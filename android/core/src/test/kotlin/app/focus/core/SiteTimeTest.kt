package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SiteTimeTest {
    private val t0 = 1_800_000_000_000L

    @Test
    fun `fifteen minutes in 24 hours needs a category until sorted or snoozed`() {
        var times = emptyMap<String, Map<Long, Long>>()
        times = addSiteTime(times, "a.com", t0, 10 * 60_000L)
        assertFalse(siteTimeNeedsCategory(times, "a.com", t0, Entertainment(), 0))
        times = addSiteTime(times, "a.com", t0 + SITE_TIME_SLOT_MS, 5 * 60_000L)
        val now = t0 + SITE_TIME_SLOT_MS
        assertEquals(15 * 60_000L, siteTimeMs(times, "a.com", now))
        assertTrue(siteTimeNeedsCategory(times, "a.com", now, Entertainment(), 0))
        assertFalse(siteTimeNeedsCategory(times, "a.com", now, Entertainment(), now + SITE_SNOOZE_MS))
        assertFalse(siteTimeNeedsCategory(times, "a.com", now, assignSiteCategory(Entertainment(), "a.com", AppCategory.VIDEO), 0))
    }

    @Test
    fun `a listed parent site covers its subdomains`() {
        val defs = assignSiteCategory(Entertainment(), "youtube.com", AppCategory.VIDEO)
        val times = addSiteTime(emptyMap(), "music.youtube.com", t0, 20 * 60_000L)
        assertFalse(siteTimeNeedsCategory(times, "music.youtube.com", t0, defs, 0))
        assertEquals(AppCategory.VIDEO, recentSites(times, t0, defs).single().category)
    }

    @Test
    fun `time older than a day is forgotten`() {
        val later = t0 + SITE_TIME_WINDOW_MS + 2 * SITE_TIME_SLOT_MS
        val times = addSiteTime(addSiteTime(emptyMap(), "a.com", t0, 6 * 60_000L), "b.com", later, 1_000)
        assertFalse("a.com" in times)
        assertEquals(0, siteTimeMs(times, "a.com", later))
    }

    @Test
    fun `recent sites list uncategorised ones first, then the most used`() {
        val defs = assignSiteCategory(Entertainment(), "news.com", AppCategory.VIDEO)
        var times = addSiteTime(emptyMap(), "news.com", t0, 9 * 60_000L)
        times = addSiteTime(times, "a.com", t0, 60_000L)
        times = addSiteTime(times, "b.com", t0, 3 * 60_000L)
        times = addSiteTime(times, "blip.com", t0, 10_000L)
        assertEquals(listOf("b.com", "a.com", "news.com"), recentSites(times, t0, defs).map { it.site })
    }

    @Test
    fun `address bar hosts become sites`() {
        assertEquals("youtube.com", siteOfHost("www.YouTube.com."))
        assertEquals("youtube.com", siteOfHost("m.youtube.com"))
        assertEquals("music.youtube.com", siteOfHost("music.youtube.com"))
    }
}

package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SiteVisitsTest {
    private val t0 = 1_800_000_000_000L

    @Test
    fun `only a site's own address counts as a visit`() {
        assertEquals("example.com", visitedSite("www.example.com"))
        assertEquals("example.com", visitedSite("m.example.com."))
        assertEquals("bbc.co.uk", visitedSite("www.bbc.co.uk"))
        assertNull(visitedSite("api.example.com"))
        assertNull(visitedSite("fonts.gstatic.com"))
        assertNull(visitedSite("doubleclick.net"))
        assertNull(visitedSite("localhost"))
    }

    @Test
    fun `visits are counted once per slot and forgotten after a day`() {
        var visits = addVisit(emptyMap(), "a.com", t0)
        visits = addVisit(visits, "a.com", t0 + 60_000)
        assertEquals(1, visits.getValue("a.com").size)
        visits = addVisit(visits, "a.com", t0 + VISIT_BUCKET_MS)
        assertEquals(2, visits.getValue("a.com").size)
        val later = addVisit(visits, "b.com", t0 + VISIT_WINDOW_MS + 2 * VISIT_BUCKET_MS)
        assertFalse("a.com" in later)
    }

    @Test
    fun `a site you keep visiting must be sorted unless it already is or was snoozed`() {
        val defs = Entertainment()
        var visits = emptyMap<String, List<Long>>()
        repeat(VISITS_NEEDED - 1) { visits = addVisit(visits, "a.com", t0 + it * VISIT_BUCKET_MS) }
        val now = t0 + 3 * VISIT_BUCKET_MS
        assertFalse(siteNeedsCategory(visits, "a.com", now, defs, 0))
        visits = addVisit(visits, "a.com", t0 + 2 * VISIT_BUCKET_MS)
        assertTrue(siteNeedsCategory(visits, "a.com", now, defs, 0))
        assertFalse(siteNeedsCategory(visits, "a.com", now, defs, now + 1))
        assertFalse(siteNeedsCategory(visits, "a.com", now, assignSiteCategory(defs, "a.com", AppCategory.VIDEO), 0))
    }
}

class SiteTimeTest {
    private val t0 = 1_800_000_000_000L

    @Test
    fun `five minutes in 24 hours needs a category until sorted or snoozed`() {
        var times = emptyMap<String, Map<Long, Long>>()
        times = addSiteTime(times, "a.com", t0, 3 * 60_000L)
        assertFalse(siteTimeNeedsCategory(times, "a.com", t0, Entertainment(), 0))
        times = addSiteTime(times, "a.com", t0 + SITE_TIME_SLOT_MS, 2 * 60_000L)
        assertEquals(5 * 60_000L, siteTimeMs(times, "a.com", t0 + SITE_TIME_SLOT_MS))
        assertTrue(siteTimeNeedsCategory(times, "a.com", t0 + SITE_TIME_SLOT_MS, Entertainment(), 0))
        assertFalse(siteTimeNeedsCategory(times, "a.com", t0 + SITE_TIME_SLOT_MS, Entertainment(), t0 + VISIT_WINDOW_MS))
        assertFalse(siteTimeNeedsCategory(times, "a.com", t0 + SITE_TIME_SLOT_MS, assignSiteCategory(Entertainment(), "a.com", AppCategory.VIDEO), 0))
    }

    @Test
    fun `time older than a day is forgotten`() {
        val times = addSiteTime(addSiteTime(emptyMap(), "a.com", t0, 6 * 60_000L), "b.com", t0 + VISIT_WINDOW_MS + 2 * SITE_TIME_SLOT_MS, 1_000)
        assertFalse("a.com" in times)
        assertEquals(0, siteTimeMs(times, "a.com", t0 + VISIT_WINDOW_MS + 2 * SITE_TIME_SLOT_MS))
    }
}

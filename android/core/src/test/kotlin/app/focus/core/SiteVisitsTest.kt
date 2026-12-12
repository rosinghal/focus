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

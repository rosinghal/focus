package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SitesTest {
    @Test
    fun browserBackgroundLookupsAreNotVisits() {
        val modes = listOf(Mode("work", "Work", ModeKind.ALLOW_ONLY, Entertainment(sites = setOf("google.com"))))
        val defs = Entertainment()
        for (host in listOf("safebrowsing.google.com", "client4.google.com", "clients2.google.com", "update.googleapis.com."))
            assertNull(siteOfferMode(host, modes, defs), host)
        assertEquals("work", siteOfferMode("mail.google.com", modes, defs)?.id)
        assertTrue(isBackgroundHost("safebrowsing.google.com"))
        assertFalse(isBackgroundHost("google.com"))
    }

    private val sites = setOf("youtube.com", "reddit.com")

    @Test
    fun `normalises what people type`() {
        assertEquals("youtube.com", normalizeSite("https://www.YouTube.com/watch?v=1"))
        assertEquals("youtube.com", normalizeSite("  youtube.com "))
        assertEquals("m.youtube.com", normalizeSite("m.youtube.com/feed"))
        assertNull(normalizeSite("not a site"))
        assertNull(normalizeSite("localhost"))
        assertNull(normalizeSite(""))
    }

    @Test
    fun `reads the host from address bar text`() {
        assertEquals("youtube.com", hostOf("youtube.com"))
        assertEquals("www.youtube.com", hostOf("https://www.youtube.com/watch?v=abc"))
        assertEquals("example.com", hostOf("example.com:8080/path"))
        assertNull(hostOf("how to cook rice"))
        assertNull(hostOf("Search or type web address"))
    }

    @Test
    fun `a site list covers subdomains but not look-alikes`() {
        assertTrue(siteMatches("youtube.com", sites))
        assertTrue(siteMatches("m.youtube.com", sites))
        assertTrue(siteMatches("www.reddit.com", sites))
        assertFalse(siteMatches("notyoutube.com", sites))
        assertFalse(siteMatches("youtube.com.evil.io", sites))
    }

    @Test
    fun `blocked sites get the offer and other pages are left alone without a session`() {
        assertEquals(Verdict.OFFER, siteVerdict("youtube.com/watch", sites, nowMs = 10, sessionUntil = 0))
        assertEquals(Verdict.ALLOW, siteVerdict("wikipedia.org", sites, nowMs = 10, sessionUntil = 0))
        assertEquals(Verdict.ALLOW, siteVerdict(null, sites, nowMs = 10, sessionUntil = 0))
    }

    @Test
    fun `during a session only the listed sites open`() {
        assertEquals(Verdict.ALLOW, siteVerdict("youtube.com", sites, nowMs = 10, sessionUntil = 20))
        assertEquals(Verdict.NOTICE, siteVerdict("wikipedia.org", sites, nowMs = 10, sessionUntil = 20))
        assertEquals(Verdict.ALLOW, siteVerdict("Search or type web address", sites, nowMs = 10, sessionUntil = 20))
        assertEquals(Verdict.OFFER, siteVerdict("youtube.com", sites, nowMs = 20, sessionUntil = 20))
    }
}

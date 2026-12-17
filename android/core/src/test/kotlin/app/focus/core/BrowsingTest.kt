package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowsingTest {
    @Test
    fun `browsers are the apps in the Browsers category, your changes included`() {
        val apps = listOf(InstalledApp("chrome", AppCategory.BROWSERS), InstalledApp("odd", AppCategory.UTILITIES), InstalledApp("game", AppCategory.GAMES))
        val defs = Entertainment(categoryOverrides = mapOf("odd" to AppCategory.BROWSERS, "chrome" to AppCategory.SOCIAL))
        assertEquals(setOf("odd"), browsersIn(apps, defs))
        assertEquals(setOf("chrome"), browsersIn(apps, Entertainment()))
    }

    @Test
    fun `the VPN stays up briefly after a browser leaves the front`() {
        assertFalse(vpnWanted(0, 1_000))
        assertTrue(vpnWanted(10_000, 10_000 + VPN_GRACE_MS))
        assertFalse(vpnWanted(10_000, 10_001 + VPN_GRACE_MS))
    }

    @Test
    fun `only the site in the address bar is refused`() {
        val blocked = setOf("youtube.com", "reddit.com")
        assertEquals("youtube.com", blockedEntryFor("www.youtube.com", blocked))
        assertEquals("youtube.com", blockedEntryFor("m.youtube.com.", blocked))
        assertNull(blockedEntryFor("blog.example.com", blocked))
        val seen = blockedEntryFor("m.youtube.com", blocked)
        assertTrue(refusesLookup("www.youtube.com", seen))
        assertTrue(refusesLookup("youtube.com.", seen))
        assertFalse(refusesLookup("i.ytimg.com", seen))
        assertFalse(refusesLookup("reddit.com", seen))
        assertFalse(refusesLookup("www.youtube.com", null))
    }

    @Test
    fun `incognito and private tabs are recognised from browser labels`() {
        assertTrue(isPrivateLabel("com.android.chrome:id/location_bar_incognito_badge"))
        assertTrue(isPrivateLabel("Incognito mode"))
        assertTrue(isPrivateLabel("New incognito tab"))
        assertTrue(isPrivateLabel("Private browsing"))
        assertTrue(isPrivateLabel("org.mozilla.firefox:id/private_browsing_button"))
        assertTrue(isPrivateLabel("InPrivate"))
        assertTrue(isPrivateLabel("Secret mode"))
        assertFalse(isPrivateLabel("Privacy and security"))
        assertFalse(isPrivateLabel("com.android.chrome:id/url_bar"))
    }

    @Test
    fun `without the address bar, a blocked site opened after a quiet gap is the page you see`() {
        val blocked = setOf("x.com")
        val t0 = 1_000_000L
        val opened = guessAfterLookup(LookupGuess(), "x.com", blocked, t0)
        assertEquals("x.com", opened.seen)
        assertTrue(refusesLookup("api.x.com", opened.seen))
        val stillThere = guessAfterLookup(opened, "abs.twimg.com", blocked, t0 + 200)
        assertEquals("x.com", stillThere.seen)
        val elsewhere = guessAfterLookup(stillThere, "news.example.org", blocked, t0 + 200 + BURST_GAP_MS)
        assertNull(elsewhere.seen)
    }

    @Test
    fun `a blocked site embedded in another page is not the page you see`() {
        val blocked = setOf("youtube.com")
        val t0 = 1_000_000L
        val blog = guessAfterLookup(LookupGuess(), "blog.example.org", blocked, t0)
        val embed = guessAfterLookup(blog, "www.youtube.com", blocked, t0 + 300)
        assertNull(embed.seen)
        assertFalse(refusesLookup("www.youtube.com", embed.seen))
        val subdomainAlone = guessAfterLookup(LookupGuess(), "i.youtube.com", blocked, t0 + 10_000)
        assertNull(subdomainAlone.seen)
    }

    @Test
    fun `browser background lookups neither open a page nor end a quiet gap`() {
        val blocked = setOf("x.com")
        val t0 = 1_000_000L
        val typing = guessAfterLookup(LookupGuess(), "clients1.google.com", blocked, t0)
        assertEquals(0L, typing.lastLookupAtMs)
        assertEquals("x.com", guessAfterLookup(typing, "www.x.com", blocked, t0 + 100).seen)
        assertTrue(isBackgroundHost("safebrowsing.googleapis.com."))
        assertFalse(isBackgroundHost("google.com"))
    }
}

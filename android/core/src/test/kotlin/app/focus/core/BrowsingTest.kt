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
}

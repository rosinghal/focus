package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ChangelogTest {
    private val text = """
        # Changelog

        Intro text.

        ## [1.2.0] - 2026-01-02

        ### Added

        - Android: a **bold** `thing`
          that wraps.
        - Second [link](https://x.y) item.

        ### Fixed

        - A fix.

        ## [1.1.0] - 2026-01-01

        ### Changed

        - Old change.
    """.trimIndent()

    @Test
    fun `reads versions, sections and bullets as plain text`() {
        val entries = parseChangelog(text)
        assertEquals(listOf("1.2.0", "1.1.0"), entries.map { it.version })
        assertEquals("2026-01-02", entries[0].date)
        assertEquals(listOf("Added", "Fixed"), entries[0].sections.map { it.title })
        assertEquals(listOf("Android: a bold thing that wraps.", "Second link item."), entries[0].sections[0].items)
        assertEquals(listOf("Old change."), entries[1].sections.single().items)
    }

    @Test
    fun `an empty or unrelated text has no entries`() {
        assertEquals(emptyList(), parseChangelog(""))
        assertEquals(emptyList(), parseChangelog("# Title\n\nOnly intro"))
    }
}

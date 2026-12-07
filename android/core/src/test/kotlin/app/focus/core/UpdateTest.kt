package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateTest {
    private fun release(tag: String, apk: Boolean = true) = Release(tag, if (apk) "https://x/$tag.apk" else null)

    @Test
    fun `reads a tag as the Android version code`() {
        assertEquals(14_202, versionCode("v1.42.2"))
        assertEquals(14_202, versionCode("1.42.2"))
        assertNull(versionCode("v1.42"))
        assertNull(versionCode("nightly"))
    }

    @Test
    fun `picks the highest newer release even when listed out of order`() {
        val releases = listOf(release("v1.42.2"), release("v1.43.1"), release("v1.43.0"))
        assertEquals("v1.43.1", newestUpdate(14_202, releases)?.tag)
    }

    @Test
    fun `ignores releases without an apk, older ones and bad tags`() {
        val releases = listOf(release("v1.44.0", apk = false), release("v1.42.2"), release("v1.41.0"), release("beta"))
        assertNull(newestUpdate(14_202, releases))
    }

    @Test
    fun `compares numbers rather than text`() {
        assertEquals("v1.100.0", newestUpdate(14_202, listOf(release("v1.9.0"), release("v1.100.0")))?.tag)
    }
}

package io.app.enclose.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ENC-SEC-002: which shared uris Enclose will open as a track. */
class IncomingTrackTest {

    private val own = "io.app.enclose.fileprovider"

    private fun accepts(scheme: String?, authority: String?) = IncomingTrack.isAcceptable(scheme, authority, own)

    @Test
    fun `a track from another app's provider is accepted`() {
        assertTrue(accepts("content", "com.sec.android.app.shealth.fileprovider"))
        assertTrue(accepts("CONTENT", "com.android.providers.downloads.documents"))
    }

    @Test
    fun `a file path is refused - it would be read with Enclose's own permissions`() {
        assertFalse(accepts("file", null))
        assertFalse(accepts("file", ""))
    }

    @Test
    fun `Enclose's own provider is refused`() {
        assertFalse(accepts("content", own))
        assertFalse(accepts("content", own.uppercase()))
    }

    @Test
    fun `anything else is refused`() {
        listOf("http", "https", "enclose", "", null).forEach { assertFalse("$it", accepts(it, "host")) }
        assertFalse(accepts("content", null))
        assertFalse(accepts("content", " "))
    }
}

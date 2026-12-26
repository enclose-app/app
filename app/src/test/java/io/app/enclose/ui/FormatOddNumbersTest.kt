package io.app.enclose.ui

import io.app.enclose.geo.LatLng
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A number that can't be shown nicely must still be shown: these run on every screen. */
@RunWith(RobolectricTestRunner::class)
class FormatOddNumbersTest {

    private val res get() = RuntimeEnvironment.getApplication().resources
    private val before = Locale.getDefault()

    @After
    fun restore() = Locale.setDefault(before)

    private val odd = listOf(
        0.0, -0.0, 0.4, 0.5, 999.4, 999.5, 1000.0, 999_999.6, 1_000_000.0, 1e12, 1e300, -5.0,
        Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE,
    )

    @Test
    fun `no number crashes a formatter, in any language`() {
        for (language in listOf("en", "el", "de", "ar", "hi", "tr")) {
            Locale.setDefault(Locale.forLanguageTag(language))
            for (n in odd) {
                for (text in listOf(
                    res.formatArea(n), res.formatDistance(n), res.formatClimb(n), res.formatPercent(n),
                    res.formatCoordinates(LatLng(n, n)), res.formatPace(n, 60_000L), res.formatPace(1_000.0, n.toLong()),
                    res.formatFileSize(n.toLong()), formatElapsed(n.toLong()), res.formatDate(n.toLong()),
                    res.formatRelativeDay(n.toLong()),
                )) assertTrue("$language $n", text.isNotBlank())
            }
        }
        hexColor("not a colour")
    }

    @Test
    fun `figures read the way a walker expects`() {
        Locale.setDefault(Locale.US)
        assertEquals("840 m²", res.formatArea(840.2))
        assertEquals("1.24 km²", res.formatArea(1_240_000.0))
        assertEquals("840 m", res.formatDistance(840.2))
        assertEquals("1.24 km", res.formatDistance(1_240.0))
        assertEquals("1:02:03", formatElapsed(3_723_000L))
        assertEquals("12:30 /km", res.formatPace(1_000.0, 750_000L))
        // 59.6 seconds rounds into the next minute, never to "4:60".
        assertEquals("5:00 /km", res.formatPace(1_000.0, 299_600L))
    }
}

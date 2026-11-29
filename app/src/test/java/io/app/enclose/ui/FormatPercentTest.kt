package io.app.enclose.ui

import io.app.enclose.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** ENC-UX-002: a coverage figure never says more of the city is claimed than is. */
class FormatPercentTest {

    private fun text(percent: Double, locale: Locale = Locale.US) = percentNumber(percent, locale)

    @Test
    fun `almost all of a city is not all of it`() {
        assertEquals(PercentNumber("99"), text(99.6))
        assertEquals(PercentNumber("99"), text(99.99))
    }

    @Test
    fun `a whole city, give or take floating point, is 100`() {
        assertEquals(PercentNumber("100"), text(100.0))
        assertEquals(PercentNumber("100"), text(99.99999))
        assertEquals(PercentNumber("100"), text(100.4))
    }

    @Test
    fun `precision grows as the share shrinks, always rounding down`() {
        assertEquals(PercentNumber("34"), text(34.9))
        assertEquals(PercentNumber("3.4"), text(3.49))
        assertEquals(PercentNumber("0.56"), text(0.569))
        assertEquals(PercentNumber("9.9"), text(9.99))
    }

    @Test
    fun `a share too small to show is less than the smallest step`() {
        assertEquals(PercentNumber("0.01", below = true), text(0.004))
        assertEquals(PercentNumber("0"), text(0.0))
    }

    @Test
    fun `the number follows the locale`() {
        assertEquals(PercentNumber("3,4"), text(3.49, Locale.GERMANY))
    }

    @Test
    fun `the estimate note says what would fix it`() {
        assertEquals(R.string.coverage_estimate_note_off, estimateNote(outlinesOn = false))
        assertEquals(R.string.coverage_estimate_note, estimateNote(outlinesOn = true))
    }
}

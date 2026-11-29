package io.app.enclose.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadableRowsTest {

    @Test
    fun `a row that throws is left out and the rest are kept`() {
        val skipped = mutableListOf<Throwable>()

        val read = listOf("1", "x", "3").readable("row", onSkip = { skipped += it }) { it.toInt() }

        assertEquals(listOf(1, 3), read)
        assertEquals(1, skipped.size)
    }

    @Test
    fun `nothing is skipped when every row reads`() {
        val read = listOf("1", "2").readable("row", onSkip = { error("unexpected") }) { it.toInt() }

        assertEquals(listOf(1, 2), read)
    }
}

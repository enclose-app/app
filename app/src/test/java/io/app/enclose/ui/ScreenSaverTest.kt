package io.app.enclose.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test

/** The city map survives process death with every name its city goes by. */
class ScreenSaverTest {

    private val scope = SaverScope { true }

    private fun roundTrip(screen: Screen): Screen? {
        val saved = with(ScreenSaver) { scope.save(screen) }!!
        return ScreenSaver.restore(saved)
    }

    @Test
    fun `a city map keeps all its names`() {
        val screen = Screen.CityMap("Strovolos", listOf("Strovolos", "Στρόβολος"))

        assertEquals(screen, roundTrip(screen))
    }

    @Test
    fun `a city map saved before names were kept restores with its own name`() {
        assertEquals(Screen.CityMap("Strovolos"), ScreenSaver.restore(listOf("city_map", "Strovolos")))
    }
}

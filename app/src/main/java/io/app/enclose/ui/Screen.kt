package io.app.enclose.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * The set of top-level destinations. Navigation is a plain state switch in
 * [io.app.enclose.MainActivity] (no navigation library) — add a destination by
 * adding a case here, a branch to the when() in MainActivity, and an entry to
 * [ScreenSaver].
 */
sealed interface Screen {
    data object Map : Screen
    data object Profile : Screen
    data class TerritoryDetail(val id: String) : Screen

    /** One city's coverage on a map, opened from the profile; back returns there. */
    /** [names]: every name the city's claims are filed under (see CityCoverage.names). */
    data class CityMap(val city: String, val names: List<String> = listOf(city)) : Screen
}

/**
 * Persists the current destination across rotation and process death. Without
 * it, turning the phone sideways on a territory dropped the user back on the map.
 */
val ScreenSaver: Saver<Screen, Any> = listSaver(
    save = { screen ->
        when (screen) {
            Screen.Map -> listOf(KEY_MAP)
            Screen.Profile -> listOf(KEY_PROFILE)
            is Screen.TerritoryDetail -> listOf(KEY_TERRITORY, screen.id)
            is Screen.CityMap -> listOf(KEY_CITY_MAP, screen.city, screen.names.joinToString(NAME_SEPARATOR))
        }
    },
    restore = { saved ->
        when (saved.firstOrNull()) {
            KEY_PROFILE -> Screen.Profile
            KEY_TERRITORY -> saved.getOrNull(1)?.let { Screen.TerritoryDetail(it) } ?: Screen.Map
            KEY_CITY_MAP -> (saved.getOrNull(1) as? String)?.let { city ->
                val names = (saved.getOrNull(2) as? String)?.split(NAME_SEPARATOR)?.filter { it.isNotEmpty() }
                Screen.CityMap(city, names?.ifEmpty { null } ?: listOf(city))
            } ?: Screen.Profile
            else -> Screen.Map
        }
    },
)

private const val KEY_MAP = "map"
private const val KEY_PROFILE = "profile"
private const val KEY_TERRITORY = "territory"
private const val KEY_CITY_MAP = "city_map"

/** Unit separator: can't appear in a place name, so the names split back exactly. */
private const val NAME_SEPARATOR = "\u001F"

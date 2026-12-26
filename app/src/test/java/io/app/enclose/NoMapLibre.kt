package io.app.enclose

import android.content.Context
import org.maplibre.android.MapLibre
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * MapLibre without its native library, which only exists for phones, so
 * [EncloseApp] can start in a unit test. Use with
 * `instrumentedPackages = ["org.maplibre.android"]`.
 */
@Implements(MapLibre::class)
class NoMapLibre {
    companion object {
        @JvmStatic
        @Implementation
        @Suppress("UNUSED_PARAMETER")
        fun getInstance(context: Context): MapLibre? = null
    }
}

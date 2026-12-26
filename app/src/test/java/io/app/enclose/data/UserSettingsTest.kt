package io.app.enclose.data

import android.content.Context
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class UserSettingsTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    /** Every value away from its default, so a setting left out of the copy shows. */
    private val chosen = SettingsSnapshot(
        seenIntro = true, activityTypeName = "WALK", basemapStyleName = "DARK", territorySortName = "NAME",
        testMode = true, snapToPaths = true, cityOutlines = true, panelCollapsed = true, floatingWindow = true,
        offlineStyleUrl = "https://example.org/style", offlinePixelRatio = 2.5f,
        camera = MapCamera(35.5, 33.25, 14.5, 90.0, 30.0), home = LatLng(35.1450123456789, 33.3400987654321),
    )

    @Test
    fun `every setting survives a snapshot, a wipe and a restore`() {
        val defaults = SettingsSnapshot()
        for (field in SettingsSnapshot::class.java.declaredFields.filter { !it.isSynthetic && !java.lang.reflect.Modifier.isStatic(it.modifiers) }) {
            field.isAccessible = true
            assertTrue("give '${field.name}' a value of its own here", field.get(chosen) != field.get(defaults))
        }
        UserSettings(context).restore(chosen)
        assertEquals(chosen, UserSettings(context).snapshot())
    }

    @Test
    fun `an untouched phone has the defaults`() {
        assertEquals(SettingsSnapshot(), UserSettings(context).snapshot())
    }

    @Test
    fun `half a position is no position`() {
        val settings = UserSettings(context)
        settings.home = LatLng(1.0, 2.0)
        settings.camera = MapCamera(1.0, 2.0, 3.0)
        val prefs = context.getSharedPreferences("enclose_ui", Context.MODE_PRIVATE)
        prefs.edit().apply { prefs.all.keys.filter { it.contains("lng", true) }.forEach { remove(it) } }.commit()
        assertNull(settings.home)
        assertNull(settings.camera)
    }

    @Test
    fun `demo mode gives the real map back where it was`() {
        val settings = UserSettings(context)
        settings.camera = MapCamera(35.5, 33.25, 14.5)
        DemoMode.set(context, true, settings)
        assertEquals("enclose-demo.db", DemoMode.databaseName(context))
        DemoMode.set(context, true, settings) // twice must not save the demo's own camera as the real one
        DemoMode.set(context, false, settings)
        assertEquals("enclose.db", DemoMode.databaseName(context))
        assertEquals(MapCamera(35.5, 33.25, 14.5), settings.camera)
    }
}

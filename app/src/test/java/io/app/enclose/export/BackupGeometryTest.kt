package io.app.enclose.export

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupGeometryTest {

    @Test
    fun `points as the database writes them are readable`() {
        assertTrue(BackupGeometry.isPoints("""[{"lat":35.15,"lng":33.34},{"lat":-35,"lng":-180}]"""))
        assertTrue(BackupGeometry.isPoints("[]"))
    }

    @Test
    fun `anything org-json would throw on is not`() {
        listOf(
            "",
            "x",
            "{}",
            "[1]",
            "[{\"lat\":1}]",
            "[{\"lat\":\"1\",\"lng\":2}]",
            "[{\"lat\":null,\"lng\":2}]",
        ).forEach { assertFalse(it, BackupGeometry.isPoints(it)) }
    }

    @Test
    fun `out of range coordinates are not readable`() {
        assertFalse(BackupGeometry.isPoints("""[{"lat":90.5,"lng":0}]"""))
        assertFalse(BackupGeometry.isPoints("""[{"lat":0,"lng":180.5}]"""))
    }

    @Test
    fun `polygons are lists of rings of points`() {
        assertTrue(BackupGeometry.isPolygons("""[[[{"lat":1,"lng":2}]],[]]"""))
        assertTrue(BackupGeometry.isPolygons("[]"))
        assertFalse(BackupGeometry.isPolygons("""[[{"lat":1,"lng":2}]]"""))
        assertFalse(BackupGeometry.isPolygons(""))
    }
}

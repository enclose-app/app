package io.app.enclose.data

import io.app.enclose.geo.LatLng
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The outline cache on disk: round trips, old files, damage (ENC-REL-005). */
class FileBoundaryStoreTest {

    private val dir: File = Files.createTempDirectory("boundaries").toFile()
    private val store = FileBoundaryStore(dir)
    private val outline = CityOutline(
        listOf(listOf(listOf(LatLng(35.10, 33.30), LatLng(35.10, 33.36), LatLng(35.15, 33.36)))),
        placeId = "relation/2307",
    )

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun `an outline comes back as it was written`() {
        store.write("Strovolos", "Cyprus", StoredOutline(outline, fetchedAt = 42))

        assertEquals(StoredOutline(outline, 42), store.read("strovolos", " cyprus"))
    }

    @Test
    fun `no outline is remembered as none`() {
        store.write("Nowhere", "", StoredOutline(null, fetchedAt = 7))

        assertEquals(StoredOutline(null, 7), store.read("Nowhere", ""))
    }

    @Test
    fun `nothing written reads as nothing, a damaged file too`() {
        assertNull(store.read("Strovolos", "Cyprus"))

        dir.mkdirs()
        File(dir, "${FileBoundaryStore.key("Strovolos", "Cyprus")}.json").writeText("{\"geometry\":")

        assertNull(store.read("Strovolos", "Cyprus"))
    }

    @Test
    fun `a file from before place ids reads as expired, outline still usable`() {
        store.write("Strovolos", "Cyprus", StoredOutline(outline, fetchedAt = 42))
        val file = File(dir, "${FileBoundaryStore.key("Strovolos", "Cyprus")}.json")
        file.writeText(file.readText().replace("\"placeId\":\"relation/2307\",", ""))

        val read = store.read("Strovolos", "Cyprus")!!

        assertEquals(0L, read.fetchedAt)
        assertEquals(outline.polygons, read.outline!!.polygons)
        assertNull(read.outline!!.placeId)
    }

    @Test
    fun `writing leaves no temporary file behind`() {
        store.write("Strovolos", "Cyprus", StoredOutline(outline, fetchedAt = 42))

        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}

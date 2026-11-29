package io.app.enclose.data

import io.app.enclose.export.Json
import io.app.enclose.export.asObject
import java.io.File
import java.security.MessageDigest

/** One city's cached answer: its outline, or [outline] null for "none". */
data class StoredOutline(val outline: CityOutline?, val fetchedAt: Long)

/** Where [CityBoundaries] keeps what it has looked up. */
interface BoundaryStore {
    fun read(city: String, country: String): StoredOutline?
    fun write(city: String, country: String, stored: StoredOutline)
}

/**
 * One GeoJSON file per city under [dir] — reference data that can always be
 * fetched again, so not Room and not in Auto Backup. Plain `java.io` and the
 * hand-rolled [Json], so it is tested on the JVM against a temporary folder.
 */
class FileBoundaryStore(private val dir: File) : BoundaryStore {

    override fun read(city: String, country: String): StoredOutline? {
        val file = file(city, country)
        if (!file.exists()) return null
        val obj = runCatching { Json.parse(file.readText()).asObject() }.getOrNull() ?: return null
        val polygons = CityBoundary.parseGeometry(obj["geometry"].asObject())
        val placeId = obj["placeId"] as? String
        // Files from before place ids were kept say nothing of which place the
        // outline is. Read as long expired, so the next allowed lookup learns it
        // (see Coverage.byCity); until then the outline is still used.
        val fetchedAt = if ("placeId" !in obj) 0L else (obj["fetchedAt"] as? Number)?.toLong() ?: 0L
        return StoredOutline(polygons?.let { CityOutline(it, placeId) }, fetchedAt)
    }

    /**
     * Written to a temporary file and renamed into place, so a process killed
     * mid-write leaves the old answer, not half a new one.
     */
    override fun write(city: String, country: String, stored: StoredOutline) {
        dir.mkdirs()
        val body = mapOf(
            "fetchedAt" to stored.fetchedAt,
            "placeId" to stored.outline?.placeId,
            "geometry" to stored.outline?.polygons?.let(CityBoundary::toGeoJson),
        )
        val target = file(city, country)
        val temp = File(dir, "${target.name}.tmp")
        temp.writeText(Json.write(body))
        if (!temp.renameTo(target)) {
            temp.delete()
            error("Couldn't move ${temp.name} into place")
        }
    }

    private fun file(city: String, country: String): File = File(dir, "${key(city, country)}.json")

    companion object {
        /** Case- and space-insensitive, and a hash, so no name ever becomes a path. */
        fun key(city: String, country: String): String {
            val text = "${city.trim().lowercase()}|${country.trim().lowercase()}"
            return MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }
}

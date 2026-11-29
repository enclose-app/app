package io.app.enclose.export

/**
 * Checks the geometry a backup carries before any of it reaches the database.
 *
 * A backup keeps each shape as a JSON *string* inside the file (see [Backup]),
 * so parsing the envelope says nothing about whether the shapes inside it are
 * readable. They are read with `org.json` every time the claims are shown, and
 * that read throws on anything malformed — inside the Flow every screen
 * collects, so one damaged row restored is a crash on every launch, with
 * "clear storage" the only way out. Each shape is checked here instead, with
 * the same parser the rest of the file goes through.
 *
 * Pure, so it is unit tested alongside [Backup].
 */
internal object BackupGeometry {

    /**
     * True when [json] is a list of `{lat, lng}` points, every one a number in
     * range. Only readability is judged: how many points a shape needs is the
     * business of the code that draws and measures it.
     */
    fun isPoints(json: String): Boolean {
        val points = parse(json) as? List<*> ?: return false
        return points.all(::isPoint)
    }

    /** True when [json] is a list of polygons, each a list of rings of points. */
    fun isPolygons(json: String): Boolean {
        val polygons = parse(json) as? List<*> ?: return false
        return polygons.all { polygon ->
            polygon is List<*> && polygon.all { ring -> ring is List<*> && ring.all(::isPoint) }
        }
    }

    private fun parse(json: String): Any? = runCatching { Json.parse(json) }.getOrNull()

    private fun isPoint(value: Any?): Boolean {
        val point = value.asObject() ?: return false
        val lat = (point["lat"] as? Number)?.toDouble() ?: return false
        val lng = (point["lng"] as? Number)?.toDouble() ?: return false
        return lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
    }
}

package io.app.enclose.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File

/**
 * A database file as an older version of the app left it, built from the schema
 * Room exported for that version (`app/schemas`), so migrations are tested
 * against what is really on people's phones.
 */
internal object OldDatabase {

    private val schemaDir = File(
        checkNotNull(System.getProperty("enclose.schemas")) { "enclose.schemas isn't set" },
        "io.app.enclose.data.EncloseDatabase",
    )

    /** Versions with an exported schema, oldest first. */
    val versions: List<Int> =
        schemaDir.listFiles().orEmpty().mapNotNull { it.nameWithoutExtension.toIntOrNull() }.sorted()

    /** The columns of [table] at [version], or none when it didn't exist yet. */
    fun columns(version: Int, table: String): Set<String> {
        val entities = schema(version).getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") != table) continue
            val fields = entity.getJSONArray("fields")
            return (0 until fields.length())
                .map { fields.getJSONObject(it).getString("columnName") }.toSet()
        }
        return emptySet()
    }

    /** Creates [name] at [version] and lets [fill] put rows in it. */
    fun create(context: Context, name: String, version: Int, fill: (SQLiteDatabase) -> Unit) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val database = schema(version)
            val entities = database.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    db.execSQL(
                        indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table),
                    )
                }
            }
            val setup = database.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            fill(db)
            db.version = version
        }
    }

    /**
     * Inserts [values], keeping only the columns [table] had at [version], and
     * failing loudly if SQLite refuses the row.
     */
    fun insert(db: SQLiteDatabase, version: Int, table: String, values: Map<String, Any?>) {
        val known = columns(version, table)
        if (known.isEmpty()) return
        val row = ContentValues()
        values.filterKeys { it in known }.forEach { (key, value) ->
            when (value) {
                null -> row.putNull(key)
                is String -> row.put(key, value)
                is Long -> row.put(key, value)
                is Int -> row.put(key, value)
                is Double -> row.put(key, value)
                is Boolean -> row.put(key, if (value) 1 else 0)
                else -> error("no column type for $value")
            }
        }
        db.insertOrThrow(table, null, row)
    }

    private fun schema(version: Int): JSONObject =
        JSONObject(File(schemaDir, "$version.json").readText()).getJSONObject("database")
}

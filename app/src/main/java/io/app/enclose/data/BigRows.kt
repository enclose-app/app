package io.app.enclose.data

import android.database.AbstractWindowedCursor
import android.database.Cursor
import android.database.CursorWindow
import android.os.CancellationSignal
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/**
 * Lets a row be read however long the route in it is.
 *
 * Android reads query results through a window of 2 MB and throws
 * `SQLiteBlobTooBigException` on a row that doesn't fit. A route is one row, as
 * JSON text and stored more than once, so some 20,000 points are enough — a long
 * ride imported from a GPX file. The write succeeds and every read after it
 * throws, inside the Flow every screen collects: one such claim crashed the app
 * on every launch and took every other claim off the map with it.
 *
 * The window is only as much address space; memory is used as rows fill it.
 */
internal class BigRowsOpenHelperFactory(
    private val delegate: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory(),
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        BigRowsOpenHelper(delegate.create(configuration))
}

private class BigRowsOpenHelper(
    private val delegate: SupportSQLiteOpenHelper,
) : SupportSQLiteOpenHelper by delegate {
    override val writableDatabase: SupportSQLiteDatabase get() = BigRowsDatabase(delegate.writableDatabase)
    override val readableDatabase: SupportSQLiteDatabase get() = BigRowsDatabase(delegate.readableDatabase)
}

private class BigRowsDatabase(
    private val delegate: SupportSQLiteDatabase,
) : SupportSQLiteDatabase by delegate {
    override fun query(query: String): Cursor = delegate.query(query).withRoomForBigRows()

    override fun query(query: String, bindArgs: Array<out Any?>): Cursor =
        delegate.query(query, bindArgs).withRoomForBigRows()

    override fun query(query: SupportSQLiteQuery): Cursor = delegate.query(query).withRoomForBigRows()

    override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor =
        delegate.query(query, cancellationSignal).withRoomForBigRows()
}

/**
 * This cursor, reading through a window with room for the longest route the app
 * can take in (an 8 MB GPX file). Migrations call it themselves: they are handed
 * the database underneath [BigRowsDatabase].
 */
internal fun Cursor.withRoomForBigRows(): Cursor = apply {
    if (this is AbstractWindowedCursor) window = CursorWindow("enclose", WINDOW_BYTES)
}

private const val WINDOW_BYTES = 64L * 1024 * 1024

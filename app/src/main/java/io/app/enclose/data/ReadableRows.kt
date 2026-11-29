package io.app.enclose.data

import android.util.Log

/**
 * Each row [read] into its domain value, leaving out any that can't be.
 *
 * Geometry is stored as JSON text and parsed on every read, inside the Flows
 * every screen collects. One row that fails to parse — from a damaged backup,
 * a bad migration, a bug in some future writer — would otherwise throw there
 * and crash the app on every launch, with clearing its storage the only way
 * out. Leaving the row out keeps the app usable and every other claim on
 * screen; the row itself is untouched, so a fix can still recover it.
 *
 * [onSkip] hears each failure — a log line by default, a recorder in tests.
 */
internal inline fun <E, D> List<E>.readable(
    what: String,
    onSkip: (Throwable) -> Unit = { Log.w("ReadableRows", "Skipping a $what that can't be read", it) },
    read: (E) -> D,
): List<D> =
    mapNotNull { row -> runCatching { read(row) }.onFailure(onSkip).getOrNull() }

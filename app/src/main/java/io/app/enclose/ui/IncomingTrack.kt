package io.app.enclose.ui

/**
 * Which uris arriving from other apps Enclose will read as a track.
 *
 * `MainActivity` is exported, so any installed app can send it a share or an
 * "open with" naming any uri it likes, and Enclose opens that uri with its *own*
 * permissions. Only `content` uris are accepted: a provider hands over exactly
 * what the sending app may share, where a `file` path is read as Enclose and
 * can name Enclose's own private files. Enclose's own FileProvider is refused
 * for the same reason — nothing Enclose exported should come back in as input.
 *
 * Pure (strings, not `Uri`) so it is unit tested; what arrives is still only
 * imported after the user confirms it (see `MainActivity`).
 */
object IncomingTrack {

    fun isAcceptable(scheme: String?, authority: String?, ownFileProviderAuthority: String): Boolean =
        scheme.equals("content", ignoreCase = true) &&
            !authority.isNullOrBlank() &&
            !authority.equals(ownFileProviderAuthority, ignoreCase = true)
}

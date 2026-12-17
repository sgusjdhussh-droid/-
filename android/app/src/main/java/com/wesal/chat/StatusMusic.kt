package com.wesal.chat

/**
 * The song that rides along with a status.
 *
 * Wesal never touches the phone's music library: the track is picked
 * from Wesal's own search (iTunes / Deezer previews) and only the
 * rights-holder's own preview link travels inside the encrypted
 * status payload. The ♪ badge and the player panel are driven from
 * the metadata stored next to that link.
 */
data class StatusMusicBadge(
    val visible: Boolean,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val previewUrl: String,
    val durationMs: Long
) {
    /** One line for the badge: «title — artist». */
    fun label(): String =
        if (artist.isBlank()) title else "$title — $artist"
}

object StatusMusic {

    const val FALLBACK_TITLE = "أغنية الحالة"
    const val FALLBACK_ARTIST = "Wesal"

    /** The track of a status, or null when it has no music at all. */
    fun trackOf(content: StatusContent): MusicTrack? {
        val t = content.music
        if (t != null && t.previewUrl.isNotBlank()) return t
        if (content.musicUrl.isBlank()) return null
        // Older statuses only carried the bare preview link.
        return MusicTrack(
            trackId = 0L,
            title = FALLBACK_TITLE,
            artist = "",
            album = "",
            durationMs = 0L,
            artworkUrl = "",
            previewUrl = content.musicUrl,
            source = "itunes"
        )
    }

    fun hasMusic(content: StatusContent): Boolean = trackOf(content) != null

    fun badgeFor(content: StatusContent): StatusMusicBadge {
        val t = trackOf(content)
        if (t == null) {
            return StatusMusicBadge(false, "", "", "", "", 0L)
        }
        val title = t.title.trim().ifBlank { FALLBACK_TITLE }
        val artist = t.artist.trim().ifBlank { FALLBACK_ARTIST }
        return StatusMusicBadge(
            visible = true,
            title = title,
            artist = artist,
            artworkUrl = t.artworkUrl,
            previewUrl = t.previewUrl,
            durationMs = t.durationMs
        )
    }

    /**
     * How long a music status stays on screen: the preview length when
     * we know it, otherwise the usual 30 seconds.
     */
    fun dwellMs(content: StatusContent, fallbackMs: Long = 30_000L): Long {
        val t = trackOf(content) ?: return fallbackMs
        val d = t.durationMs
        return if (d in 1_000L..120_000L) d else fallbackMs
    }
}

/**
 * The open/closed rule of the status music panel.
 *
 * Tapping the music badge slides the controls in from the top;
 * closing the panel hides the controls but does not stop playback.
 * Kept as a tiny pure class so the open/closed rule is testable.
 */
class StatusMusicPanelState {
    var expanded: Boolean = false
        private set

    fun toggle(): Boolean {
        expanded = !expanded
        return expanded
    }

    fun open() {
        expanded = true
    }

    fun close() {
        expanded = false
    }
}

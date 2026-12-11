package com.wesal.chat

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Licensed, in-app avatar catalog. Made Good Designs documents these
 * DiceBear styles as CC0; its page does not expose a documented embed SDK/API.
 * The bytes are fetched from DiceBear's documented HTTP API and then stored
 * in Wesal, so profile rendering never depends on that remote URL.
 */
internal object DiceBearAvatarSource {
    data class Style(val slug: String, val label: String)

    val styles = listOf(
        Style("lorelei", "Lorelei"),
        Style("notionists", "Notionists"),
        Style("open-peeps", "Open Peeps"),
        Style("pixel-art", "Pixel Art"),
        Style("thumbs", "Thumbs"),
        Style("shapes", "Shapes"),
        Style("glass", "Glass"),
        Style("rings", "Rings"),
        Style("identicon", "Identicon")
    )

    fun imageUrl(style: String, seed: String): String? {
        if (styles.none { it.slug == style }) return null
        val encoded = URLEncoder.encode(seed, StandardCharsets.UTF_8.name())
        return "https://api.dicebear.com/11.x/$style/png?seed=$encoded&size=256"
    }
}

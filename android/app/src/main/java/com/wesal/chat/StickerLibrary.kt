package com.wesal.chat

import org.json.JSONObject

/**
 * One sound sticker. Built-ins carry only a [synthId] (the sound is
 * regenerated identically on every device — zero payload bytes);
 * user-created stickers carry their image + a small sound inline
 * (base64, capped at creation time) so they survive re-sends.
 */
data class SoundSticker(
    val id: String,
    val emoji: String,
    val name: String,
    val category: String,
    val synthId: String = "",
    val imageB64: String = "",
    val soundB64: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("emoji", emoji)
        put("name", name)
        put("category", category)
        put("synthId", synthId)
        put("imageB64", imageB64)
        put("soundB64", soundB64)
    }

    companion object {
        fun fromJson(o: JSONObject): SoundSticker = SoundSticker(
            id = o.optString("id"),
            emoji = o.optString("emoji"),
            name = o.optString("name"),
            category = o.optString("category"),
            synthId = o.optString("synthId"),
            imageB64 = o.optString("imageB64"),
            soundB64 = o.optString("soundB64")
        )
    }
}

object StickerLibrary {

    val categories = listOf("ضحك", "بكاء", "صدمة", "غضب", "حب", "رعب", "تصفيق", "ترحيب", "ميمز")

    val builtIns: List<SoundSticker> = listOf(
        SoundSticker("stk_laugh", "😂", "ضحكة", "ضحك", synthId = "laugh"),
        SoundSticker("stk_cry", "😢", "دمعة", "بكاء", synthId = "cry"),
        SoundSticker("stk_shock", "😱", "صدمة", "صدمة", synthId = "shock"),
        SoundSticker("stk_anger", "😡", "غضب", "غضب", synthId = "anger"),
        SoundSticker("stk_love", "😍", "حب", "حب", synthId = "love"),
        SoundSticker("stk_horror", "👻", "شبح", "رعب", synthId = "horror"),
        SoundSticker("stk_clap", "👏", "تصفيق", "تصفيق", synthId = "clap"),
        SoundSticker("stk_welcome", "🎉", "ترحيب", "ترحيب", synthId = "welcome"),
        SoundSticker("stk_meme", "🥁", "طبلة الميم", "ميمز", synthId = "drum")
    )

    fun builtIn(id: String): SoundSticker? = builtIns.firstOrNull { it.id == id }
}

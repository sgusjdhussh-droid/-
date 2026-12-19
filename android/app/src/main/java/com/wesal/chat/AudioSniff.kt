package com.wesal.chat

/**
 * Magic-byte check for downloaded audio. A download interrupted
 * mid-way (app killed, network drop) used to leave a partial file
 * in the cache that every player then rejected forever; only files
 * starting like real audio (MP3/AAC/WAV/OGG/FLAC) are trusted.
 */
fun isPlausibleAudio(header: ByteArray): Boolean {
    if (header.size < 4) return false
    fun ascii(from: Int, s: String): Boolean {
        if (header.size < from + s.length) return false
        for (i in s.indices) {
            if (header[from + i] != s[i].code.toByte()) return false
        }
        return true
    }
    return when {
        ascii(0, "ID3") -> true // MP3 with ID3 tag
        ascii(0, "RIFF") -> true // WAV
        ascii(0, "OggS") -> true // OGG
        ascii(0, "fLaC") -> true // FLAC
        ascii(4, "ftyp") -> true // M4A/MP4 audio
        header[0] == 0xFF.toByte() &&
            (header[1].toInt() and 0xE0) == 0xE0 -> true // MP3/AAC frame sync
        else -> false
    }
}

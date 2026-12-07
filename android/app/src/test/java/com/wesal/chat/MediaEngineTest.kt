package com.wesal.chat

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase-6 checks for the shared media engine pieces that run on the JVM. */
class MediaEngineTest {

    @Test
    fun synthWavHasValidHeader() {
        val wav = SoundSynth.wavBytes("laugh")
        assertTrue(wav.size > 1000)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }

    @Test
    fun synthIsDeterministicAcrossDevices() {
        // Both chat sides regenerate the identical bytes from the id alone.
        assertArrayEquals(SoundSynth.wavBytes("clap"), SoundSynth.wavBytes("clap"))
    }

    @Test
    fun synthEffectsDiffer() {
        assertNotEquals(
            SoundSynth.wavBytes("love").size,
            SoundSynth.wavBytes("horror").size
        )
    }

    @Test
    fun builtInPackCoversAllCategories() {
        val cats = StickerLibrary.builtIns.map { it.category }.toSet()
        for (expected in listOf("ضحك", "بكاء", "صدمة", "غضب", "حب", "رعب", "تصفيق", "ترحيب", "ميمز")) {
            assertTrue("missing category $expected", cats.contains(expected))
        }
        assertTrue(StickerLibrary.builtIns.all { it.synthId.isNotBlank() })
        assertTrue(StickerLibrary.builtIns.all { SoundSynth.effectIds.contains(it.synthId) })
    }
}

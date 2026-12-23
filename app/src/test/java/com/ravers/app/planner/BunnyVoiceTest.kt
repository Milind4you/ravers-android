package com.ravers.app.planner

import com.ravers.app.features.planner.BunnyModel
import com.ravers.app.features.planner.BunnyVoiceFile
import com.ravers.app.features.planner.BunnyWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** Rave Bunny's own voice. iPhone: BunnyVoiceTests.swift, with the same bunny_speech.tsv. */
class BunnyVoiceTest {
    private val words by lazy { BunnyWords(InflaterInputStream(File("src/main/assets/bunny/bunny_words.bin").inputStream(), Inflater(true)).use { it.readBytes() }) }

    @Test fun readsRepliesTheSameWayOnBothPhones() {
        val lines = File("src/test/resources/bunny_speech.tsv").readLines()
        assertEquals(12, lines.size)
        lines.forEach { val (text, sounds) = it.split('\t'); assertEquals(text, sounds, words.sounds(text)) }
    }

    @Test fun numbersAreSaidTheIndianWay() {
        assertEquals("one lakh twenty thousand five", BunnyWords.number(120_005))
        assertEquals("two crore", BunnyWords.number(20_000_000))
        assertEquals("nine hundred ninety nine", BunnyWords.number(999))
    }

    @Test fun longRepliesAreSplitAndNothingIsLost() {
        val sounds = words.sounds("Hi. " + "Basement is on in Pune on Wed, 23 Dec. ".repeat(6) + "techno ".repeat(120))
        val parts = BunnyWords.sentences(sounds)
        assertTrue(parts.size > 3 && parts.all { it.length <= 300 && BunnyWords.ids(it).size <= 512 })
        assertEquals(sounds.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        assertTrue(BunnyWords.sentences("").isEmpty())
    }

    @Test fun everySoundIsKnownToTheVoice() {
        val sounds = words.sounds("Hi, I'm Rave Bunny. Which measure of joy, though?")
        assertEquals(sounds.length + 2, BunnyWords.ids(sounds).size)
    }

    @Test fun onlyTheRealVoiceFileIsKept() {
        val f = File.createTempFile("voice", ".part")
        BunnyVoiceFile.save("bunny".byteInputStream(), f, "e9c43c5dcf143fdc4173b5a9d62dfabcd704d436aad8b2034df993f44ee49e2b")
        assertEquals("bunny", f.readText())
        assertThrows(IllegalStateException::class.java) { BunnyVoiceFile.save("other".byteInputStream(), f, "e9c43c5dcf143fdc4173b5a9d62dfabcd704d436aad8b2034df993f44ee49e2b") }
        assertThrows(IllegalStateException::class.java) { BunnyVoiceFile.save("bunny".byteInputStream(), f, "e9c43c5dcf143fdc4173b5a9d62dfabcd704d436aad8b2034df993f44ee49e2b") { false } }
        f.delete()
    }

    @Test fun silenceIsTrimmedAndLoudnessEvened() {
        val quiet = FloatArray(BunnyModel.RATE) + floatArrayOf(0.2f, -0.4f) + FloatArray(BunnyModel.RATE)
        val out = BunnyModel.tidy(quiet)
        assertTrue(out.size < BunnyModel.RATE / 2)
        assertEquals(-0.8f, out.min(), 0.001f)
        assertEquals(0, BunnyModel.tidy(FloatArray(100)).size)
    }
}

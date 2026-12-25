package com.example.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayMoodAndIntentTest {

    @Test
    fun parseDirectVoiceJournalCapture_extractsContentAndMood() {
        val intent = VoiceJournalIntentParser.parse(
            "Save this to my journal: I felt really grateful and energized after finishing the sprint today"
        )
        assertTrue(intent.isJournalCapture)
        assertFalse(intent.capturePreviousUtterance)
        assertEquals(
            "I felt really grateful and energized after finishing the sprint today",
            intent.content
        )
        assertEquals("Energized", intent.inferredMoodLabel)
        assertEquals(5, intent.inferredMoodScore)
    }

    @Test
    fun parseBackReferenceVoiceJournalCapture_flagsPreviousUtterance() {
        val intent = VoiceJournalIntentParser.parse("Hey save what I just said to my journal")
        assertTrue(intent.isJournalCapture)
        assertTrue(intent.capturePreviousUtterance)
    }

    @Test
    fun parseNormalConversation_isNotJournalCapture() {
        val intent = VoiceJournalIntentParser.parse("What do you think I should focus on this afternoon?")
        assertFalse(intent.isJournalCapture)
    }

    @Test
    fun detectStopConversationCommands() {
        assertTrue(VoiceJournalIntentParser.isStopConversationCommand("Stop listening"))
        assertTrue(VoiceJournalIntentParser.isStopConversationCommand("That's all."))
        assertFalse(VoiceJournalIntentParser.isStopConversationCommand("Tell me more about my goals"))
    }

    @Test
    fun inferOverlayMoodEmotion_mapsMoodLogsAndSpeechCorrectly() {
        assertEquals(OverlayMoodEmotion.RADIANT, OverlayMoodEmotion.fromMoodLog("Grateful", 5))
        assertEquals(OverlayMoodEmotion.SERENE, OverlayMoodEmotion.fromMoodLog("Calm & Grounded", 4))
        assertEquals(OverlayMoodEmotion.TENDER, OverlayMoodEmotion.fromMoodLog("Overwhelmed", 2))
        assertEquals(OverlayMoodEmotion.FIERY, OverlayMoodEmotion.fromMoodLog("Determined", 3))
        assertEquals(
            OverlayMoodEmotion.TENDER,
            OverlayMoodEmotion.fromSpokenText("I am feeling so stressed and exhausted right now")
        )
        assertEquals(
            OverlayMoodEmotion.RADIANT,
            OverlayMoodEmotion.fromSpokenText("We had an amazing breakthrough today!")
        )
    }

    @Test
    fun parseVoiceNoteAndMapSomaticCue() {
        assertEquals(
            "Sony Walkman sold for 650",
            VoiceJournalIntentParser.parseVoiceNoteCommand("Hey Grim voice note: Sony Walkman sold for 650")
        )
        assertEquals(
            "Inspect bezel before bidding",
            VoiceJournalIntentParser.parseVoiceNoteCommand("field note - Inspect bezel before bidding")
        )
        assertEquals(null, VoiceJournalIntentParser.parseVoiceNoteCommand("How are you today?"))

        assertEquals(
            OverlayMoodEmotion.RADIANT,
            OverlayMoodEmotion.fromSomaticCue(com.example.data.grim.GrimSomaticCue.BUY)
        )
        assertEquals(
            OverlayMoodEmotion.CURIOUS,
            OverlayMoodEmotion.fromSomaticCue(com.example.data.grim.GrimSomaticCue.NEGOTIATE)
        )
        assertEquals(
            OverlayMoodEmotion.CURIOUS,
            OverlayMoodEmotion.fromSomaticCue(com.example.data.grim.GrimSomaticCue.CAUTION)
        )
        assertEquals(
            OverlayMoodEmotion.FIERY,
            OverlayMoodEmotion.fromSomaticCue(com.example.data.grim.GrimSomaticCue.PASS)
        )
    }
}

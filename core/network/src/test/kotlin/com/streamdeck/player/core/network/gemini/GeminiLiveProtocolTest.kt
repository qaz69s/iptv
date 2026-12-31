package com.streamdeck.player.core.network.gemini

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GeminiLiveProtocolTest {
    @Test
    fun `setup carries model, translation config, transcription and voice`() {
        val setup = Json.parseToJsonElement(GeminiLiveProtocol.setupMessage("gemini-4-live-translate", "zh-Hans", "Charon")).jsonObject["setup"]!!.jsonObject
        assertEquals("models/gemini-4-live-translate", setup["model"]!!.jsonPrimitive.content)
        assertTrue(setup.containsKey("inputAudioTranscription"))
        assertTrue(setup.containsKey("outputAudioTranscription"))
        val gen = setup["generationConfig"]!!.jsonObject
        assertEquals("zh-Hans", gen["translationConfig"]!!.jsonObject["targetLanguageCode"]!!.jsonPrimitive.content)
        val voice = gen["speechConfig"]!!.jsonObject["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!.jsonObject["voiceName"]!!.jsonPrimitive.content
        assertEquals("Charon", voice)
    }

    @Test
    fun `no voice means no speechConfig (voice replication)`() {
        val setup = Json.parseToJsonElement(GeminiLiveProtocol.setupMessage("x", "zh-Hans", null)).jsonObject["setup"]!!.jsonObject
        assertFalse(setup["generationConfig"]!!.jsonObject.containsKey("speechConfig"))
    }

    @Test
    fun `audio message is little-endian base64 PCM`() {
        val msg = Json.parseToJsonElement(GeminiLiveProtocol.audioMessage(shortArrayOf(1, -2))).jsonObject
        val audio = msg["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        assertEquals("AQD+/w==", audio["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parses transcripts, audio and goAway`() {
        val events = GeminiLiveProtocol.parse(
            """{"serverContent":{"inputTranscription":{"text":"Hello","languageCode":"en"},"outputTranscription":{"text":"你好"},
               "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQD+/w=="}}]},"turnComplete":true}}""",
        )
        assertEquals(ServerEvent.InputText("Hello", "en"), events[0])
        assertEquals(ServerEvent.OutputText("你好"), events[1])
        assertEquals(4, (events[2] as ServerEvent.Audio).pcm.size)
        assertEquals(ServerEvent.TurnComplete, events[3])
        assertEquals(listOf(ServerEvent.GoAway(50_000)), GeminiLiveProtocol.parse("""{"goAway":{"timeLeft":"50s"}}"""))
        assertEquals(listOf(ServerEvent.SetupComplete), GeminiLiveProtocol.parse("""{"setupComplete":{}}"""))
        assertEquals(listOf(ServerEvent.Unknown), GeminiLiveProtocol.parse("not json"))
    }

    @Test
    fun `close reasons are classified`() {
        assertEquals(LiveFailure.InvalidKey, LiveFailure.fromClose(1007, "API key not valid. Please pass a valid API key."))
        assertEquals(LiveFailure.Inactivity, LiveFailure.fromClose(1008, "Session closed due to client inactivity."))
        assertTrue(LiveFailure.fromClose(1008, "models/foo is not found for API version v1beta") is LiveFailure.ModelUnavailable)
        assertNull(LiveFailure.fromClose(1000, ""))
        assertEquals(LiveFailure.Quota, LiveFailure.fromHttp(429, null))
    }

    @Test
    fun `key shapes`() {
        assertTrue(GeminiKeys.looksValid("AIzaSyA1234567890abcdefghijklmnopqrstu"))
        assertTrue(GeminiKeys.looksValid("AQ.Ab8RN6Kq1234567890abcdefgh"))
        assertFalse(GeminiKeys.looksValid("sk-123"))
        assertEquals("AIza…rstu", GeminiKeys.mask("AIzaSyA1234567890abcdefghijklmnopqrstu"))
    }
}

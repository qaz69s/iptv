package com.streamdeck.player.core.network.gemini

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Wire format of the Gemini Live API (`BidiGenerateContent` over WebSocket) as used for live speech-to-speech
 * translation. Source: https://ai.google.dev/gemini-api/docs/live-api/live-translate and
 * https://ai.google.dev/gemini-api/docs/live-api/get-started-websocket (fetched 2026-12-31).
 *
 * Pure Kotlin (kotlinx.serialization JSON tree, kotlin.io.encoding.Base64 — java.util.Base64 needs API 26) so it is
 * unit-testable on the JVM.
 */
@OptIn(ExperimentalEncodingApi::class)
object GeminiLiveProtocol {
    /** API-key endpoint; the key goes in the `key` query parameter (the app's log interceptor redacts `key=`). */
    const val ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    /** Input: raw 16-bit little-endian mono PCM at 16 kHz. */
    const val INPUT_SAMPLE_RATE = 16_000
    const val INPUT_MIME = "audio/pcm;rate=16000"

    /** Output: raw 16-bit little-endian mono PCM at 24 kHz. */
    const val OUTPUT_SAMPLE_RATE = 24_000

    /** The docs recommend 100 ms chunks: 1 600 samples = 3 200 bytes. */
    const val CHUNK_SAMPLES = INPUT_SAMPLE_RATE / 10

    private val json = Json { ignoreUnknownKeys = true }

    fun url(apiKey: String): String = "$ENDPOINT?key=${java.net.URLEncoder.encode(apiKey, "UTF-8")}"

    /**
     * The first message of a session. [voice] null or blank omits `speechConfig`, so the model uses instant voice
     * replication (mirrors each speaker); [instruction] becomes `systemInstruction` when not blank.
     */
    fun setupMessage(
        model: String,
        targetLanguageCode: String,
        voice: String?,
        instruction: String? = null,
        echoTargetLanguage: Boolean = false,
    ): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", if (model.startsWith("models/")) model else "models/$model")
            if (!instruction.isNullOrBlank()) {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { add(buildJsonObject { put("text", instruction) }) }
                }
            }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
            putJsonObject("generationConfig") {
                put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                if (!voice.isNullOrBlank()) {
                    putJsonObject("speechConfig") {
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                        }
                    }
                }
                putJsonObject("translationConfig") {
                    put("targetLanguageCode", targetLanguageCode)
                    put("echoTargetLanguage", echoTargetLanguage)
                }
            }
        }
    }.toString()

    /** One chunk of 16 kHz mono PCM ([samples] little-endian on the wire). */
    fun audioMessage(samples: ShortArray, count: Int = samples.size): String {
        val bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            val v = samples[i].toInt()
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return audioMessage(bytes)
    }

    fun audioMessage(pcm16le: ByteArray): String = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("data", Base64.Default.encode(pcm16le))
                put("mimeType", INPUT_MIME)
            }
        }
    }.toString()

    /** Flushes the current utterance (sent before closing a session on purpose). */
    fun audioStreamEnd(): String = buildJsonObject { putJsonObject("realtimeInput") { put("audioStreamEnd", true) } }.toString()

    /** Parses one server frame; unknown or malformed frames give [ServerEvent.Unknown]. */
    fun parse(text: String): List<ServerEvent> {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return listOf(ServerEvent.Unknown)
        val events = mutableListOf<ServerEvent>()
        if (root.containsKey("setupComplete")) events += ServerEvent.SetupComplete
        root.obj("goAway")?.let { events += ServerEvent.GoAway(parseDurationMs(it.str("timeLeft"))) }
        root.obj("error")?.let { events += ServerEvent.Error(it.str("message") ?: it.toString()) }
        root.obj("serverContent")?.let { sc ->
            sc.obj("inputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let {
                events += ServerEvent.InputText(it, sc.obj("inputTranscription")?.str("languageCode"))
            }
            sc.obj("outputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let { events += ServerEvent.OutputText(it) }
            sc.obj("modelTurn")?.get("parts")?.let { parts ->
                runCatching { parts.jsonArray }.getOrNull()?.forEach { part ->
                    val inline = (part as? JsonObject)?.obj("inlineData") ?: return@forEach
                    val data = inline.str("data") ?: return@forEach
                    val mime = inline.str("mimeType").orEmpty()
                    if (mime.isEmpty() || mime.startsWith("audio/")) {
                        runCatching { Base64.Default.decode(data) }.getOrNull()?.let { events += ServerEvent.Audio(it) }
                    }
                }
            }
            if (sc.bool("interrupted") == true) events += ServerEvent.Interrupted
            if (sc.bool("turnComplete") == true || sc.bool("generationComplete") == true) events += ServerEvent.TurnComplete
        }
        return events.ifEmpty { listOf(ServerEvent.Unknown) }
    }

    /** Protobuf JSON duration ("50s", "1.5s") to ms; null when absent or unreadable. */
    fun parseDurationMs(value: String?): Long? {
        val v = value?.trim()?.removeSuffix("s") ?: return null
        return v.toDoubleOrNull()?.let { (it * 1000).toLong() }
    }

    private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
    private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
}

sealed interface ServerEvent {
    data object SetupComplete : ServerEvent

    /** Transcript fragment of the original speech (streamed in pieces). */
    data class InputText(val text: String, val languageCode: String?) : ServerEvent

    /** Transcript fragment of the translated speech. */
    data class OutputText(val text: String) : ServerEvent

    /** 24 kHz mono PCM16 little-endian translated speech. */
    class Audio(val pcm: ByteArray) : ServerEvent

    /** The server will close this connection in [timeLeftMs] (null = unknown); open a new session before then. */
    data class GoAway(val timeLeftMs: Long?) : ServerEvent
    data object TurnComplete : ServerEvent
    data object Interrupted : ServerEvent
    data class Error(val message: String) : ServerEvent
    data object Unknown : ServerEvent
}

/** API keys from Google AI Studio: classic `AIza…` keys and the newer `AQ.…` ones. */
object GeminiKeys {
    private val pattern = Regex("""^(AIza[0-9A-Za-z_\-]{20,}|AQ\.[0-9A-Za-z_\-.]{16,})$""")

    fun looksValid(key: String): Boolean = pattern.matches(key.trim())

    /** `AIza…wxyz` style hint for the settings row; never the whole key. */
    fun mask(key: String): String {
        val k = key.trim()
        return if (k.length <= 8) "••••" else "${k.take(4)}…${k.takeLast(4)}"
    }
}

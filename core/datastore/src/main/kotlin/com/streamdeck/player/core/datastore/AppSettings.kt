package com.streamdeck.player.core.datastore

import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class DecoderMode { HARDWARE_PREFERRED, SOFTWARE_ONLY }
enum class BufferProfile { LOW_LATENCY, BALANCED, STABLE }
enum class AspectMode { FIT, RATIO_16_9, RATIO_4_3, FILL, STRETCH, ORIGINAL }
enum class ChannelViewMode { LIST, GRID, COMPACT }
enum class ChannelSort { DEFAULT, NAME, NUMBER, CUSTOM }

/** Shape of the channel logo plate everywhere it is shown. */
enum class LogoShape { ROUNDED, SQUARE, CIRCLE }

@Serializable
data class SubtitleStyle(
    val scale: Float = 1f,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val backgroundColor: Int = 0x99000000.toInt(),
)

/** All user-visible settings. Serializable so it can be part of a backup (spec §4.9). */
@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accentIndex: Int = 0,
    val fontScale: Float = 1f,
    val decoder: DecoderMode = DecoderMode.HARDWARE_PREFERRED,
    val buffer: BufferProfile = BufferProfile.BALANCED,
    val aspect: AspectMode = AspectMode.FIT,
    val autoResume: Boolean = false,
    val backgroundPlayback: Boolean = true,
    val reconnectMax: Int = 5,
    val allowMetered: Boolean = true,
    val autoplayNext: Boolean = false,
    val subtitle: SubtitleStyle = SubtitleStyle(),
    val epgUpdateHours: Int = 24,
    val epgKeepDays: Int = 3,
    val epgOffsetMinutes: Int = 0,
    val channelView: ChannelViewMode = ChannelViewMode.LIST,
    val channelSort: ChannelSort = ChannelSort.DEFAULT,
    val lockSettings: Boolean = false,
    val lockEditor: Boolean = false,
    val logoShape: LogoShape = LogoShape.ROUNDED,
    /** Remote ▲ / CH+ zap direction: false = ▲ goes to the previous (lower-numbered) channel, true = the next one. */
    val invertZapKeys: Boolean = false,
    /** AI real-time bilingual subtitles and Chinese dubbing. */
    val aiLive: AiLiveSettings = AiLiveSettings(),
)

/** Language the AI live translation speaks and subtitles in. [code] is the BCP-47 `targetLanguageCode` sent to Gemini. */
enum class AiTargetLanguage(val code: String) {
    /** 普通话 / 简体中文. */
    MANDARIN("zh-Hans"),

    /**
     * 粤语. The Live Translate language list has no Cantonese code, so this asks for Traditional Chinese and adds a
     * system instruction to speak Cantonese; how well the model follows it is untested.
     */
    CANTONESE("zh-Hant"),
}

/**
 * 画面同步: how far ahead of the picture a hidden, muted audio-only player listens, so subtitles and dubbing can be
 * held back to line up with the picture. [AUTO] follows the measured Gemini latency (1–4 s).
 */
enum class AiSyncMode(val fixedLeadMs: Long?) {
    OFF(null),
    AUTO(null),
    LEAD_2S(2_000L),
    LEAD_3S(3_000L),
}

/** Where the AI bilingual subtitles sit on the picture. */
enum class AiCaptionPosition { BOTTOM, TOP }

/**
 * AI real-time subtitles + dubbing (Gemini Live Translate). Both switches off = feature off: nothing is tapped,
 * connected or allocated. The API key is not part of this (backups must not carry it): see
 * [SettingsRepository.geminiKey].
 */
@Serializable
data class AiLiveSettings(
    val subtitles: Boolean = false,
    val dubbing: Boolean = false,
    val model: String = DEFAULT_MODEL,
    val target: AiTargetLanguage = AiTargetLanguage.MANDARIN,
    /** Preset voice name, or [VOICE_ORIGINAL] for the model's instant voice replication (no speechConfig). */
    val voice: String = DEFAULT_VOICE,
    /** Main player volume, in percent, while translated speech plays (0 = mute the original). */
    val duckPercent: Int = 20,
    /** Show the original-language transcript above the translation. */
    val showOriginal: Boolean = true,
    val position: AiCaptionPosition = AiCaptionPosition.BOTTOM,
    val textScale: Float = 1f,
    val sync: AiSyncMode = AiSyncMode.AUTO,
) {
    val active: Boolean get() = subtitles || dubbing

    companion object {
        const val DEFAULT_MODEL = "gemini-4-live-translate"
        const val PREVIEW_MODEL = "gemini-3.5-live-translate-preview"
        val MODEL_PRESETS = listOf(DEFAULT_MODEL, PREVIEW_MODEL)
        const val DEFAULT_VOICE = "Charon"

        /** Sentinel: omit speechConfig so the model mirrors each speaker's voice. */
        const val VOICE_ORIGINAL = ""
        val VOICES = listOf("Charon", "Puck", "Kore", "Zephyr", VOICE_ORIGINAL)
        val DUCK_LEVELS = listOf(0, 20, 35, 50)
        val TEXT_SCALES = listOf(0.85f, 1f, 1.2f, 1.4f)
    }
}

data class LastChannel(val playlistId: Long, val uniqueKey: String)

/** Persisted PIN material: PBKDF2 hash + salt, never the PIN itself. */
data class PinRecord(val hash: String, val salt: String, val failedAttempts: Int, val lockoutUntil: Long)

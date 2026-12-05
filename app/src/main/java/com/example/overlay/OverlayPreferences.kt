package com.example.overlay

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OverlaySettings(
    val continuousConversationEnabled: Boolean = false,
    val moodReactionsEnabled: Boolean = true,
    val edgeSnapEnabled: Boolean = true,
    val overlayScale: Float = 1.0f,
    val voiceJournalCaptureEnabled: Boolean = true,
    val morningCheckInEnabled: Boolean = false,
    val morningHour: Int = 8,
    val morningMinute: Int = 30,
    val eveningCheckInEnabled: Boolean = false,
    val eveningHour: Int = 20,
    val eveningMinute: Int = 30,
    val autoPopOverlayOnCheckIn: Boolean = true
)

/**
 * Shared reactive store for Onscreen Persona Overlay preferences so both
 * the running [PersonaOverlayService] and Compose UI stay synchronized live.
 */
object OverlayPreferences {
    private const val PREFS_NAME = "mirror_persona_overlay_prefs"
    private const val KEY_CONTINUOUS_VOICE = "continuous_voice"
    private const val KEY_MOOD_REACTIONS = "mood_reactions"
    private const val KEY_EDGE_SNAP = "edge_snap"
    private const val KEY_OVERLAY_SCALE = "overlay_scale"
    private const val KEY_VOICE_JOURNAL = "voice_journal"
    private const val KEY_MORNING_ENABLED = "morning_checkin_enabled"
    private const val KEY_MORNING_HOUR = "morning_checkin_hour"
    private const val KEY_MORNING_MINUTE = "morning_checkin_minute"
    private const val KEY_EVENING_ENABLED = "evening_checkin_enabled"
    private const val KEY_EVENING_HOUR = "evening_checkin_hour"
    private const val KEY_EVENING_MINUTE = "evening_checkin_minute"
    private const val KEY_AUTO_POP_CHECKIN = "auto_pop_checkin"

    const val MIN_SCALE = 0.72f
    const val MAX_SCALE = 1.35f

    private val _settings = MutableStateFlow(OverlaySettings())
    val settings: StateFlow<OverlaySettings> = _settings.asStateFlow()

    @Volatile
    private var initialized = false

    fun ensureLoaded(context: Context): OverlaySettings {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    val prefs = prefs(context)
                    _settings.value = readFromPrefs(prefs)
                    initialized = true
                }
            }
        }
        return _settings.value
    }

    fun update(context: Context, transform: (OverlaySettings) -> OverlaySettings): OverlaySettings {
        val current = ensureLoaded(context)
        val rawNext = transform(current)
        val clampedNext = rawNext.copy(
            overlayScale = rawNext.overlayScale.coerceIn(MIN_SCALE, MAX_SCALE),
            morningHour = rawNext.morningHour.coerceIn(0, 23),
            morningMinute = rawNext.morningMinute.coerceIn(0, 59),
            eveningHour = rawNext.eveningHour.coerceIn(0, 23),
            eveningMinute = rawNext.eveningMinute.coerceIn(0, 59)
        )
        _settings.value = clampedNext
        writeToPrefs(prefs(context), clampedNext)
        return clampedNext
    }

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun readFromPrefs(prefs: SharedPreferences): OverlaySettings {
        return OverlaySettings(
            continuousConversationEnabled = prefs.getBoolean(KEY_CONTINUOUS_VOICE, false),
            moodReactionsEnabled = prefs.getBoolean(KEY_MOOD_REACTIONS, true),
            edgeSnapEnabled = prefs.getBoolean(KEY_EDGE_SNAP, true),
            overlayScale = prefs.getFloat(KEY_OVERLAY_SCALE, 1.0f).coerceIn(MIN_SCALE, MAX_SCALE),
            voiceJournalCaptureEnabled = prefs.getBoolean(KEY_VOICE_JOURNAL, true),
            morningCheckInEnabled = prefs.getBoolean(KEY_MORNING_ENABLED, false),
            morningHour = prefs.getInt(KEY_MORNING_HOUR, 8).coerceIn(0, 23),
            morningMinute = prefs.getInt(KEY_MORNING_MINUTE, 30).coerceIn(0, 59),
            eveningCheckInEnabled = prefs.getBoolean(KEY_EVENING_ENABLED, false),
            eveningHour = prefs.getInt(KEY_EVENING_HOUR, 20).coerceIn(0, 23),
            eveningMinute = prefs.getInt(KEY_EVENING_MINUTE, 30).coerceIn(0, 59),
            autoPopOverlayOnCheckIn = prefs.getBoolean(KEY_AUTO_POP_CHECKIN, true)
        )
    }

    private fun writeToPrefs(prefs: SharedPreferences, s: OverlaySettings) {
        prefs.edit()
            .putBoolean(KEY_CONTINUOUS_VOICE, s.continuousConversationEnabled)
            .putBoolean(KEY_MOOD_REACTIONS, s.moodReactionsEnabled)
            .putBoolean(KEY_EDGE_SNAP, s.edgeSnapEnabled)
            .putFloat(KEY_OVERLAY_SCALE, s.overlayScale)
            .putBoolean(KEY_VOICE_JOURNAL, s.voiceJournalCaptureEnabled)
            .putBoolean(KEY_MORNING_ENABLED, s.morningCheckInEnabled)
            .putInt(KEY_MORNING_HOUR, s.morningHour)
            .putInt(KEY_MORNING_MINUTE, s.morningMinute)
            .putBoolean(KEY_EVENING_ENABLED, s.eveningCheckInEnabled)
            .putInt(KEY_EVENING_HOUR, s.eveningHour)
            .putInt(KEY_EVENING_MINUTE, s.eveningMinute)
            .putBoolean(KEY_AUTO_POP_CHECKIN, s.autoPopOverlayOnCheckIn)
            .apply()
    }
}

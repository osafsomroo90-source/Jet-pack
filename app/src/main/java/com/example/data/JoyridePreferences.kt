package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.joyrideDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "joyride_preferences"
)

data class JoyrideSettings(
    val autoSpeakReplies: Boolean = true,
    val includeScreenContext: Boolean = true,
    val includeAccessibilityTree: Boolean = true,
    val handsFreeVoiceLoop: Boolean = true
)

class JoyridePreferences(private val context: Context) {

    private object Keys {
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak_replies")
        val INCLUDE_SCREEN = booleanPreferencesKey("include_screen_context")
        val INCLUDE_ACCESSIBILITY = booleanPreferencesKey("include_accessibility_tree")
        val HANDS_FREE_VOICE_LOOP = booleanPreferencesKey("hands_free_voice_loop")
    }

    val settingsFlow: Flow<JoyrideSettings> = context.joyrideDataStore.data.map { prefs ->
        JoyrideSettings(
            autoSpeakReplies = prefs[Keys.AUTO_SPEAK] ?: true,
            includeScreenContext = prefs[Keys.INCLUDE_SCREEN] ?: true,
            includeAccessibilityTree = prefs[Keys.INCLUDE_ACCESSIBILITY] ?: true,
            handsFreeVoiceLoop = prefs[Keys.HANDS_FREE_VOICE_LOOP] ?: true
        )
    }

    suspend fun setAutoSpeakReplies(enabled: Boolean) {
        context.joyrideDataStore.edit { it[Keys.AUTO_SPEAK] = enabled }
    }

    suspend fun setIncludeScreenContext(enabled: Boolean) {
        context.joyrideDataStore.edit { it[Keys.INCLUDE_SCREEN] = enabled }
    }

    suspend fun setIncludeAccessibilityTree(enabled: Boolean) {
        context.joyrideDataStore.edit { it[Keys.INCLUDE_ACCESSIBILITY] = enabled }
    }

    suspend fun setHandsFreeVoiceLoop(enabled: Boolean) {
        context.joyrideDataStore.edit { it[Keys.HANDS_FREE_VOICE_LOOP] = enabled }
    }
}

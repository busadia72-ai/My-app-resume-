package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.auraDataStore: DataStore<Preferences> by preferencesDataStore(name = "aura_studio_prefs")

data class StudioPreferences(
    val scaleId: String = "rast",
    val rootOffset: Int = 0,
    val baseOctave: Int = 3,
    val bpm: Float = 100f,
    val masterLevel: Float = 0.80f,
    val latencyProfileOrdinal: Int = 0,
    val syncCompensationMs: Float = 0f,
    val keepAudioHot: Boolean = true
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val SCALE_ID = stringPreferencesKey("scale_id")
        val ROOT_OFFSET = intPreferencesKey("root_offset")
        val BASE_OCTAVE = intPreferencesKey("base_octave")
        val BPM = floatPreferencesKey("bpm")
        val MASTER_LEVEL = floatPreferencesKey("master_level")
        val LATENCY_PROFILE = intPreferencesKey("latency_profile")
        val SYNC_COMP_MS = floatPreferencesKey("sync_comp_ms")
        val KEEP_AUDIO_HOT = booleanPreferencesKey("keep_audio_hot")
    }

    val preferencesFlow: Flow<StudioPreferences> = context.auraDataStore.data.map { prefs ->
        StudioPreferences(
            scaleId = prefs[Keys.SCALE_ID] ?: "rast",
            rootOffset = prefs[Keys.ROOT_OFFSET] ?: 0,
            baseOctave = prefs[Keys.BASE_OCTAVE] ?: 3,
            bpm = prefs[Keys.BPM] ?: 100f,
            masterLevel = prefs[Keys.MASTER_LEVEL] ?: 0.80f,
            latencyProfileOrdinal = prefs[Keys.LATENCY_PROFILE] ?: 0,
            syncCompensationMs = prefs[Keys.SYNC_COMP_MS] ?: 0f,
            keepAudioHot = prefs[Keys.KEEP_AUDIO_HOT] ?: true
        )
    }

    suspend fun saveScale(scaleId: String, rootOffset: Int, baseOctave: Int) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.SCALE_ID] = scaleId
            prefs[Keys.ROOT_OFFSET] = rootOffset
            prefs[Keys.BASE_OCTAVE] = baseOctave
        }
    }

    suspend fun saveTransport(bpm: Float, masterLevel: Float) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.BPM] = bpm
            prefs[Keys.MASTER_LEVEL] = masterLevel
        }
    }

    suspend fun saveLatencySettings(profileOrdinal: Int, syncCompMs: Float, keepHot: Boolean) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.LATENCY_PROFILE] = profileOrdinal
            prefs[Keys.SYNC_COMP_MS] = syncCompMs
            prefs[Keys.KEEP_AUDIO_HOT] = keepHot
        }
    }
}

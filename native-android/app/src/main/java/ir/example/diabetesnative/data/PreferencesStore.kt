package ir.example.diabetesnative.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "diabetes_prefs")

data class UiPreferences(
    val nightMode: Boolean = false,
    val fontScale: Float = 1.0f,
    val lastSyncMs: Long = 0L,
    val lastBackupMs: Long = 0L,
    val snoozedUntil: Map<String, Long> = emptyMap(),
    val activeHypoStartedAtIso: String? = null
)

class PreferencesStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    val preferences: Flow<UiPreferences> = context.appDataStore.data.map { p ->
        val snoozeJson = p[KEY_SNOOZES] ?: "{}"
        val snoozes = try {
            json.decodeFromString<Map<String, Long>>(snoozeJson)
        } catch (_: Exception) {
            emptyMap()
        }
        UiPreferences(
            nightMode = p[KEY_NIGHT_MODE] ?: false,
            fontScale = (p[KEY_FONT_SCALE] ?: 1.0f).coerceIn(0.9f, 1.4f),
            lastSyncMs = p[KEY_LAST_SYNC] ?: 0L,
            lastBackupMs = p[KEY_LAST_BACKUP] ?: 0L,
            snoozedUntil = snoozes,
            activeHypoStartedAtIso = p[KEY_HYPO_STARTED_AT]
        )
    }

    suspend fun setNightMode(enabled: Boolean) {
        context.appDataStore.edit { it[KEY_NIGHT_MODE] = enabled }
    }

    suspend fun setFontScale(scale: Float) {
        context.appDataStore.edit { it[KEY_FONT_SCALE] = scale.coerceIn(0.9f, 1.4f) }
    }

    suspend fun recordSync(nowMs: Long) {
        context.appDataStore.edit { it[KEY_LAST_SYNC] = nowMs }
    }

    suspend fun recordBackup(nowMs: Long) {
        context.appDataStore.edit { it[KEY_LAST_BACKUP] = nowMs }
    }

    suspend fun snoozeAlarm(id: String, untilMs: Long) {
        context.appDataStore.edit { p ->
            val cur = try {
                json.decodeFromString<Map<String, Long>>(p[KEY_SNOOZES] ?: "{}").toMutableMap()
            } catch (_: Exception) {
                mutableMapOf()
            }
            cur[id] = untilMs
            p[KEY_SNOOZES] = json.encodeToString(cur)
        }
    }

    suspend fun setActiveHypoStartedAt(iso: String?) {
        context.appDataStore.edit { p ->
            if (iso.isNullOrBlank()) p.remove(KEY_HYPO_STARTED_AT)
            else p[KEY_HYPO_STARTED_AT] = iso
        }
    }

    companion object {
        private val KEY_NIGHT_MODE = booleanPreferencesKey("night_mode")
        private val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
        private val KEY_LAST_SYNC = longPreferencesKey("last_sync_ms")
        private val KEY_LAST_BACKUP = longPreferencesKey("last_backup_ms")
        private val KEY_SNOOZES = stringPreferencesKey("snoozed_until_json")
        private val KEY_HYPO_STARTED_AT = stringPreferencesKey("hypo_started_at_iso")
    }
}

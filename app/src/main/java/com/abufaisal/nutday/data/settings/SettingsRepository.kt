package com.abufaisal.nutday.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.abufaisal.nutday.domain.model.ThemeMode
import com.abufaisal.nutday.domain.model.VideoQuality
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.nutDayDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "nutday_settings",
)

data class AppSettings(
    val quality: VideoQuality = VideoQuality.P720,
    val keepAudio: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val watermarkEnabled: Boolean = true,
)

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext context: Context) {
    private val dataStore = context.applicationContext.nutDayDataStore

    val settings: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { preferences ->
            AppSettings(
                quality = preferences[QUALITY]?.let { runCatching { VideoQuality.valueOf(it) }.getOrNull() }
                    ?: VideoQuality.P720,
                keepAudio = preferences[KEEP_AUDIO] ?: true,
                theme = preferences[THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                    ?: ThemeMode.SYSTEM,
                watermarkEnabled = preferences[WATERMARK] ?: true,
            )
        }

    suspend fun setQuality(quality: VideoQuality) {
        dataStore.edit { it[QUALITY] = quality.name }
    }

    suspend fun setKeepAudio(enabled: Boolean) {
        dataStore.edit { it[KEEP_AUDIO] = enabled }
    }

    suspend fun setTheme(theme: ThemeMode) {
        dataStore.edit { it[THEME] = theme.name }
    }

    suspend fun setWatermarkEnabled(enabled: Boolean) {
        dataStore.edit { it[WATERMARK] = enabled }
    }

    private companion object {
        val QUALITY = stringPreferencesKey("quality")
        val KEEP_AUDIO = booleanPreferencesKey("keep_audio")
        val THEME = stringPreferencesKey("theme")
        val WATERMARK = booleanPreferencesKey("watermark")
    }
}

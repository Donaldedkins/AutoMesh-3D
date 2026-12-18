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
import com.example.model.AppSettings
import com.example.model.ReconstructionEngineMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "automesh_settings")

class SettingsRepository(private val context: Context) {

  private object Keys {
    val SPACE_ID = stringPreferencesKey("space_id")
    val HF_TOKEN = stringPreferencesKey("hf_token")
    val DEFAULT_ENGINE = stringPreferencesKey("default_engine")
    val AUTO_CROP = booleanPreferencesKey("auto_crop")
    val GLARE_NORMALIZE = booleanPreferencesKey("glare_normalize")
    val MAX_OFFLINE_TRIS = intPreferencesKey("max_offline_tris")
    val STUDIO_REFLECTIVITY = floatPreferencesKey("studio_reflectivity")
  }

  val settingsFlow: Flow<AppSettings> =
    context.dataStore.data.map { prefs ->
      val engineName = prefs[Keys.DEFAULT_ENGINE]
      val engine =
        ReconstructionEngineMode.entries.firstOrNull { it.name == engineName }
          ?: ReconstructionEngineMode.CLOUD_HUNYUAN
      AppSettings(
        spaceId = prefs[Keys.SPACE_ID]?.takeIf { it.isNotBlank() } ?: "tencent/Hunyuan3D-2mv",
        hfToken = prefs[Keys.HF_TOKEN] ?: "",
        defaultEngine = engine,
        autoCropEnabled = prefs[Keys.AUTO_CROP] ?: true,
        glareNormalizeEnabled = prefs[Keys.GLARE_NORMALIZE] ?: true,
        maxOfflineTriangles = (prefs[Keys.MAX_OFFLINE_TRIS] ?: 15_000).coerceIn(3_000, 15_000),
        studioReflectivity = (prefs[Keys.STUDIO_REFLECTIVITY] ?: 0.65f).coerceIn(0f, 1f),
      )
    }

  suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
    context.dataStore.edit { prefs ->
      val current =
        AppSettings(
          spaceId = prefs[Keys.SPACE_ID]?.takeIf { it.isNotBlank() } ?: "tencent/Hunyuan3D-2mv",
          hfToken = prefs[Keys.HF_TOKEN] ?: "",
          defaultEngine =
            ReconstructionEngineMode.entries.firstOrNull { it.name == prefs[Keys.DEFAULT_ENGINE] }
              ?: ReconstructionEngineMode.CLOUD_HUNYUAN,
          autoCropEnabled = prefs[Keys.AUTO_CROP] ?: true,
          glareNormalizeEnabled = prefs[Keys.GLARE_NORMALIZE] ?: true,
          maxOfflineTriangles = prefs[Keys.MAX_OFFLINE_TRIS] ?: 15_000,
          studioReflectivity = prefs[Keys.STUDIO_REFLECTIVITY] ?: 0.65f,
        )
      val next = transform(current)
      prefs[Keys.SPACE_ID] = next.spaceId.trim().ifBlank { "tencent/Hunyuan3D-2mv" }
      prefs[Keys.HF_TOKEN] = next.hfToken.trim()
      prefs[Keys.DEFAULT_ENGINE] = next.defaultEngine.name
      prefs[Keys.AUTO_CROP] = next.autoCropEnabled
      prefs[Keys.GLARE_NORMALIZE] = next.glareNormalizeEnabled
      prefs[Keys.MAX_OFFLINE_TRIS] = next.maxOfflineTriangles.coerceIn(3_000, 15_000)
      prefs[Keys.STUDIO_REFLECTIVITY] = next.studioReflectivity.coerceIn(0f, 1f)
    }
  }
}

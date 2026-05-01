package com.sidework.mobileinferencebackend.data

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

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mobile_inference_backend_prefs")

class PreferencesRepository(private val context: Context) {

  val preferencesFlow: Flow<UserPreferences> =
    context.dataStore.data.map { p ->
      val backendName = p[Keys.BACKEND] ?: BackendType.AUTO.name
      val backend =
        runCatching { BackendType.valueOf(backendName) }.getOrDefault(BackendType.AUTO)
      UserPreferences(
        backendType = backend,
        modelParams =
          ModelParameters(
            temperature = p[Keys.TEMPERATURE] ?: ModelParameters().temperature,
            topK = p[Keys.TOP_K] ?: ModelParameters().topK,
            topP = p[Keys.TOP_P] ?: ModelParameters().topP,
            maxTokens = p[Keys.MAX_TOKENS] ?: ModelParameters().maxTokens,
          ),
        multimodal =
          MultimodalSettings(
            enableVision = p[Keys.ENABLE_VISION] ?: false,
            enableAudio = p[Keys.ENABLE_AUDIO] ?: false,
            enableThinking = p[Keys.ENABLE_THINKING] ?: false,
          ),
        serverPort = p[Keys.SERVER_PORT]?.coerceIn(1024, 65535) ?: 11434,
        lastSelectedModelUri = p[Keys.LAST_MODEL_URI],
        lastSelectedModelName = p[Keys.LAST_MODEL_NAME],
      )
    }

  suspend fun savePreferences(prefs: UserPreferences) {
    context.dataStore.edit { p ->
      p[Keys.BACKEND] = prefs.backendType.name
      p[Keys.TEMPERATURE] = prefs.modelParams.temperature
      p[Keys.TOP_K] = prefs.modelParams.topK
      p[Keys.TOP_P] = prefs.modelParams.topP
      p[Keys.MAX_TOKENS] = prefs.modelParams.maxTokens
      p[Keys.ENABLE_VISION] = prefs.multimodal.enableVision
      p[Keys.ENABLE_AUDIO] = prefs.multimodal.enableAudio
      p[Keys.ENABLE_THINKING] = prefs.multimodal.enableThinking
      p[Keys.SERVER_PORT] = prefs.serverPort.coerceIn(1024, 65535)
      if (prefs.lastSelectedModelUri != null) {
        p[Keys.LAST_MODEL_URI] = prefs.lastSelectedModelUri
      } else {
        p.remove(Keys.LAST_MODEL_URI)
      }
      if (prefs.lastSelectedModelName != null) {
        p[Keys.LAST_MODEL_NAME] = prefs.lastSelectedModelName
      } else {
        p.remove(Keys.LAST_MODEL_NAME)
      }
    }
  }

  private object Keys {
    val BACKEND = stringPreferencesKey("backend_type")
    val TEMPERATURE = floatPreferencesKey("temperature")
    val TOP_K = intPreferencesKey("top_k")
    val TOP_P = floatPreferencesKey("top_p")
    val MAX_TOKENS = intPreferencesKey("max_tokens")
    val ENABLE_VISION = booleanPreferencesKey("enable_vision")
    val ENABLE_AUDIO = booleanPreferencesKey("enable_audio")
    val ENABLE_THINKING = booleanPreferencesKey("enable_thinking")
    val SERVER_PORT = intPreferencesKey("server_port")
    val LAST_MODEL_URI = stringPreferencesKey("last_selected_model_uri")
    val LAST_MODEL_NAME = stringPreferencesKey("last_selected_model_name")
  }
}

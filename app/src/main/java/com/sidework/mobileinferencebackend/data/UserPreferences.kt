package com.sidework.mobileinferencebackend.data

enum class BackendType {
  AUTO,
  GPU,
  CPU,
}

data class ModelParameters(
  val temperature: Float = 0.3f,
  val topK: Int = 40,
  val topP: Float = 0.95f,
  val maxTokens: Int = 1024,
)

data class MultimodalSettings(
  val enableVision: Boolean = false,
  val enableAudio: Boolean = false,
  val enableThinking: Boolean = false,
)

data class UserPreferences(
  val backendType: BackendType = BackendType.AUTO,
  val modelParams: ModelParameters = ModelParameters(),
  val multimodal: MultimodalSettings = MultimodalSettings(),
  val serverPort: Int = 11434,
  /** Persisted `content://` (or other) URI from SAF, if the user picked a model outside app storage. */
  val lastSelectedModelUri: String? = null,
  /** Display name for [lastSelectedModelUri] (e.g. OpenableColumns.DISPLAY_NAME). */
  val lastSelectedModelName: String? = null,
) {
  companion object {
    fun default() = UserPreferences()
  }
}

fun BackendType.toDisplayName(): String =
  when (this) {
    BackendType.AUTO -> "Auto (GPU then CPU)"
    BackendType.GPU -> "GPU only"
    BackendType.CPU -> "CPU only"
  }

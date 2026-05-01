package com.sidework.mobileinferencebackend.data

import java.io.File
import kotlinx.serialization.Serializable

@Serializable
data class TranscriptSessionStart(
  val type: String = "session_start",
  val sessionId: String,
  val tsMs: Long,
  val modelPath: String? = null,
)

@Serializable
data class TranscriptTurn(
  val type: String = "turn",
  val sessionId: String? = null,
  val tsMs: Long,
  val seq: Int,
  val prompt: String,
  val response: String? = null,
  val modelPath: String? = null,
  val durationMs: Long? = null,
  val error: String? = null,
)

data class TranscriptSession(
  val sessionId: String,
  val tsMs: Long,
  val modelPath: String?,
  val turns: List<TranscriptTurn>,
  val file: File? = null,
)

data class TranscriptFile(
  val file: File,
  val sessionId: String,
  val timestamp: Long,
  val modelName: String?,
  val turnCount: Int,
)

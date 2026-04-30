package com.sidework.mobileinferencebackend.server

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatRequest(
  val prompt: String,
  @SerialName("max_tokens") val maxTokens: Int? = null,
)

@Serializable
data class ChatResponse(
  val response: String,
  val thinking: String? = null,
)

@Serializable
data class HealthResponse(
  val status: String = "ok",
)


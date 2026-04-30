package com.sidework.mobileinferencebackend.server

/** Single-turn inference output (optional thinking from model channels). */
data class GenerateResult(
  val response: String,
  val thinking: String?,
)

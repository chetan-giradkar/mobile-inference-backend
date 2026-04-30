package com.sidework.mobileinferencebackend.ui

/** Very small filename heuristics for UI hints only (not authoritative). */
fun guessCapabilityHintsFromFilename(fileName: String): String? {
  val n = fileName.lowercase()
  val hints = linkedSetOf<String>()
  if (
    n.contains("vision") ||
      n.contains("vl-") ||
      n.contains("_vl") ||
      n.contains("vqa") ||
      n.contains("mm") ||
      n.contains("multimodal")
  ) {
    hints.add("vision")
  }
  if (n.contains("audio") || n.contains("speech") || n.contains("whisper")) {
    hints.add("audio")
  }
  if (n.contains("think") || n.contains("reason") || n.contains("cot") || n.contains("deepseek-r1")) {
    hints.add("thinking")
  }
  if (hints.isEmpty()) return null
  return "Filename hints: " + hints.joinToString(" · ")
}

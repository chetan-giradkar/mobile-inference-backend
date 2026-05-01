package com.sidework.mobileinferencebackend.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class TranscriptRepository(private val context: Context) {

  private val transcriptsDir: File
    get() = File(context.getExternalFilesDir(null), "transcripts").also { if (!it.exists()) it.mkdirs() }

  private val json =
    Json {
      encodeDefaults = true
      ignoreUnknownKeys = true
      isLenient = true
    }

  fun listTranscriptFiles(): List<TranscriptFile> {
    val dir = transcriptsDir
    if (!dir.isDirectory) return emptyList()

    return dir
      .listFiles { f -> f.isFile && f.name.endsWith(".jsonl", ignoreCase = true) }
      .orEmpty()
      .mapNotNull { file -> summarizeTranscriptFile(file) }
      .sortedByDescending { it.timestamp }
  }

  private fun summarizeTranscriptFile(file: File): TranscriptFile? {
    val firstLine =
      try {
        file.bufferedReader().use { it.readLine() }
      } catch (_: Exception) {
        null
      } ?: return null

    val header =
      try {
        json.decodeFromString(TranscriptSessionStart.serializer(), firstLine)
      } catch (_: Exception) {
        null
      }

    val sessionId = header?.sessionId ?: parseSessionIdFromFilename(file.name) ?: return null
    val timestamp = header?.tsMs ?: file.lastModified()
    val modelPath = header?.modelPath
    val turnCount = countTurnLines(file)

    return TranscriptFile(
      file = file,
      sessionId = sessionId,
      timestamp = timestamp,
      modelName = modelPath?.let { modelDisplayName(it) },
      turnCount = turnCount,
    )
  }

  private fun parseSessionIdFromFilename(name: String): String? {
    val prefix = "session-"
    val suffix = ".jsonl"
    if (!name.startsWith(prefix, ignoreCase = true) || !name.endsWith(suffix, ignoreCase = true)) {
      return null
    }
    return name.substring(prefix.length, name.length - suffix.length).ifBlank { null }
  }

  private fun countTurnLines(file: File): Int =
    try {
      file.useLines { seq ->
        var first = true
        var n = 0
        for (line in seq) {
          if (line.isBlank()) continue
          if (first) {
            first = false
            continue
          }
          n++
        }
        n
      }
    } catch (_: Exception) {
      0
    }

  fun loadSession(file: File): TranscriptSession? {
    val lines =
      try {
        file.readLines()
      } catch (_: Exception) {
        return null
      }

    if (lines.isEmpty()) return null

    val headerLine = lines.firstOrNull { it.isNotBlank() } ?: return null
    val header =
      try {
        json.decodeFromString(TranscriptSessionStart.serializer(), headerLine)
      } catch (_: Exception) {
        null
      }

    val sessionId = header?.sessionId ?: parseSessionIdFromFilename(file.name) ?: return null
    val tsMs = header?.tsMs ?: file.lastModified()
    val modelPath = header?.modelPath

    val turns = mutableListOf<TranscriptTurn>()
    var started = false
    for (line in lines) {
      if (line.isBlank()) continue
      if (!started) {
        started = true
        continue
      }
      val turn =
        try {
          val t = json.decodeFromString(TranscriptTurn.serializer(), line)
          if (t.type == "turn") t else null
        } catch (_: Exception) {
          null
        }
      if (turn != null) turns.add(turn)
    }

    return TranscriptSession(
      sessionId = sessionId,
      tsMs = tsMs,
      modelPath = modelPath,
      turns = turns,
      file = file,
    )
  }

  suspend fun exportToDownloads(file: File): Uri? =
    withContext(Dispatchers.IO) {
      if (!file.isFile || !file.exists()) return@withContext null
      val resolver = context.contentResolver
      val displayName = file.name
      val mime = "application/json"

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values =
          ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
          }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return@withContext null
        try {
          resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            ?: return@withContext null
          values.clear()
          values.put(MediaStore.MediaColumns.IS_PENDING, 0)
          resolver.update(uri, values, null, null)
          uri
        } catch (_: Exception) {
          try {
            resolver.delete(uri, null, null)
          } catch (_: Exception) {}
          null
        }
      } else {
        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloadsDir.exists()) downloadsDir.mkdirs()
        val dest = File(downloadsDir, displayName)
        try {
          file.copyTo(dest, overwrite = true)
          Uri.fromFile(dest)
        } catch (_: Exception) {
          null
        }
      }
    }

  fun shareTranscript(file: File) {
    if (!file.isFile || !file.exists()) return
    val uri =
      FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
      )
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    context.startActivity(Intent.createChooser(intent, "Share transcript"))
  }

  fun deleteSession(file: File): Boolean =
    try {
      file.exists() && file.delete()
    } catch (_: Exception) {
      false
    }

  fun deleteAllTranscripts(): Int {
    val dir = transcriptsDir
    if (!dir.isDirectory) return 0
    var n = 0
    for (f in dir.listFiles().orEmpty()) {
      if (f.isFile && f.name.endsWith(".jsonl", ignoreCase = true) && f.delete()) n++
    }
    return n
  }

  companion object {
    fun modelDisplayName(modelPath: String): String {
      val name = modelPath.substringAfterLast(File.separatorChar).substringAfterLast('/')
      return name.ifBlank { modelPath }
    }
  }
}

package com.sidework.mobileinferencebackend.data

import android.content.Context
import android.net.Uri
import com.sidework.mobileinferencebackend.logDbg
import java.io.File
import java.io.FileInputStream
import kotlin.io.copyTo

private const val PICKED_MODELS_SUBDIR = "picked_models"

/** Describes where a `.litertlm` model lives: app files dir or a persisted content [Uri]. */
sealed class ModelSource {
  abstract val displayName: String
  abstract val sizeBytes: Long?

  /** Stored in transcripts / logs (not necessarily the path passed to the engine). */
  abstract val transcriptModelLabel: String

  data class LocalFile(
    val file: File,
    override val displayName: String = file.name,
    override val sizeBytes: Long? = if (file.exists()) file.length() else null,
  ) : ModelSource() {
    override val transcriptModelLabel: String
      get() = file.absolutePath
  }

  data class ContentUri(
    val uri: Uri,
    override val displayName: String,
    override val sizeBytes: Long?,
  ) : ModelSource() {
    override val transcriptModelLabel: String
      get() = "$displayName <$uri>"
  }

  /**
   * Resolves this source to a normal on-disk file for LiteRT. Local files are unchanged; content
   * URIs are copied into app external files (see [materializeContentUriForLitert]) because the
   * native runtime does not reliably load models via `/proc/self/fd/…`.
   */
  fun toEngineLocalFile(context: Context): LocalFile {
    return when (this) {
      is LocalFile -> this
      is ContentUri ->
        LocalFile(
          file = materializeContentUriForLitert(context, uri, displayName, sizeBytes),
        )
    }
  }
}

/**
 * Copies the document at [uri] into `Android/data/.../files/picked_models/` so LiteRT receives a
 * real path. Reuses an existing file when size matches [expectedSizeBytes] if that value is known.
 */
fun materializeContentUriForLitert(
  context: Context,
  uri: Uri,
  displayName: String,
  expectedSizeBytes: Long?,
): File {
  val dir = File(context.getExternalFilesDir(null), PICKED_MODELS_SUBDIR)
  dir.mkdirs()
  val safeStem =
    displayName
      .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
      .take(48)
      .ifBlank { "model" }
  val id = uri.toString().hashCode().toUInt().toString(16)
  val dest = File(dir, "${id}_$safeStem.litertlm")

  if (dest.exists() && dest.length() > 0L) {
    if (expectedSizeBytes != null && dest.length() != expectedSizeBytes) {
      logDbg(
        "materialize: size mismatch have=${dest.length()} expected=$expectedSizeBytes, re-copying",
      )
      dest.delete()
    } else {
      logDbg("materialize: reuse ${dest.absolutePath} (${dest.length()} bytes)")
      return dest
    }
  }

  val partial = File(dir, "${id}_$safeStem.litertlm.partial")
  partial.delete()
  logDbg("materialize: copy URI -> ${partial.absolutePath} …")
  val t0 = System.currentTimeMillis()
  context.contentResolver.openInputStream(uri)?.use { input ->
    partial.outputStream().use { out -> input.copyTo(out) }
  } ?: error("Cannot read content URI: $uri")

  if (dest.exists()) dest.delete()
  if (!partial.renameTo(dest)) {
    FileInputStream(partial).use { input -> dest.outputStream().use { out -> input.copyTo(out) } }
    partial.delete()
  }
  logDbg(
    "materialize: done in ${System.currentTimeMillis() - t0} ms -> ${dest.absolutePath} (${dest.length()} bytes)",
  )
  return dest
}

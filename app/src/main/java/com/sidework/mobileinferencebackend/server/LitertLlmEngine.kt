package com.sidework.mobileinferencebackend.server

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.sidework.mobileinferencebackend.LOG_TAG
import com.sidework.mobileinferencebackend.data.BackendType
import com.sidework.mobileinferencebackend.data.ModelParameters
import com.sidework.mobileinferencebackend.data.ModelSource
import com.sidework.mobileinferencebackend.data.MultimodalSettings
import com.sidework.mobileinferencebackend.logDbg
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Models may emit reasoning inside the text stream (e.g. `<think>...</think>`)
 * even when [Message.channels] thought fields are empty. Strip those into a separate string.
 */
private val INLINE_THINKING_BLOCK_PATTERNS =
  listOf(
    Regex("<think>\\s*([\\s\\S]*?)\\s*</think>", RegexOption.IGNORE_CASE),
    Regex("<thinking>\\s*([\\s\\S]*?)\\s*</thinking>", RegexOption.IGNORE_CASE),
  )

private fun stripInlineThinkingBlocks(text: String): Pair<String, List<String>> {
  var cleaned = text
  val blocks = mutableListOf<String>()
  for (pattern in INLINE_THINKING_BLOCK_PATTERNS) {
    for (match in pattern.findAll(cleaned)) {
      val inner = match.groupValues.getOrNull(1)?.trim().orEmpty()
      if (inner.isNotEmpty()) blocks.add(inner)
    }
    cleaned = pattern.replace(cleaned) { "" }
  }
  cleaned = cleaned.replace(Regex("\n{3,}"), "\n\n").trim()
  return cleaned to blocks
}

/**
 * Minimal wrapper around LiteRT-LM. Loads a single model file and runs single-turn inference.
 */
class LitertLlmEngine(
  private val context: Context,
) : Closeable {
  private var engine: Engine? = null
  private var conversationConfig: ConversationConfig? = null
  private var loadedModelPath: String? = null

  /** Label from successful load: "CPU" or "GPU". */
  private var backendUsedLabel: String? = null
  private var enableThinking: Boolean = false

  private val transcriptJson = Json { encodeDefaults = true }
  private var sessionId: String? = null
  private var transcriptFile: File? = null
  private var transcriptOut: FileOutputStream? = null
  private var turnSeq: Int = 0

  fun backendUsedLabel(): String? = backendUsedLabel

  fun loadModel(
    modelSource: ModelSource,
    backendType: BackendType = BackendType.AUTO,
    modelParams: ModelParameters = ModelParameters(),
    multimodal: MultimodalSettings = MultimodalSettings(),
  ) {
    close()
    val localForEngine = modelSource.toEngineLocalFile(context)
    val modelPath = localForEngine.file.absolutePath
    logDbg(
      "LitertLlmEngine.loadModel begin path=$modelPath backend=$backendType maxTokens=${modelParams.maxTokens}",
    )
    loadedModelPath = modelSource.transcriptModelLabel
    backendUsedLabel = null
    enableThinking = multimodal.enableThinking
    startTranscriptSession()

    val cacheDir = context.getExternalFilesDir(null)?.absolutePath
    val conversationCfg =
      ConversationConfig(
        samplerConfig =
          SamplerConfig(
            topK = modelParams.topK,
            topP = modelParams.topP.toDouble(),
            temperature = modelParams.temperature.toDouble(),
          ),
      )

    val candidates: List<Pair<Backend, String>> =
      when (backendType) {
        BackendType.CPU -> listOf(Backend.CPU() to "CPU")
        BackendType.GPU -> listOf(Backend.GPU() to "GPU")
        BackendType.AUTO ->
          listOf(
            Backend.GPU() to "GPU",
            Backend.CPU() to "CPU",
          )
      }

    var lastFailure: Exception? = null
    for ((backend, label) in candidates) {
      val visionBackend: Backend? =
        if (multimodal.enableVision) {
          if (label == "GPU") Backend.GPU() else Backend.CPU()
        } else {
          null
        }
      val audioBackend: Backend? = if (multimodal.enableAudio) Backend.CPU() else null

      logDbg("loadModel trying backend=$label cacheDir=$cacheDir vision=${visionBackend != null} audio=${audioBackend != null}")
      val engineCfg =
        EngineConfig(
          modelPath = modelPath,
          backend = backend,
          visionBackend = visionBackend,
          audioBackend = audioBackend,
          maxNumTokens = modelParams.maxTokens,
          cacheDir = cacheDir,
        )
      val e = Engine(engineCfg)
      try {
        logDbg("loadModel Engine(engineCfg) + initialize ($label)")
        e.initialize()
        engine = e
        conversationConfig = conversationCfg
        backendUsedLabel = label
        logDbg("LitertLlmEngine.loadModel done backend=$label")
        return
      } catch (ex: Exception) {
        lastFailure = ex
        Log.w(
          LOG_TAG,
          "loadModel backend $label failed (${ex.javaClass.simpleName}): ${ex.message}",
          ex,
        )
        try {
          e.close()
        } catch (_: Exception) {}
      }
    }

    throw lastFailure
      ?: IllegalStateException("LitertLlmEngine.loadModel: no backend succeeded")
  }

  fun generate(prompt: String, timeoutSeconds: Long = 120): GenerateResult {
    val e = engine ?: error("Model not loaded")
    val cfg = conversationConfig ?: error("Model not loaded")
    val conv = e.createConversation(cfg)

    logDbg(
      "generate begin len=${prompt.length} timeoutSec=$timeoutSeconds thinking=$enableThinking",
    )
    val output = StringBuilder()
    val thinkingOut = StringBuilder()
    val done = CountDownLatch(1)
    val errorRef = AtomicReference<Throwable?>(null)
    val startedAtMs = System.currentTimeMillis()
    var durationMs: Long? = null

    try {
      val elapsed =
        measureTimeMillis {
          conv.sendMessageAsync(
            Contents.of(listOf(Content.Text(prompt))),
            object : MessageCallback {
              override fun onMessage(message: Message) {
                val piece = message.toString()
                logDbg("generate onMessage chunk len=${piece.length}")
                output.append(piece)
                if (enableThinking) {
                  val thought =
                    message.channels["thought"]
                      ?: message.channels["thinking"]
                  if (!thought.isNullOrBlank()) {
                    thinkingOut.append(thought)
                  }
                }
              }

              override fun onDone() {
                logDbg("generate onDone total len=${output.length}")
                done.countDown()
              }

              override fun onError(throwable: Throwable) {
                Log.e(LOG_TAG, "generate onError", throwable)
                errorRef.set(throwable)
                done.countDown()
              }
            },
            if (enableThinking) mapOf("enable_thinking" to "true") else emptyMap(),
          )

          logDbg("generate awaiting latch")
          val ok = done.await(timeoutSeconds, TimeUnit.SECONDS)
          if (!ok) {
            Log.e(LOG_TAG, "generate timeout after ${timeoutSeconds}s, cancelProcess")
            conv.cancelProcess()
            error("Timed out waiting for inference")
          }
        }
      durationMs = elapsed

      val err = errorRef.get()
      if (err != null) throw err

      val raw = output.toString()
      val (responseWithoutInline, inlineThinkingBlocks) = stripInlineThinkingBlocks(raw)
      val channelThinking = thinkingOut.toString().trim().ifBlank { null }
      val inlineThinkingMerged =
        inlineThinkingBlocks.filter { it.isNotBlank() }.joinToString("\n\n").trim().ifBlank { null }

      val thinkingStr =
        if (enableThinking) {
          buildString {
            if (!channelThinking.isNullOrBlank()) append(channelThinking.trim())
            if (!inlineThinkingMerged.isNullOrBlank()) {
              if (isNotEmpty()) append("\n\n")
              append(inlineThinkingMerged)
            }
          }
            .trim()
            .ifBlank { null }
        } else {
          null
        }

      val result = responseWithoutInline.trim()
      logDbg(
        "generate success len=${result.length} thinkingLen=${thinkingStr?.length ?: 0} " +
          "inlineBlocks=${inlineThinkingBlocks.size}",
      )
      appendTranscript(
        TranscriptTurn(
          tsMs = startedAtMs,
          seq = nextTurnSeq(),
          prompt = prompt,
          response = result,
          modelPath = loadedModelPath,
          durationMs = durationMs,
          error = null,
        ),
      )
      return GenerateResult(response = result, thinking = thinkingStr)
    } finally {
      val err = errorRef.get()
      if (err != null) {
        appendTranscript(
          TranscriptTurn(
            tsMs = startedAtMs,
            seq = nextTurnSeq(),
            prompt = prompt,
            response = null,
            modelPath = loadedModelPath,
            durationMs = durationMs,
            error = err.message ?: err.javaClass.simpleName,
          ),
        )
      }
      try {
        conv.close()
      } catch (ex: Exception) {
        Log.w(LOG_TAG, "generate: close conversation", ex)
      }
    }
  }

  override fun close() {
    logDbg("LitertLlmEngine.close")
    conversationConfig = null
    loadedModelPath = null
    backendUsedLabel = null
    enableThinking = false

    stopTranscriptSession()

    try {
      engine?.close()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "close engine", e)
    } finally {
      engine = null
    }

    logDbg("LitertLlmEngine.close done")
  }

  @Serializable
  private data class TranscriptSessionHeader(
    val type: String = "session_start",
    val sessionId: String,
    val tsMs: Long,
    val modelPath: String? = null,
  )

  @Serializable
  private data class TranscriptTurn(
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

  private fun startTranscriptSession() {
    try {
      val baseDir = File(context.getExternalFilesDir(null), "transcripts")
      if (!baseDir.exists()) baseDir.mkdirs()

      val sid = newSessionId()
      sessionId = sid
      turnSeq = 0

      val file = File(baseDir, "session-$sid.jsonl")
      transcriptFile = file
      transcriptOut = FileOutputStream(file, true)

      val header =
        TranscriptSessionHeader(
          sessionId = sid,
          tsMs = System.currentTimeMillis(),
          modelPath = loadedModelPath,
        )
      appendRawLine(transcriptJson.encodeToString(TranscriptSessionHeader.serializer(), header))
      logDbg("transcripts: started session=$sid file=${file.absolutePath}")
    } catch (e: Exception) {
      Log.w(LOG_TAG, "transcripts: start failed", e)
      sessionId = null
      transcriptFile = null
      transcriptOut = null
    }
  }

  private fun stopTranscriptSession() {
    try {
      transcriptOut?.flush()
    } catch (_: Exception) {}
    try {
      transcriptOut?.close()
    } catch (_: Exception) {}
    transcriptOut = null
    transcriptFile = null
    sessionId = null
    turnSeq = 0
  }

  private fun nextTurnSeq(): Int = synchronized(this) { turnSeq += 1; turnSeq }

  private fun appendTranscript(turn: TranscriptTurn) {
    val sid = sessionId ?: return
    val out = transcriptOut ?: return

    val maxChars = 200_000
    val safePrompt = turn.prompt.take(maxChars)
    val safeResponse = turn.response?.take(maxChars)
    val withSession =
      turn.copy(
        sessionId = sid,
        prompt = safePrompt,
        response = safeResponse,
      )
    val line = transcriptJson.encodeToString(TranscriptTurn.serializer(), withSession)
    synchronized(this) {
      if (transcriptOut !== out) return
      appendRawLine(line)
    }
  }

  private fun appendRawLine(line: String) {
    val out = transcriptOut ?: return
    out.write(line.toByteArray(Charsets.UTF_8))
    out.write("\n".toByteArray(Charsets.UTF_8))
    out.flush()
  }

  private fun newSessionId(): String {
    val now = System.currentTimeMillis()
    val rnd = Random.nextInt().toUInt().toString(16).padStart(8, '0')
    return "${now}_$rnd"
  }
}

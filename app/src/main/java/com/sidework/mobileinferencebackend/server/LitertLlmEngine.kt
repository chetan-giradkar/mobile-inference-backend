package com.sidework.mobileinferencebackend.server

import android.content.Context
import android.util.Log
import com.sidework.mobileinferencebackend.LOG_TAG
import com.sidework.mobileinferencebackend.logDbg
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min
import kotlin.random.Random
import kotlin.system.measureTimeMillis

/**
 * Minimal wrapper around LiteRT-LM. This intentionally avoids Gallery’s app-level Model management;
 * we just load a single model file and run single-turn inference.
 */
class LitertLlmEngine(
  private val context: Context,
) : Closeable {
  private var engine: Engine? = null
  private var conversationConfig: ConversationConfig? = null
  private var loadedModelPath: String? = null

  private val transcriptJson = Json { encodeDefaults = true }
  private var sessionId: String? = null
  private var transcriptFile: File? = null
  private var transcriptOut: FileOutputStream? = null
  private var turnSeq: Int = 0

  fun loadModel(modelPath: String, maxTokens: Int = 1024) {
    logDbg("LitertLlmEngine.loadModel begin path=$modelPath maxTokens=$maxTokens")
    close()
    loadedModelPath = modelPath
    startTranscriptSession()

    val cacheDir = context.getExternalFilesDir(null)?.absolutePath
    val conversationCfg =
      ConversationConfig(
        samplerConfig =
          SamplerConfig(
            topK = 40,
            topP = 0.95,
            temperature = 0.3,
          ),
      )

    val backends =
      listOf(
        Backend.CPU() to "CPU",
      )

    var lastFailure: Exception? = null
    for ((backend, label) in backends) {
      logDbg("loadModel trying backend=$label cacheDir=$cacheDir")
      val engineCfg =
        EngineConfig(
          modelPath = modelPath,
          backend = backend,
          maxNumTokens = maxTokens,
          cacheDir = cacheDir,
        )
      val e = Engine(engineCfg)
      try {
        logDbg("loadModel Engine(engineCfg) + initialize ($label)")
        e.initialize()
        engine = e
        conversationConfig = conversationCfg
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

  fun generate(prompt: String, timeoutSeconds: Long = 120): String {
    val e = engine ?: error("Model not loaded")
    val cfg = conversationConfig ?: error("Model not loaded")
    // Create a fresh conversation per request so prior prompts/messages do not persist across calls.
    val conv = e.createConversation(cfg)

    logDbg(
      "generate begin len=${prompt.length} timeoutSec=$timeoutSeconds",
    )
    val output = StringBuilder()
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
            emptyMap(),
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

      val result = output.toString()
      logDbg("generate success len=${result.length}")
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
      return result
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

      // "Session" == lifetime of a loaded model in memory.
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

    // Keep the file sane if somebody sends massive payloads.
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


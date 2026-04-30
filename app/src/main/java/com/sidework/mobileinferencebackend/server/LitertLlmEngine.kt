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
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Minimal wrapper around LiteRT-LM. This intentionally avoids Gallery’s app-level Model management;
 * we just load a single model file and run single-turn inference.
 */
class LitertLlmEngine(
  private val context: Context,
) : Closeable {
  private var engine: Engine? = null
  private var conversation: Conversation? = null

  fun loadModel(modelPath: String, maxTokens: Int = 1024) {
    logDbg("LitertLlmEngine.loadModel begin path=$modelPath maxTokens=$maxTokens")
    close()

    val cacheDir = context.getExternalFilesDir(null)?.absolutePath
    val conversationConfig =
      ConversationConfig(
        samplerConfig =
          SamplerConfig(
            topK = 40,
            topP = 0.95,
            temperature = 0.3,
          )
      )
      
    val backends =
      listOf(
        Backend.CPU() to "CPU",
      )

    var lastFailure: Exception? = null
    for ((backend, label) in backends) {
      logDbg("loadModel trying backend=$label cacheDir=$cacheDir")
      val cfg =
        EngineConfig(
          modelPath = modelPath,
          backend = backend,
          maxNumTokens = maxTokens,
          cacheDir = cacheDir,
        )
      val e = Engine(cfg)
      try {
        logDbg("loadModel Engine(cfg) + initialize ($label)")
        e.initialize()
        logDbg("loadModel createConversation ($label)")
        val conv = e.createConversation(conversationConfig)
        engine = e
        conversation = conv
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
    val conv = conversation ?: error("Model not loaded")

    logDbg(
      "generate begin len=${prompt.length} timeoutSec=$timeoutSeconds",
    )
    val output = StringBuilder()
    val done = CountDownLatch(1)
    val errorRef = AtomicReference<Throwable?>(null)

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
    val err = errorRef.get()
    if (err != null) throw err

    val result = output.toString()
    logDbg("generate success len=${result.length}")
    return result
  }

  override fun close() {
    logDbg("LitertLlmEngine.close")
    try {
      conversation?.close()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "close conversation", e)
    } finally {
      conversation = null
    }

    try {
      engine?.close()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "close engine", e)
    } finally {
      engine = null
    }
    logDbg("LitertLlmEngine.close done")
  }
}


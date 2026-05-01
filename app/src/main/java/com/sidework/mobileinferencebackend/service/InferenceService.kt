package com.sidework.mobileinferencebackend.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sidework.mobileinferencebackend.LOG_TAG
import com.sidework.mobileinferencebackend.data.BackendType
import com.sidework.mobileinferencebackend.data.ModelParameters
import com.sidework.mobileinferencebackend.data.ModelSource
import com.sidework.mobileinferencebackend.data.MultimodalSettings
import com.sidework.mobileinferencebackend.data.UserPreferences
import com.sidework.mobileinferencebackend.logDbg
import com.sidework.mobileinferencebackend.server.LlmHttpServer
import com.sidework.mobileinferencebackend.server.LlmRequestQueue
import com.sidework.mobileinferencebackend.server.LitertLlmEngine
import java.io.File

class InferenceService : Service() {
  private var server: LlmHttpServer? = null
  private var engine: LitertLlmEngine? = null
  private var queue: LlmRequestQueue? = null
  private val engineStartLock = Any()

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    logDbg(
      "InferenceService.onStartCommand action=${intent?.action} startId=$startId flags=$flags",
    )
    when (intent?.action) {
      ACTION_START -> {
        val modelPath = intent.getStringExtra(EXTRA_MODEL_PATH)
        val modelUri = intent.getStringExtra(EXTRA_MODEL_URI)
        val port = intent.getIntExtra(EXTRA_PORT, 11434).coerceIn(1024, 65535)
        logDbg("ACTION_START modelPath=$modelPath modelUri=$modelUri port=$port")
        if (modelPath.isNullOrBlank() && modelUri.isNullOrBlank()) {
          Log.w(LOG_TAG, "ACTION_START missing model path/URI, stopSelf")
          stopSelf()
          return START_NOT_STICKY
        }
        startInForeground(port)
        Thread {
          try {
            synchronized(engineStartLock) {
              startServer(intent = intent, modelPath = modelPath, modelUri = modelUri, port = port)
            }
            val backendUsed = engine?.backendUsedLabel()
            broadcastServerReady(
              port = port,
              backendUsed = backendUsed,
            )
          } catch (e: Exception) {
            Log.e(LOG_TAG, "startServer failed", e)
            stopServer()
            try {
              stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {}
            broadcastServerFailed(message = e.message ?: e.javaClass.simpleName)
            stopSelf()
          }
        }.apply { name = "InferenceStart" }.start()
      }

      ACTION_STOP -> {
        logDbg("ACTION_STOP")
        stopServer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
      }

      else -> logDbg("onStartCommand no-op (unknown or null action)")
    }
    return START_STICKY
  }

  override fun onDestroy() {
    logDbg("InferenceService.onDestroy")
    stopServer()
    super.onDestroy()
  }

  private fun startServer(intent: Intent, modelPath: String?, modelUri: String?, port: Int) {
    if (server != null) {
      logDbg("startServer skipped: already running")
      return
    }

    fun longExtraOrNull(key: String): Long? {
      if (!intent.hasExtra(key)) return null
      val v = intent.getLongExtra(key, -1L)
      return if (v >= 0L) v else null
    }

    val backendName = intent.getStringExtra(EXTRA_BACKEND_TYPE) ?: BackendType.AUTO.name
    val backendType = runCatching { BackendType.valueOf(backendName) }.getOrDefault(BackendType.AUTO)
    val defaults = ModelParameters()
    val modelParams =
      ModelParameters(
        temperature = intent.getFloatExtra(EXTRA_TEMPERATURE, defaults.temperature),
        topK = intent.getIntExtra(EXTRA_TOP_K, defaults.topK),
        topP = intent.getFloatExtra(EXTRA_TOP_P, defaults.topP),
        maxTokens = intent.getIntExtra(EXTRA_MAX_TOKENS, defaults.maxTokens).coerceIn(256, 8192),
      )
    val multimodal =
      MultimodalSettings(
        enableVision = intent.getBooleanExtra(EXTRA_ENABLE_VISION, false),
        enableAudio = intent.getBooleanExtra(EXTRA_ENABLE_AUDIO, false),
        enableThinking = intent.getBooleanExtra(EXTRA_ENABLE_THINKING, false),
      )

    logDbg("startServer: create queue")
    queue = LlmRequestQueue()
    logDbg("startServer: create engine")
    engine = LitertLlmEngine(applicationContext)
    val modelSource: ModelSource =
      if (!modelUri.isNullOrBlank()) {
        val uri = Uri.parse(modelUri)
        val name = intent.getStringExtra(EXTRA_MODEL_NAME) ?: "model.litertlm"
        ModelSource.ContentUri(
          uri = uri,
          displayName = name,
          sizeBytes = longExtraOrNull(EXTRA_MODEL_SIZE_BYTES),
        )
      } else {
        ModelSource.LocalFile(File(modelPath!!))
      }
    logDbg("startServer: loadModel backend=$backendType")
    engine!!.loadModel(
      modelSource = modelSource,
      backendType = backendType,
      modelParams = modelParams,
      multimodal = multimodal,
    )

    logDbg("startServer: create HTTP server port=$port")
    server = LlmHttpServer(port = port, engine = engine!!, queue = queue!!)
    logDbg("startServer: NanoHTTPD.start")
    server!!.start(NanoHttpdTimeouts.SOCKET_READ_TIMEOUT_MS, false)
    logDbg("startServer: listening 127.0.0.1:$port")
  }

  private fun broadcastServerReady(port: Int, backendUsed: String?) {
    sendBroadcast(
      Intent(ACTION_SERVER_READY).apply {
        setPackage(packageName)
        putExtra(EXTRA_PORT, port)
        if (!backendUsed.isNullOrBlank()) {
          putExtra(EXTRA_BACKEND_USED, backendUsed)
        }
      },
    )
  }

  private fun broadcastServerFailed(message: String) {
    sendBroadcast(
      Intent(ACTION_SERVER_FAILED).apply {
        setPackage(packageName)
        putExtra(EXTRA_ERROR_MESSAGE, message)
      },
    )
  }

  private fun stopServer() {
    synchronized(engineStartLock) {
      stopServerUnlocked()
    }
  }

  private fun stopServerUnlocked() {
    logDbg("stopServer")
    try {
      server?.stop()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "stopServer: HTTP stop failed", e)
    }
    server = null

    try {
      engine?.close()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "stopServer: engine close failed", e)
    }
    engine = null

    try {
      queue?.close()
    } catch (e: Exception) {
      Log.w(LOG_TAG, "stopServer: queue close failed", e)
    }
    queue = null
    logDbg("stopServer: done")
  }

  private fun startInForeground(port: Int) {
    logDbg("startInForeground port=$port")
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(
          NOTIFICATION_CHANNEL_ID,
          "Inference server",
          NotificationManager.IMPORTANCE_LOW,
        )
      )
    }

    val stopIntent =
      Intent(this, InferenceActionReceiver::class.java).apply { action = ACTION_STOP }
    val stopPendingIntent =
      PendingIntent.getBroadcast(
        this,
        0,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification: Notification =
      NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle("LLM server running")
        .setContentText("Listening on 127.0.0.1:$port")
        .setOngoing(true)
        .addAction(NotificationCompat.Action(0, "Stop", stopPendingIntent))
        .build()

    startForeground(NOTIFICATION_ID, notification)
    logDbg("startForeground complete id=$NOTIFICATION_ID")
  }

  companion object {
    const val ACTION_START = "com.sidework.mobileinferencebackend.action.START"
    const val ACTION_STOP = "com.sidework.mobileinferencebackend.action.STOP"
    /** Package-scoped broadcast: server is listening after model load. */
    const val ACTION_SERVER_READY = "com.sidework.mobileinferencebackend.action.SERVER_READY"
    /** Package-scoped broadcast: model load or HTTP bind failed. */
    const val ACTION_SERVER_FAILED = "com.sidework.mobileinferencebackend.action.SERVER_FAILED"

    const val EXTRA_MODEL_PATH = "model_path"
    const val EXTRA_MODEL_URI = "model_uri"
    const val EXTRA_MODEL_NAME = "model_name"
    /** Optional known size (bytes) for validating a cached materialized copy of [EXTRA_MODEL_URI]. */
    const val EXTRA_MODEL_SIZE_BYTES = "model_size_bytes"
    const val EXTRA_PORT = "port"
    const val EXTRA_ERROR_MESSAGE = "error_message"
    const val EXTRA_BACKEND_USED = "backend_used"

    const val EXTRA_BACKEND_TYPE = "backend_type"
    const val EXTRA_TEMPERATURE = "temperature"
    const val EXTRA_TOP_K = "top_k"
    const val EXTRA_TOP_P = "top_p"
    const val EXTRA_MAX_TOKENS = "max_tokens"
    const val EXTRA_ENABLE_VISION = "enable_vision"
    const val EXTRA_ENABLE_AUDIO = "enable_audio"
    const val EXTRA_ENABLE_THINKING = "enable_thinking"

    private const val NOTIFICATION_CHANNEL_ID = "inference_server"
    private const val NOTIFICATION_ID = 1

    fun startIntent(context: Context, modelPath: String? = null): Intent =
      Intent(context, InferenceService::class.java).apply {
        action = ACTION_START
        if (!modelPath.isNullOrBlank()) putExtra(EXTRA_MODEL_PATH, modelPath)
      }

    /** Applies inference-related extras from saved UI preferences. */
    fun applyStartExtras(intent: Intent, prefs: UserPreferences) {
      intent.putExtra(EXTRA_PORT, prefs.serverPort.coerceIn(1024, 65535))
      intent.putExtra(EXTRA_BACKEND_TYPE, prefs.backendType.name)
      intent.putExtra(EXTRA_TEMPERATURE, prefs.modelParams.temperature)
      intent.putExtra(EXTRA_TOP_K, prefs.modelParams.topK)
      intent.putExtra(EXTRA_TOP_P, prefs.modelParams.topP)
      intent.putExtra(EXTRA_MAX_TOKENS, prefs.modelParams.maxTokens)
      intent.putExtra(EXTRA_ENABLE_VISION, prefs.multimodal.enableVision)
      intent.putExtra(EXTRA_ENABLE_AUDIO, prefs.multimodal.enableAudio)
      intent.putExtra(EXTRA_ENABLE_THINKING, prefs.multimodal.enableThinking)
    }

    fun stopIntent(context: Context): Intent =
      Intent(context, InferenceService::class.java).apply { action = ACTION_STOP }

    fun modelsDir(context: Context): File =
      File(context.getExternalFilesDir(null), "models")
  }
}

private object NanoHttpdTimeouts {
  const val SOCKET_READ_TIMEOUT_MS = 5_000
}

package com.sidework.mobileinferencebackend.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.sidework.mobileinferencebackend.LOG_TAG
import com.sidework.mobileinferencebackend.logDbg
import androidx.core.app.NotificationCompat
import com.sidework.mobileinferencebackend.server.LlmHttpServer
import com.sidework.mobileinferencebackend.server.LlmRequestQueue
import com.sidework.mobileinferencebackend.server.LitertLlmEngine
import java.io.File

class InferenceService : Service() {
  private var server: LlmHttpServer? = null
  private var engine: LitertLlmEngine? = null
  private var queue: LlmRequestQueue? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    logDbg(
      "InferenceService.onStartCommand action=${intent?.action} startId=$startId flags=$flags",
    )
    when (intent?.action) {
      ACTION_START -> {
        val modelPath = intent.getStringExtra(EXTRA_MODEL_PATH)
        val port = intent.getIntExtra(EXTRA_PORT, 11434)
        logDbg("ACTION_START modelPath=$modelPath port=$port")
        if (modelPath.isNullOrBlank()) {
          Log.w(LOG_TAG, "ACTION_START missing model path, stopSelf")
          stopSelf()
          return START_NOT_STICKY
        }
        startInForeground(port)
        try {
          startServer(modelPath = modelPath, port = port)
          broadcastServerReady(port = port)
        } catch (e: Exception) {
          Log.e(LOG_TAG, "startServer failed", e)
          stopServer()
          try {
            stopForeground(STOP_FOREGROUND_REMOVE)
          } catch (_: Exception) {}
          broadcastServerFailed(message = e.message ?: e.javaClass.simpleName)
          stopSelf()
        }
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

  private fun startServer(modelPath: String, port: Int) {
    if (server != null) {
      logDbg("startServer skipped: already running")
      return
    }

    logDbg("startServer: create queue")
    queue = LlmRequestQueue()
    logDbg("startServer: create engine")
    engine = LitertLlmEngine(applicationContext)
    logDbg("startServer: loadModel")
    engine!!.loadModel(modelPath)

    logDbg("startServer: create HTTP server port=$port")
    server = LlmHttpServer(port = port, engine = engine!!, queue = queue!!)
    logDbg("startServer: NanoHTTPD.start")
    server!!.start(NanoHttpdTimeouts.SOCKET_READ_TIMEOUT_MS, false)
    logDbg("startServer: listening 127.0.0.1:$port")
  }

  private fun broadcastServerReady(port: Int) {
    sendBroadcast(
      Intent(ACTION_SERVER_READY).apply {
        setPackage(packageName)
        putExtra(EXTRA_PORT, port)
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
    const val EXTRA_PORT = "port"
    const val EXTRA_ERROR_MESSAGE = "error_message"

    private const val NOTIFICATION_CHANNEL_ID = "inference_server"
    private const val NOTIFICATION_ID = 1

    fun startIntent(context: Context, modelPath: String): Intent =
      Intent(context, InferenceService::class.java).apply {
        action = ACTION_START
        putExtra(EXTRA_MODEL_PATH, modelPath)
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


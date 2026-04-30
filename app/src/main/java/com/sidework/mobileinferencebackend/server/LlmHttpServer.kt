package com.sidework.mobileinferencebackend.server

import android.util.Log
import com.sidework.mobileinferencebackend.LOG_TAG
import com.sidework.mobileinferencebackend.logDbg
import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.json.Json

class LlmHttpServer(
  port: Int,
  private val engine: LitertLlmEngine,
  private val queue: LlmRequestQueue,
) : NanoHTTPD(port) {
  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = false
    }

  private val jsonHealth =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
    }

  override fun serve(session: IHTTPSession): Response {
    val method = session.method
    val uri = session.uri
    logDbg("HTTP ${method.name} $uri")
    return try {
      when {
        session.method == Method.GET && session.uri == "/health" -> {
          logDbg("health: OK")
          newFixedLengthResponse(
            Response.Status.OK,
            "application/json",
            jsonHealth.encodeToString(HealthResponse.serializer(), HealthResponse()),
          )
        }

        session.method == Method.POST && session.uri == "/v1/chat" -> {
          val body = readBody(session)
          logDbg("chat: body length=${body.length}")
          val req = json.decodeFromString(ChatRequest.serializer(), body)
          val preview = req.prompt.take(120).replace("\n", "\\n")
          logDbg("chat: prompt len=${req.prompt.length} preview=\"$preview\"")

          logDbg("chat: queueing inference")
          val future =
            queue.submit {
              logDbg("chat: worker started")
              val out = engine.generate(req.prompt)
              logDbg("chat: worker done response len=${out.response.length}")
              json.encodeToString(
                ChatResponse.serializer(),
                ChatResponse(response = out.response, thinking = out.thinking),
              )
            }

          val responseJson = future.get()
          logDbg("chat: response sent")
          newFixedLengthResponse(Response.Status.OK, "application/json", responseJson)
        }

        else -> {
          logDbg("HTTP 404 ${method.name} $uri")
          newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404")
        }
      }
    } catch (e: Exception) {
      Log.e(LOG_TAG, "HTTP error ${method.name} $uri", e)
      newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        "text/plain",
        "Error: ${e.message ?: e.javaClass.simpleName}",
      )
    }
  }

  private fun readBody(session: IHTTPSession): String {
    val files = HashMap<String, String>()
    session.parseBody(files)
    val raw = files["postData"] ?: ""
    logDbg("readBody postData len=${raw.length}")
    return raw
  }
}


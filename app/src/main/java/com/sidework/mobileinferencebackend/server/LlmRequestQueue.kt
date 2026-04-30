package com.sidework.mobileinferencebackend.server

import com.sidework.mobileinferencebackend.logDbg
import java.io.Closeable
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Single-threaded request queue so we never run concurrent inference.
 */
class LlmRequestQueue : Closeable {
  private val executor: ExecutorService = Executors.newSingleThreadExecutor()

  fun <T> submit(task: Callable<T>): Future<T> {
    logDbg("LlmRequestQueue.submit (queued)")
    return executor.submit(task)
  }

  override fun close() {
    logDbg("LlmRequestQueue.close shutdownNow")
    executor.shutdownNow()
  }
}


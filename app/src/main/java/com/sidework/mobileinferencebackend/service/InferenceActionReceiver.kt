package com.sidework.mobileinferencebackend.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sidework.mobileinferencebackend.logDbg

class InferenceActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    logDbg("InferenceActionReceiver.onReceive action=${intent.action}")
    when (intent.action) {
      InferenceService.ACTION_STOP -> {
        logDbg("notification/broadcast STOP -> startService stopIntent")
        context.startService(InferenceService.stopIntent(context))
      }
    }
  }
}


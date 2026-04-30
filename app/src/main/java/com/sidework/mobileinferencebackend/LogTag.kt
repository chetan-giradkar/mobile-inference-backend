package com.sidework.mobileinferencebackend

import android.util.Log

/** Single tag for `adb logcat MobileInference:E` or `adb logcat -s MobileInference` */
internal const val LOG_TAG = "MobileInference"

/**
 * Logs at ERROR so lines show under `adb logcat *:E` and stand out among system spam.
 * Prefix distinguishes trace from real failures (`Log.e` without this prefix).
 */
internal fun logDbg(msg: String) {
  Log.e(LOG_TAG, "DBG|$msg")
}

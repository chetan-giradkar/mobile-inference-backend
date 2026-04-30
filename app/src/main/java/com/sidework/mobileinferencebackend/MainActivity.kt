package com.sidework.mobileinferencebackend

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sidework.mobileinferencebackend.service.InferenceService
import java.io.File
import kotlinx.coroutines.channels.Channel

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    logDbg("MainActivity.onCreate")
    setContent { MainScreen() }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun MainScreen() {    val context = this@MainActivity
    var status by remember { mutableStateOf("Stopped") }
    var running by remember { mutableStateOf(false) }

    val serverEvents = remember {
      Channel<ServerUiEvent>(capacity = Channel.CONFLATED)
    }
    LaunchedEffect(serverEvents) {
      for (event in serverEvents) {
        when (event) {
          is ServerUiEvent.Ready -> {
            status = "Running · http://127.0.0.1:${event.port}"
          }
          is ServerUiEvent.Failed -> {
            running = false
            status = "Stopped"
          }
        }
      }
    }

    val latestChannel = rememberUpdatedState(serverEvents)
    DisposableEffect(context) {
      val filter =
        IntentFilter().apply {
          addAction(InferenceService.ACTION_SERVER_READY)
          addAction(InferenceService.ACTION_SERVER_FAILED)
        }
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(c: Context?, intent: Intent?) {
            val ch = latestChannel.value
            when (intent?.action) {
              InferenceService.ACTION_SERVER_READY -> {
                val port = intent.getIntExtra(InferenceService.EXTRA_PORT, 11434)
                ch.trySend(ServerUiEvent.Ready(port))
              }

              InferenceService.ACTION_SERVER_FAILED -> {
                val err = intent.getStringExtra(InferenceService.EXTRA_ERROR_MESSAGE).orEmpty()
                logDbg("UI server failed broadcast: $err")
                ch.trySend(ServerUiEvent.Failed(message = err))
              }
            }
          }
        }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        context.registerReceiver(receiver, filter)
      }
      onDispose {
        context.unregisterReceiver(receiver)
      }
    }

    var expanded by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedModel by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
      val modelDir = InferenceService.modelsDir(context)
      logDbg("scanning models dir=${modelDir.absolutePath}")
      modelDir.mkdirs()
      models = (modelDir.listFiles()?.toList() ?: emptyList()).sortedBy { it.name.lowercase() }
      selectedModel = models.firstOrNull()
      logDbg("models found count=${models.size} selected=${selectedModel?.name}")
    }

    Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text("Local LLM Backend", style = MaterialTheme.typography.headlineSmall)
      Text("HTTP server: http://127.0.0.1:11434", style = MaterialTheme.typography.bodyMedium)

      Spacer(Modifier.height(8.dp))

      ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
          value = selectedModel?.name ?: "(no models found)",
          onValueChange = {},
          readOnly = true,
          label = { Text("Model file (place files in /Android/data/.../files/models/)") },
          trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
          modifier = Modifier.menuAnchor().fillMaxWidth(),
          enabled = models.isNotEmpty(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
          for (file in models) {
            DropdownMenuItem(
              text = { Text(file.name) },
              onClick = {
                selectedModel = file
                expanded = false
              },
            )
          }
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
          enabled = !running && selectedModel != null,
          onClick = {
            val path = selectedModel!!.absolutePath
            logDbg("UI Start tapped model=$path port=11434")
            val intent =
              InferenceService.startIntent(context, path).also {
                it.putExtra(InferenceService.EXTRA_PORT, 11434)
              }
            ContextCompat.startForegroundService(context, intent)
            running = true
            status = "Starting…"
          },
        ) {
          Text("Start")
        }

        Button(
          enabled = running,
          onClick = {
            logDbg("UI Stop tapped")
            context.startService(InferenceService.stopIntent(context))
            running = false
            status = "Stopped"
          },
        ) {
          Text("Stop")
        }
      }

      Button(
        onClick = {
          logDbg("UI Refresh models")
          val modelDir = InferenceService.modelsDir(context)
          modelDir.mkdirs()
          models = (modelDir.listFiles()?.toList() ?: emptyList()).sortedBy { it.name.lowercase() }
          if (selectedModel == null || selectedModel?.exists() != true) selectedModel = models.firstOrNull()
          logDbg("refresh done count=${models.size} selected=${selectedModel?.name}")
        },
      ) {
        Text("Refresh models")
      }

      Spacer(Modifier.height(8.dp))
      Text("Status: $status")

      Text(
        "Tip: test with curl: GET /health or POST /v1/chat",
        style = MaterialTheme.typography.bodySmall,
      )
    }
  }

  private sealed interface ServerUiEvent {
    data class Ready(val port: Int) : ServerUiEvent

    data class Failed(val message: String) : ServerUiEvent
  }
}


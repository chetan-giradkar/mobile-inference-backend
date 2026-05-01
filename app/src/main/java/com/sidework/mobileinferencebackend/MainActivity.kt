package com.sidework.mobileinferencebackend

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sidework.mobileinferencebackend.data.PreferencesRepository
import com.sidework.mobileinferencebackend.data.TranscriptFile
import com.sidework.mobileinferencebackend.data.TranscriptRepository
import com.sidework.mobileinferencebackend.data.UserPreferences
import com.sidework.mobileinferencebackend.service.InferenceService
import com.sidework.mobileinferencebackend.ui.SettingsScreen
import com.sidework.mobileinferencebackend.ui.TranscriptDetailScreen
import com.sidework.mobileinferencebackend.ui.TranscriptsScreen
import com.sidework.mobileinferencebackend.ui.guessCapabilityHintsFromFilename
import java.io.File
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    logDbg("MainActivity.onCreate")
    setContent { MainScreen() }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun MainScreen() {
    val context = this@MainActivity
    val scope = rememberCoroutineScope()
    val repo = remember { PreferencesRepository(applicationContext) }
    val transcriptRepo = remember { TranscriptRepository(applicationContext) }
    val prefs by repo.preferencesFlow.collectAsStateWithLifecycle(initialValue = UserPreferences.default())

    var showSettings by remember { mutableStateOf(false) }
    var showTranscripts by remember { mutableStateOf(false) }
    var selectedTranscript by remember { mutableStateOf<TranscriptFile?>(null) }
    var settingsDraft by remember { mutableStateOf(UserPreferences.default()) }

    var status by remember { mutableStateOf("Stopped") }
    var running by remember { mutableStateOf(false) }
    var errorDialog by remember { mutableStateOf<String?>(null) }

    fun copyLogFilterToClipboard() {
      val cmd = "adb logcat -s $LOG_TAG"
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      cm.setPrimaryClip(ClipData.newPlainText("logcat", cmd))
      Toast.makeText(context, "Copied: $cmd", Toast.LENGTH_SHORT).show()
    }

    val serverEvents = remember {
      Channel<ServerUiEvent>(capacity = Channel.CONFLATED)
    }
    val latestPrefs = rememberUpdatedState(prefs)
    LaunchedEffect(serverEvents) {
      for (event in serverEvents) {
        when (event) {
          is ServerUiEvent.Ready -> {
            val p = latestPrefs.value
            val backendPart = event.backendUsed?.let { " ($it)" } ?: ""
            val mm =
              buildList {
                if (p.multimodal.enableVision) add("Vision")
                if (p.multimodal.enableAudio) add("Audio")
                if (p.multimodal.enableThinking) add("Thinking")
              }
                .joinToString()
            val mmPart = if (mm.isNotEmpty()) " · $mm" else ""
            status = "Running$backendPart · http://127.0.0.1:${event.port}$mmPart"
          }

          is ServerUiEvent.Failed -> {
            running = false
            status = "Stopped"
            errorDialog = event.message.ifBlank { "Unknown error" }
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
                val backendUsed = intent.getStringExtra(InferenceService.EXTRA_BACKEND_USED)
                ch.trySend(ServerUiEvent.Ready(port = port, backendUsed = backendUsed))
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

    fun refreshModels() {
      val modelDir = InferenceService.modelsDir(context)
      modelDir.mkdirs()
      models =
        (modelDir.listFiles()?.toList() ?: emptyList())
          .filter { it.isFile && it.name.endsWith(".litertlm", ignoreCase = true) }
          .sortedBy { it.name.lowercase() }
      if (selectedModel == null || selectedModel?.exists() != true) {
        selectedModel = models.firstOrNull()
      }
    }

    LaunchedEffect(Unit) {
      val modelDir = InferenceService.modelsDir(context)
      logDbg("scanning models dir=${modelDir.absolutePath}")
      refreshModels()
      logDbg("models found count=${models.size} selected=${selectedModel?.name}")
    }

    when {
      selectedTranscript != null -> {
        TranscriptDetailScreen(
          transcriptFile = selectedTranscript!!,
          repo = transcriptRepo,
          onBack = { selectedTranscript = null },
        )
        return
      }
      showTranscripts -> {
        TranscriptsScreen(
          repo = transcriptRepo,
          onBack = { showTranscripts = false },
          onSessionClick = { selectedTranscript = it },
        )
        return
      }
      showSettings -> {
        SettingsScreen(
          prefs = settingsDraft,
          onPrefsChange = { settingsDraft = it },
          onBack = { showSettings = false },
          onSave = {
            scope.launch {
              repo.savePreferences(settingsDraft)
              showSettings = false
            }
          },
        )
        return
      }
    }

    val statusColor =
      when {
        status.startsWith("Running") -> Color(0xFF1B5E20)
        status.contains("Starting", ignoreCase = true) -> Color(0xFFE65100)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
      }

    Box(Modifier.fillMaxSize()) {
      Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          "Local LLM Backend",
          style = MaterialTheme.typography.headlineSmall,
          modifier = Modifier.weight(1f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = { showTranscripts = true }) {
            Text("Transcripts", maxLines = 1)
          }
          IconButton(
            onClick = {
              settingsDraft = prefs
              showSettings = true
            },
          ) {
            Icon(
              imageVector = Icons.Filled.Settings,
              contentDescription = "Settings",
            )
          }
        }
      }
      Text(
        "HTTP server: http://127.0.0.1:${prefs.serverPort}",
        style = MaterialTheme.typography.bodyMedium,
      )

      Spacer(Modifier.height(8.dp))

      ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
          value = selectedModel?.name ?: "(no .litertlm models found)",
          onValueChange = {},
          readOnly = true,
          label = { Text("Model file (…/files/models/)") },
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
      selectedModel?.takeIf { it.exists() }?.let { f ->
        val mb = f.length().toDouble() / (1024.0 * 1024.0)
        Text(
          String.format("Size: %.2f MB", mb),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        guessCapabilityHintsFromFilename(f.name)?.let { hint ->
          Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
          enabled = !running && selectedModel != null,
          onClick = {
            val path = selectedModel!!.absolutePath
            logDbg("UI Start tapped model=$path port=${prefs.serverPort}")
            val intent =
              InferenceService.startIntent(context, path).also {
                InferenceService.applyStartExtras(it, prefs)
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
          refreshModels()
          logDbg("refresh done count=${models.size} selected=${selectedModel?.name}")
        },
      ) {
        Text("Refresh models")
      }

      Spacer(Modifier.height(8.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Status", style = MaterialTheme.typography.labelLarge)
        val chipLabel =
          when {
            status.startsWith("Running") -> "Running"
            status.contains("Starting", ignoreCase = true) -> "Starting"
            else -> "Stopped"
          }
        val chipContainer =
          when {
            chipLabel == "Running" -> Color(0xFFE8F5E9)
            chipLabel == "Starting" -> Color(0xFFFFF3E0)
            else -> MaterialTheme.colorScheme.surfaceVariant
          }
        val chipLabelColor =
          when {
            chipLabel == "Running" -> Color(0xFF1B5E20)
            chipLabel == "Starting" -> Color(0xFFE65100)
            else -> MaterialTheme.colorScheme.onSurfaceVariant
          }
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = chipContainer,
        ) {
          Text(
            chipLabel,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            color = chipLabelColor,
          )
        }
        Spacer(Modifier.width(4.dp))
        AssistChip(
          onClick = { copyLogFilterToClipboard() },
          label = { Text("Copy logcat filter") },
          colors =
            AssistChipDefaults.assistChipColors(
              containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        )
      }
      Text(status, color = statusColor, style = MaterialTheme.typography.bodyLarge)

      Text(
        "Tip: GET /health or POST /v1/chat (optional JSON field \"thinking\" when enabled in Settings)",
        style = MaterialTheme.typography.bodySmall,
      )
      }

      errorDialog?.let { msg ->
        AlertDialog(
          onDismissRequest = { errorDialog = null },
          title = { Text("Server failed") },
          text = { Text(msg) },
          dismissButton = {
            TextButton(
              onClick = {
                copyLogFilterToClipboard()
                errorDialog = null
              },
            ) {
              Text("Copy log filter")
            }
          },
          confirmButton = {
            TextButton(onClick = { errorDialog = null }) {
              Text("OK")
            }
          },
        )
      }
    }
  }

  private sealed interface ServerUiEvent {
    data class Ready(
      val port: Int,
      val backendUsed: String?,
    ) : ServerUiEvent

    data class Failed(val message: String) : ServerUiEvent
  }
}

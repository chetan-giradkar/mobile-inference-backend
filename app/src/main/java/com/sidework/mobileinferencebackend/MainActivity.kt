package com.sidework.mobileinferencebackend

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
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
import com.sidework.mobileinferencebackend.data.ModelSource
import com.sidework.mobileinferencebackend.data.PreferencesRepository
import com.sidework.mobileinferencebackend.data.TranscriptFile
import com.sidework.mobileinferencebackend.data.TranscriptRepository
import com.sidework.mobileinferencebackend.data.UserPreferences
import com.sidework.mobileinferencebackend.service.InferenceService
import com.sidework.mobileinferencebackend.ui.SettingsScreen
import com.sidework.mobileinferencebackend.ui.TranscriptDetailScreen
import com.sidework.mobileinferencebackend.ui.TranscriptsScreen
import com.sidework.mobileinferencebackend.ui.guessCapabilityHintsFromFilename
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
    var models by remember { mutableStateOf<List<ModelSource>>(emptyList()) }
    var selectedModel by remember { mutableStateOf<ModelSource?>(null) }

    fun sameModelSource(a: ModelSource, b: ModelSource): Boolean {
      if (a::class != b::class) return false
      return when {
        a is ModelSource.LocalFile && b is ModelSource.LocalFile ->
          a.file.absolutePath == b.file.absolutePath
        a is ModelSource.ContentUri && b is ModelSource.ContentUri -> a.uri == b.uri
        else -> false
      }
    }

    fun modelSourceStillValid(source: ModelSource): Boolean =
      when (source) {
        is ModelSource.LocalFile -> source.file.exists()
        is ModelSource.ContentUri ->
          runCatching {
            context.contentResolver.openFileDescriptor(source.uri, "r")?.use { true } ?: false
          }.getOrDefault(false)
      }

    fun modelMenuLabel(model: ModelSource): String =
      when (model) {
        is ModelSource.LocalFile -> model.displayName
        is ModelSource.ContentUri -> "[External] ${model.displayName}"
      }

    fun hasPersistableRead(uri: Uri): Boolean =
      context.contentResolver.persistedUriPermissions.any { it.isReadPermission && it.uri == uri }

    fun refreshModels() {
      val modelDir = InferenceService.modelsDir(context)
      modelDir.mkdirs()
      val localFiles =
        (modelDir.listFiles()?.toList() ?: emptyList())
          .filter { it.isFile && it.name.endsWith(".litertlm", ignoreCase = true) }
          .map { ModelSource.LocalFile(it) }
          .sortedBy { it.displayName.lowercase() }

      val uriModel =
        prefs.lastSelectedModelUri?.let { uriString ->
          runCatching {
            val uri = Uri.parse(uriString)
            if (!hasPersistableRead(uri)) return@let null
            ModelSource.ContentUri(
              uri = uri,
              displayName = prefs.lastSelectedModelName ?: uri.lastPathSegment ?: "External model",
              sizeBytes = getFileSizeFromUri(context, uri),
            )
          }.getOrNull()
        }

      models = if (uriModel != null) listOf(uriModel) + localFiles else localFiles

      val sel = selectedModel
      if (sel == null || models.none { sameModelSource(it, sel) } || !modelSourceStillValid(sel)) {
        selectedModel = models.firstOrNull()
      }
    }

    val notificationPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
          Toast.makeText(
            context,
            "Notifications disabled. Server status updates may not appear.",
            Toast.LENGTH_LONG,
          ).show()
        }
      }

    val pickFileLauncher =
      rememberLauncherForActivityResult(OpenDocumentPersistableContract()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
          try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val fileName =
              getModelDisplayNameFromUri(context, uri)
                ?: "model_${System.currentTimeMillis()}.litertlm"
            if (!fileName.endsWith(".litertlm", ignoreCase = true)) {
              Toast.makeText(context, "Please select a .litertlm file", Toast.LENGTH_LONG).show()
              return@launch
            }
            val sizeBytes = getFileSizeFromUri(context, uri)
            val updated =
              latestPrefs.value.copy(
                lastSelectedModelUri = uri.toString(),
                lastSelectedModelName = fileName,
              )
            repo.savePreferences(updated)
            selectedModel =
              ModelSource.ContentUri(uri = uri, displayName = fileName, sizeBytes = sizeBytes)
            Toast.makeText(context, "Selected: $fileName", Toast.LENGTH_SHORT).show()
          } catch (e: SecurityException) {
            Log.e(LOG_TAG, "persistable URI permission denied", e)
            Toast.makeText(context, "Could not keep access to this file.", Toast.LENGTH_LONG).show()
          } catch (e: Exception) {
            Log.e(LOG_TAG, "Failed to access model", e)
            Toast.makeText(context, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
          }
        }
      }

    LaunchedEffect(prefs.lastSelectedModelUri, prefs.lastSelectedModelName) {
      val modelDir = InferenceService.modelsDir(context)
      logDbg("scanning models dir=${modelDir.absolutePath}")
      refreshModels()
      logDbg("models found count=${models.size} selected=${selectedModel?.displayName}")
    }

    LaunchedEffect(Unit) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
          notificationPermissionLauncher.launch(permission)
        }
      }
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
          value = selectedModel?.let { modelMenuLabel(it) } ?: "(no .litertlm models found)",
          onValueChange = {},
          readOnly = true,
          label = { Text("Model (.litertlm)") },
          trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
          modifier = Modifier.menuAnchor().fillMaxWidth(),
          enabled = models.isNotEmpty(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
          for (model in models) {
            DropdownMenuItem(
              text = { Text(modelMenuLabel(model)) },
              onClick = {
                selectedModel = model
                expanded = false
              },
            )
          }
        }
      }
      selectedModel?.takeIf { modelSourceStillValid(it) }?.let { model ->
        val bytes = model.sizeBytes
        if (bytes != null && bytes >= 0) {
          val mb = bytes.toDouble() / (1024.0 * 1024.0)
          Text(
            String.format("Size: %.2f MB", mb),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        guessCapabilityHintsFromFilename(model.displayName)?.let { hint ->
          Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
          enabled = !running && selectedModel != null && modelSourceStillValid(selectedModel!!),
          onClick = {
            val model = selectedModel!!
            logDbg("UI Start tapped model=${model.displayName} port=${prefs.serverPort}")
            val intent =
              InferenceService.startIntent(context).also {
                when (model) {
                  is ModelSource.LocalFile ->
                    it.putExtra(InferenceService.EXTRA_MODEL_PATH, model.file.absolutePath)
                  is ModelSource.ContentUri -> {
                    it.putExtra(InferenceService.EXTRA_MODEL_URI, model.uri.toString())
                    it.putExtra(InferenceService.EXTRA_MODEL_NAME, model.displayName)
                    model.sizeBytes?.let { bytes ->
                      it.putExtra(InferenceService.EXTRA_MODEL_SIZE_BYTES, bytes)
                    }
                  }
                }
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
          logDbg("refresh done count=${models.size} selected=${selectedModel?.displayName}")
        },
      ) {
        Text("Refresh models")
      }

      Button(
        onClick = { pickFileLauncher.launch(arrayOf("*/*")) },
        modifier = Modifier.fillMaxWidth(),
        enabled = !running,
      ) {
        Text("Pick model from device storage")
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

private fun getModelDisplayNameFromUri(context: Context, uri: Uri): String? {
  return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
    if (idx < 0 || !cursor.moveToFirst()) return@use null
    cursor.getString(idx)
  }
}

private fun getFileSizeFromUri(context: Context, uri: Uri): Long? {
  return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
    if (idx < 0 || !cursor.moveToFirst()) return@use null
    cursor.getLong(idx)
  }
}

/** [ActivityResultContracts.OpenDocument] plus flags so [ContentResolver.takePersistableUriPermission] works. */
private class OpenDocumentPersistableContract : ActivityResultContract<Array<String>, Uri?>() {
  override fun createIntent(context: Context, input: Array<String>): Intent {
    return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      if (input.size == 1) {
        type = input[0]
      } else {
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, input)
      }
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }
  }

  override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
    if (resultCode == Activity.RESULT_OK) intent?.data else null
}

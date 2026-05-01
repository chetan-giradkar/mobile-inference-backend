package com.sidework.mobileinferencebackend.ui

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.sidework.mobileinferencebackend.data.TranscriptFile
import com.sidework.mobileinferencebackend.data.TranscriptRepository
import com.sidework.mobileinferencebackend.data.TranscriptSession
import com.sidework.mobileinferencebackend.data.TranscriptTurn
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptDetailScreen(
  transcriptFile: TranscriptFile,
  repo: TranscriptRepository,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var session by remember { mutableStateOf<TranscriptSession?>(null) }
  var loading by remember { mutableStateOf(true) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var showDeleteConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(transcriptFile.file.absolutePath) {
    loading = true
    loadError = null
    val s = repo.loadSession(transcriptFile.file)
    session = s
    loading = false
    if (s == null) loadError = "Could not read this transcript file."
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text("Delete transcript?") },
      text = { Text("This removes the session file from the app.") },
      confirmButton = {
        TextButton(
          onClick = {
            if (repo.deleteSession(transcriptFile.file)) {
              Toast.makeText(context, "Transcript deleted", Toast.LENGTH_SHORT).show()
              onBack()
            } else {
              Toast.makeText(context, "Could not delete file", Toast.LENGTH_SHORT).show()
            }
            showDeleteConfirm = false
          },
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
      },
    )
  }

  val df = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
  val shortId =
    remember(transcriptFile.sessionId) {
      val id = transcriptFile.sessionId
      if (id.length <= 12) id else id.take(8) + "…"
    }
  val subtitle =
    remember(transcriptFile.timestamp, transcriptFile.modelName) {
      val model = transcriptFile.modelName ?: "Unknown"
      val whenStr = df.format(Date(transcriptFile.timestamp))
      "$model · $whenStr"
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Session $shortId")
            Text(
              subtitle,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
        actions = {
          TextButton(
            onClick = { repo.shareTranscript(transcriptFile.file) },
            enabled = transcriptFile.file.exists(),
          ) {
            Text("Share")
          }
          TextButton(
            onClick = {
              scope.launch {
                val uri = repo.exportToDownloads(transcriptFile.file)
                if (uri != null) {
                  Toast.makeText(context, "Saved to Downloads", Toast.LENGTH_LONG).show()
                } else {
                  Toast.makeText(context, "Export failed", Toast.LENGTH_SHORT).show()
                }
              }
            },
            enabled = transcriptFile.file.exists(),
          ) {
            Text("Export")
          }
          TextButton(onClick = { showDeleteConfirm = true }) { Text("Delete") }
        },
      )
    },
  ) { inner ->
    when {
      loading ->
        Column(
          modifier =
            Modifier
              .fillMaxSize()
              .padding(inner),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          CircularProgressIndicator()
        }

      loadError != null ->
        Column(
          modifier =
            Modifier
              .fillMaxSize()
              .padding(inner)
              .padding(24.dp),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(loadError!!, color = MaterialTheme.colorScheme.error)
        }

      session != null -> {
        val s = session!!
        LazyColumn(
          modifier =
            Modifier
              .fillMaxSize()
              .padding(inner)
              .padding(horizontal = 16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item { Spacer(Modifier.height(4.dp)) }
          items(s.turns, key = { it.seq }) { turn -> TurnCard(turn = turn) }
          item { Spacer(Modifier.height(16.dp)) }
        }
      }
    }
  }
}

@Composable
private fun TurnCard(turn: TranscriptTurn) {
  val rel =
    remember(turn.tsMs) {
      DateUtils.getRelativeTimeSpanString(
        turn.tsMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
      )
        .toString()
    }
  val dur =
    turn.durationMs?.let { ms ->
      val sec = ms / 1000.0
      String.format("%.1fs", sec)
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("#${turn.seq}", style = MaterialTheme.typography.labelLarge)
        Text(rel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (dur != null) {
          Text(dur, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
      }

      turn.error?.takeIf { it.isNotBlank() }?.let { err ->
        Card(
          colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            err,
            modifier = Modifier.padding(10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFB71C1C),
          )
        }
      }

      Text("Prompt", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
      ) {
        Text(
          turn.prompt,
          modifier = Modifier.padding(10.dp),
          style = MaterialTheme.typography.bodyMedium,
          fontFamily = FontFamily.Monospace,
        )
      }

      Text("Response", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
      ) {
        Text(
          turn.response.orEmpty().ifBlank { "—" },
          modifier = Modifier.padding(10.dp),
          style = MaterialTheme.typography.bodyMedium,
          fontFamily = FontFamily.Monospace,
        )
      }
    }
  }
}

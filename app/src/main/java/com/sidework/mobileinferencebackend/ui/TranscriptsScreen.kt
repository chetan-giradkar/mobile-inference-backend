package com.sidework.mobileinferencebackend.ui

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidework.mobileinferencebackend.data.TranscriptFile
import com.sidework.mobileinferencebackend.data.TranscriptRepository
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptsScreen(
  repo: TranscriptRepository,
  onBack: () -> Unit,
  onSessionClick: (TranscriptFile) -> Unit,
) {
  var sessions by remember { mutableStateOf(repo.listTranscriptFiles()) }
  var showDeleteAllConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) { sessions = repo.listTranscriptFiles() }

  fun refresh() {
    sessions = repo.listTranscriptFiles()
  }

  if (showDeleteAllConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteAllConfirm = false },
      title = { Text("Delete all transcripts?") },
      text = { Text("This permanently removes every saved session file.") },
      confirmButton = {
        TextButton(
          onClick = {
            repo.deleteAllTranscripts()
            showDeleteAllConfirm = false
            refresh()
          },
        ) {
          Text("Delete all")
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteAllConfirm = false }) { Text("Cancel") }
      },
    )
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Transcripts") },
        navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
      )
    },
    floatingActionButton = {
      if (sessions.isNotEmpty()) {
        FloatingActionButton(onClick = { showDeleteAllConfirm = true }) {
          Text("Clear\nall", style = MaterialTheme.typography.labelSmall.copy(lineHeight = 12.sp))
        }
      }
    },
  ) { inner ->
    if (sessions.isEmpty()) {
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(inner)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          "No transcripts yet. Start a chat to create one.",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      LazyColumn(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(inner)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        item { Spacer(Modifier.height(4.dp)) }
        items(sessions, key = { it.file.absolutePath }) { item ->
          TranscriptListCard(
            item = item,
            onClick = { onSessionClick(item) },
          )
        }
        item { Spacer(Modifier.height(72.dp)) }
      }
    }
  }
}

@Composable
private fun TranscriptListCard(
  item: TranscriptFile,
  onClick: () -> Unit,
) {
  val df = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
  val whenStr = remember(item.timestamp) { df.format(Date(item.timestamp)) }
  val sizeKb = remember(item.file) { item.file.length().toDouble() / 1024.0 }
  val modelLabel = item.modelName ?: "Unknown"

  Card(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
  ) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(whenStr, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(modelLabel, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          "${item.turnCount} turns",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          String.format("%.1f KB", sizeKb),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

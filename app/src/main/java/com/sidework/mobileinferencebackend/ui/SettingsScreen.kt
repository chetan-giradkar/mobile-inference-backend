package com.sidework.mobileinferencebackend.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sidework.mobileinferencebackend.data.BackendType
import com.sidework.mobileinferencebackend.data.ModelParameters
import com.sidework.mobileinferencebackend.data.MultimodalSettings
import com.sidework.mobileinferencebackend.data.UserPreferences
import com.sidework.mobileinferencebackend.data.toDisplayName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  prefs: UserPreferences,
  onPrefsChange: (UserPreferences) -> Unit,
  onBack: () -> Unit,
  onSave: () -> Unit,
) {
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Settings") },
        navigationIcon = {
          TextButton(onClick = onBack) { Text("Close") }
        },
        actions = {
          TextButton(onClick = onSave) { Text("Save") }
        },
      )
    },
  ) { inner ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(inner)
          .padding(horizontal = 16.dp)
          .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Spacer(Modifier.height(4.dp))
      Text("Inference backend", style = MaterialTheme.typography.titleMedium)
      BackendType.entries.forEach { option ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          RadioButton(
            selected = prefs.backendType == option,
            onClick = { onPrefsChange(prefs.copy(backendType = option)) },
          )
          Text(option.toDisplayName(), modifier = Modifier.padding(start = 8.dp))
        }
      }

      HorizontalDivider()
      Text("Server port", style = MaterialTheme.typography.titleMedium)
      OutlinedTextField(
        value = prefs.serverPort.toString(),
        onValueChange = { raw ->
          val n = raw.filter { it.isDigit() }.toIntOrNull()
          if (n != null) onPrefsChange(prefs.copy(serverPort = n.coerceIn(1024, 65535)))
        },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("1024–65535") },
      )

      HorizontalDivider()
      Text("Model sampling", style = MaterialTheme.typography.titleMedium)
      ParamSlider(
        label = "Temperature",
        value = prefs.modelParams.temperature,
        range = 0f..2f,
        steps = 19,
        text = String.format("%.1f", prefs.modelParams.temperature),
      ) { v ->
        onPrefsChange(prefs.copy(modelParams = prefs.modelParams.copy(temperature = v)))
      }
      ParamSlider(
        label = "Top K",
        value = prefs.modelParams.topK.toFloat(),
        range = 1f..100f,
        steps = 98,
        text = prefs.modelParams.topK.toString(),
      ) { v ->
        onPrefsChange(prefs.copy(modelParams = prefs.modelParams.copy(topK = v.toInt().coerceIn(1, 100))))
      }
      ParamSlider(
        label = "Top P",
        value = prefs.modelParams.topP,
        range = 0f..1f,
        steps = 19,
        text = String.format("%.2f", prefs.modelParams.topP),
      ) { v ->
        onPrefsChange(prefs.copy(modelParams = prefs.modelParams.copy(topP = v)))
      }
      ParamSlider(
        label = "Max tokens (engine)",
        value = prefs.modelParams.maxTokens.toFloat(),
        range = 256f..4096f,
        steps = 14,
        text = prefs.modelParams.maxTokens.toString(),
      ) { v ->
        val stepped = ((v.toInt() / 256) * 256).coerceIn(256, 4096)
        onPrefsChange(prefs.copy(modelParams = prefs.modelParams.copy(maxTokens = stepped)))
      }

      HorizontalDivider()
      Text("Multimodal", style = MaterialTheme.typography.titleMedium)
      ToggleRow(
        label = "Vision executor",
        subtitle = "Initializes vision backend when the model supports images.",
        checked = prefs.multimodal.enableVision,
      ) {
        onPrefsChange(
          prefs.copy(multimodal = prefs.multimodal.copy(enableVision = it)),
        )
      }
      ToggleRow(
        label = "Audio executor",
        subtitle = "Uses CPU for audio preprocessing when enabled.",
        checked = prefs.multimodal.enableAudio,
      ) {
        onPrefsChange(
          prefs.copy(multimodal = prefs.multimodal.copy(enableAudio = it)),
        )
      }
      ToggleRow(
        label = "Thinking channel",
        subtitle = "If the model emits thought channels, include them in /v1/chat JSON.",
        checked = prefs.multimodal.enableThinking,
      ) {
        onPrefsChange(
          prefs.copy(multimodal = prefs.multimodal.copy(enableThinking = it)),
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
          onClick = {
            onPrefsChange(
              UserPreferences(
                backendType = BackendType.AUTO,
                modelParams = ModelParameters(),
                multimodal = MultimodalSettings(),
                serverPort = 11434,
              ),
            )
          },
        ) {
          Text("Reset defaults")
        }
      }
      Spacer(Modifier.height(24.dp))
    }
  }
}

@Composable
private fun ParamSlider(
  label: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  steps: Int,
  text: String,
  onValueChange: (Float) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(label, style = MaterialTheme.typography.bodyLarge)
      Text(text, style = MaterialTheme.typography.bodyMedium)
    }
    Slider(
      value = value.coerceIn(range.start, range.endInclusive),
      onValueChange = onValueChange,
      valueRange = range,
      steps = steps,
    )
  }
}

@Composable
private fun ToggleRow(
  label: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(label, style = MaterialTheme.typography.bodyLarge)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

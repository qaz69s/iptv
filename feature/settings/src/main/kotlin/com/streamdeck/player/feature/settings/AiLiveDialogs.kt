package com.streamdeck.player.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.streamdeck.player.core.datastore.AiLiveSettings
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.network.gemini.GeminiKeys
import com.streamdeck.player.core.network.gemini.LiveFailure
import com.streamdeck.player.core.designsystem.R as DR

/**
 * Enter / replace / remove the Gemini API key. The field starts empty (the saved key is never shown back) and is
 * masked; the key is checked for the AIza… / AQ.… shape before it can be saved.
 */
@Composable
internal fun GeminiKeyDialog(hasKey: Boolean, onSave: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    val p = SdTheme.palette
    var text by remember { mutableStateOf("") }
    val trimmed = text.trim()
    val valid = GeminiKeys.looksValid(trimmed)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = { Text(stringResource(R.string.ai_key)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ai_key_hint), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filterNot { it.isWhitespace() }.take(MAX_KEY_LEN) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.ai_key_input)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = { if (trimmed.isNotEmpty() && !valid) Text(stringResource(R.string.ai_key_bad_format)) },
                )
                if (hasKey) {
                    TextButton(onClick = onClear) { Text(stringResource(R.string.ai_key_clear), color = p.hueRed) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(trimmed) }, enabled = valid) {
                Text(stringResource(R.string.ai_save), color = if (valid) p.accent else p.textTertiary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DR.string.ds_cancel), color = p.accent) } },
    )
}

/** Model name: presets as chips plus a free text field for other Live Translate models. */
@Composable
internal fun AiModelDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val p = SdTheme.palette
    var text by remember { mutableStateOf(current) }
    val ok = text.isNotBlank() && MODEL_NAME.matches(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = { Text(stringResource(R.string.ai_model)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ai_model_hint), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiLiveSettings.MODEL_PRESETS.forEach { m ->
                        Row { FilterChip(selected = text.trim() == m, onClick = { text = m }, label = { Text(m) }) }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filterNot { it.isWhitespace() }.take(MAX_MODEL_LEN) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    singleLine = true,
                    label = { Text(stringResource(R.string.ai_model_custom)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    isError = !ok,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, enabled = ok) {
                Text(stringResource(R.string.ai_save), color = if (ok) p.accent else p.textTertiary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DR.string.ds_cancel), color = p.accent) } },
    )
}

internal fun LiveFailure.labelRes(): Int = when (this) {
    LiveFailure.InvalidKey -> R.string.ai_err_invalid_key
    is LiveFailure.ModelUnavailable -> R.string.ai_err_model
    LiveFailure.Quota -> R.string.ai_err_quota
    LiveFailure.Network, LiveFailure.Inactivity -> R.string.ai_err_network
    is LiveFailure.Server -> R.string.ai_err_server
}

private const val MAX_KEY_LEN = 200
private const val MAX_MODEL_LEN = 120

/** Letters, digits, dots, dashes, underscores; an optional `models/` prefix. */
private val MODEL_NAME = Regex("""^(models/)?[A-Za-z0-9._\-]{3,}$""")

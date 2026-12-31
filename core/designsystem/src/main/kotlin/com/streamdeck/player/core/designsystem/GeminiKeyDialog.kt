package com.streamdeck.player.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Enter / replace / remove the Gemini API key (app settings and the player's AI page). A saved key is shown masked
 * ([savedMask], e.g. `AIza…J718`; the key itself never reaches the UI) with a Clear button; the field below takes a new
 * key, hidden by default with an eye toggle. Save is enabled only for a new key that passes [isValid].
 */
@Composable
fun GeminiKeyDialog(
    savedMask: String?,
    isValid: (String) -> Boolean,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = SdTheme.palette
    var text by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    val trimmed = text.trim()
    val valid = trimmed.isNotEmpty() && isValid(trimmed)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = { Text(stringResource(R.string.ds_ai_key)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ds_ai_key_hint), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                if (savedMask != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.ds_ai_key_saved, savedMask), style = MaterialTheme.typography.bodyMedium,
                            color = p.textPrimary, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClear) { Text(stringResource(R.string.ds_ai_key_clear), color = p.hueRed) }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filterNot { it.isWhitespace() }.take(MAX_KEY_LEN) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(if (savedMask != null) R.string.ds_ai_key_new else R.string.ds_ai_key_input)) },
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { reveal = !reveal }) {
                            Icon(
                                if (reveal) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                stringResource(if (reveal) R.string.ds_ai_key_hide else R.string.ds_ai_key_show),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = { if (trimmed.isNotEmpty() && !valid) Text(stringResource(R.string.ds_ai_key_bad_format)) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(trimmed) }, enabled = valid) {
                Text(
                    stringResource(if (savedMask != null) R.string.ds_ai_key_replace else R.string.ds_save),
                    color = if (valid) p.accent else p.textTertiary,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ds_cancel), color = p.accent) } },
    )
}

private const val MAX_KEY_LEN = 200

package org.cratemedia.app

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.*

@Composable
internal fun PairingCode(value: String, owner: Boolean, modifier: Modifier = Modifier, change: (String) -> Unit) {
    val size = if (owner) 16 else 10
    var visible by remember { mutableStateOf(!owner) }
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            val raw = input.filterNot { it.isWhitespace() || it == '-' }.uppercase()
            if (raw.length <= 16 && raw.all { it in 'A'..'Z' || it in '0'..'9' }) change(raw)
        },
        modifier = modifier,
        label = { Text(if (owner) "Owner code (16)" else "Media pairing code (10)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters,
            keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
        visualTransformation = VisualTransformation { text ->
            // Only the display has separators. Backspace always removes a real character.
            val end = maxOf(size, text.length)
            val grouped = buildString {
                text.text.forEachIndexed { i, c ->
                    append(if (visible) c else '•')
                    if ((i + 1) % 4 == 0 && i + 1 < end) append('-')
                }
            }
            TransformedText(AnnotatedString(grouped), object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = offset + minOf(offset, end - 1) / 4
                override fun transformedToOriginal(offset: Int) = offset - offset / 5
            })
        }
    )
    if (owner) TextButton(onClick = { visible = !visible }) {
        Text(if (visible) "Hide code" else "Show code")
    }
}

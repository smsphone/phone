package app.phoneapps.calls.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.phoneapps.calls.data.CallPauses
import kotlin.math.roundToInt

/** Ползунок 0…MAX секунд; 0 — звонить сразу. */
@Composable
internal fun PauseSlider(seconds: Int, onChange: (Int) -> Unit) {
    Text(if (seconds == 0) "Без отсчёта, вызов уходит сразу" else "$seconds с", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
    Slider(seconds.toFloat(), { onChange(it.roundToInt()) }, valueRange = 0f..CallPauses.MAX.toFloat(), steps = CallPauses.MAX - 1)
}

/** Свой отсчёт человека. own = null — сейчас как у всех; onSave(null) — вернуть «как у всех». */
@Composable
internal fun PauseDialog(name: String, own: Int?, common: Int, onDismiss: () -> Unit, onSave: (Int?) -> Unit) {
    var seconds by remember { mutableIntStateOf(own ?: common) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Timer, null) },
        title = { Text("Отсчёт перед звонком") },
        text = {
            Column {
                Text("$name: сколько ждать до вызова, чтобы его можно было отменить.")
                PauseSlider(seconds) { seconds = it }
                if (own != null) TextButton(onClick = { onSave(null) }) { Text("Как у всех (${CallPauses.label(common)})") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(seconds) }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

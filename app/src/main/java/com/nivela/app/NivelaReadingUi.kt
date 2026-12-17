package com.nivela.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nivela.app.ble.BleSyncState
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class PreviewOrigin(val label: String) {
    SAMPLE("Ejemplo"),
    MANUAL("Manual"),
    GD50("GlucoQuick GD50"),
}

// Estado de interfaz para la demo. El almacenamiento de mediciones se conecta aparte.
internal data class PreviewReading(
    val id: String,
    val value: Int,
    val originalAt: LocalDateTime,
    val effectiveAt: LocalDateTime = originalAt,
    val moment: Moment? = null,
    val origin: PreviewOrigin = PreviewOrigin.SAMPLE,
    val note: String = "",
    val mealId: String? = null,
    val mealTitle: String? = null,
) : Serializable {
    val foodDescription: String
        get() = listOfNotNull(mealTitle, note.takeIf { it.isNotBlank() }).distinct().joinToString(" · ")

    val details: DemoReadingDetails
        get() {
            val linkedMeal = if (mealId != null && mealTitle != null) LinkedMeal(mealId, mealTitle) else null
            return DemoReadingDetails(moment, note, linkedMeal)
        }
}

internal data class PreviewDateRange(val start: LocalDate, val end: LocalDate) : Serializable

private val DateFormat = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.forLanguageTag("es-CO"))
private val ClockFormat = DateTimeFormatter.ofPattern("h:mm", Locale.US)

internal fun LocalTime.previewClock(): String =
    "${format(ClockFormat)} ${if (hour < 12) "a. m." else "p. m."}"

private fun LocalDateTime.previewDateTime(): String =
    "${toLocalDate().format(DateFormat)} · ${toLocalTime().previewClock()}"

@Composable
internal fun ReadingEditor(
    initial: LocalDateTime,
    existing: PreviewReading?,
    onSave: (Int, LocalDateTime) -> Unit,
    onBack: () -> Unit,
) {
    var valueText by rememberSaveable { mutableStateOf("") }
    var dateTime by rememberSaveable { mutableStateOf(initial) }
    val number = if (existing != null) existing.value else valueText.toIntOrNull()?.takeIf { it > 0 }

    Text(
        if (existing == null) "Registro manual" else "Editar fecha y hora",
        style = MaterialTheme.typography.headlineSmall,
    )
    if (existing == null) {
        Text(
            "Ingresa una glucometría de prueba.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = valueText,
            onValueChange = { valueText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Valor de glucosa") },
            suffix = { Text("mg/dL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = valueText.isNotBlank() && number == null,
        )
        if (valueText.isNotBlank() && number == null) {
            Text(
                "Escribe un número entero mayor que cero.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    } else {
        Text("${existing.value} mg/dL", style = MaterialTheme.typography.titleMedium)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PreviewDateButton("Fecha", dateTime.toLocalDate(), Modifier.weight(1f)) {
            dateTime = it.atTime(dateTime.toLocalTime())
        }
        PreviewTimeButton(dateTime.toLocalTime(), Modifier.weight(1f)) {
            dateTime = dateTime.toLocalDate().atTime(it)
        }
    }
    Button(
        onClick = { if (number != null) onSave(number, dateTime) },
        enabled = number != null && (existing == null || dateTime != initial),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (existing == null) "Guardar lectura" else "Guardar hora") }
    TextButton(onClick = onBack) { Text("Cancelar") }
}

@Composable
private fun PreviewDateButton(
    label: String,
    value: LocalDate,
    modifier: Modifier,
    onChange: (LocalDate) -> Unit,
) {
    val context = LocalContext.current
    OutlinedButton(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        onClick = {
            DatePickerDialog(
                context,
                { _, year, month, day -> onChange(LocalDate.of(year, month + 1, day)) },
                value.year,
                value.monthValue - 1,
                value.dayOfMonth,
            ).show()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value.format(DateFormat), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PreviewTimeButton(
    value: LocalTime,
    modifier: Modifier,
    onChange: (LocalTime) -> Unit,
) {
    val context = LocalContext.current
    OutlinedButton(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        onClick = {
            TimePickerDialog(
                context,
                { _, hour, minute -> onChange(LocalTime.of(hour, minute)) },
                value.hour,
                value.minute,
                false,
            ).show()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text("Hora", style = MaterialTheme.typography.labelSmall)
            Text(value.previewClock(), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun HistoryDateFilter(
    initial: PreviewDateRange,
    hasFilter: Boolean,
    onApply: (PreviewDateRange) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    var from by rememberSaveable { mutableStateOf(initial.start) }
    var to by rememberSaveable { mutableStateOf(initial.end) }
    val valid = !from.isAfter(to)

    Text("Filtrar por fechas", style = MaterialTheme.typography.headlineSmall)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PreviewDateButton("Desde", from, Modifier.weight(1f)) { from = it }
        PreviewDateButton("Hasta", to, Modifier.weight(1f)) { to = it }
    }
    Text(
        if (valid) "Se incluyen ambas fechas." else "La fecha final debe ser igual o posterior a la inicial.",
        style = MaterialTheme.typography.bodySmall,
        color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
    Button(
        enabled = valid,
        onClick = { onApply(PreviewDateRange(from, to)) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Aplicar filtro") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Cancelar") }
        if (hasFilter) {
            TextButton(onClick = onClear) { Text("Quitar filtro") }
        }
    }
}

@Composable
internal fun ReadingDetail(
    reading: PreviewReading,
    onEditMoment: () -> Unit,
    onEditTime: () -> Unit,
    onOpenFood: () -> Unit,
    onBack: () -> Unit,
) {
    Text("Detalle de la lectura", style = MaterialTheme.typography.headlineSmall)
    Text(
        "${reading.value} mg/dL",
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold,
    )
    Text(reading.effectiveAt.previewDateTime(), style = MaterialTheme.typography.bodyLarge)
    Text("Origen · ${reading.origin.label}", style = MaterialTheme.typography.bodySmall)
    if (reading.originalAt != reading.effectiveAt) {
        Text("Registro original · ${reading.originalAt.previewDateTime()}", style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text(reading.moment?.title ?: "Sin clasificar", style = MaterialTheme.typography.titleMedium)
    if (reading.foodDescription.isNotBlank()) {
        Text(reading.foodDescription, style = MaterialTheme.typography.bodyMedium)
    }
    Button(onClick = onEditMoment, modifier = Modifier.fillMaxWidth()) {
        Text(if (reading.moment == null) "Elegir momento" else "Editar momento")
    }
    OutlinedButton(onClick = onEditTime, modifier = Modifier.fillMaxWidth()) {
        Text("Editar fecha y hora")
    }
    if (reading.moment?.questionFor(reading.value) != null) {
        TextButton(onClick = onOpenFood) {
            Text(if (reading.foodDescription.isBlank()) "Agregar nota" else "Ver nota")
        }
    }
    TextButton(onClick = onBack) { Text("Cerrar detalle") }
}

@Composable
internal fun SyncDemoPanel(
    state: BleSyncState,
    onStart: () -> Unit,
    onViewReading: (String?) -> Unit,
    onRegisterManually: () -> Unit,
    onBack: () -> Unit,
) {
    val inProgress = state is BleSyncState.Scanning ||
        state is BleSyncState.Connecting ||
        state is BleSyncState.Bonding ||
        state is BleSyncState.Syncing

    Text("Sincronizar glucómetro", style = MaterialTheme.typography.headlineSmall)
    Text(
        "GlucoQuick GD50",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    when (state) {
        BleSyncState.Idle -> {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text("Sincronizar ahora")
            }
            OutlinedButton(onClick = onRegisterManually, modifier = Modifier.fillMaxWidth()) {
                Text("Registro manual")
            }
        }
        BleSyncState.Scanning -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Text("Buscando glucómetro…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        BleSyncState.Connecting -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Text("Conectando con GlucoQuick GD50…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        BleSyncState.Bonding -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Text(
                    "Vinculando glucómetro… Acepta la solicitud en pantalla si aparece.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        is BleSyncState.Syncing -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                val label = if (state.receivedCount > 0) {
                    "Descargando lecturas (${state.receivedCount})…"
                } else {
                    "Descargando lecturas…"
                }
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
        is BleSyncState.Completed -> {
            val summary = if (state.newCount == 1) {
                "1 lectura nueva guardada"
            } else {
                "${state.newCount} lecturas nuevas guardadas"
            }
            Text(summary, style = MaterialTheme.typography.titleMedium)
            Text(
                "Total recibidas del equipo: ${state.totalCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { onViewReading(state.latestReadingId) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Revisar lectura") }
        }
        BleSyncState.NoNewReadings -> {
            Text("Sin lecturas nuevas", style = MaterialTheme.typography.titleMedium)
            Text(
                "Las mediciones del glucómetro ya están en tu historial.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text("Volver a buscar")
            }
        }
        is BleSyncState.Incomplete -> {
            Text("Sincronización incompleta", style = MaterialTheme.typography.titleMedium)
            Text(
                "Se guardaron ${state.savedCount} lecturas. ${state.reason}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Reintentar") }
            OutlinedButton(onClick = onRegisterManually, modifier = Modifier.fillMaxWidth()) {
                Text("Registro manual")
            }
        }
        is BleSyncState.Error -> {
            Text("No se pudo sincronizar", style = MaterialTheme.typography.titleMedium)
            Text(
                state.reason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Reintentar") }
            OutlinedButton(onClick = onRegisterManually, modifier = Modifier.fillMaxWidth()) {
                Text("Registro manual")
            }
        }
    }
    TextButton(onClick = onBack) {
        Text(if (inProgress) "Cancelar" else "Cerrar")
    }
}

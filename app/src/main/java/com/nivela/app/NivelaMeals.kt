package com.nivela.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal enum class MealMoment(val title: String) {
    BREAKFAST("Desayuno"),
    MORNING_SNACK("Nueves"),
    LUNCH("Almuerzo"),
    AFTERNOON_SNACK("Onces"),
    DINNER("Cena"),
}

private data class ConsumedMeal(
    val id: String,
    val title: String,
    val moment: MealMoment,
    val consumedAt: OffsetDateTime,
)

private val MealWriteLock = Any()

private class MealLog(context: Context) {
    private val directory = File(context.noBackupFilesDir, "nivela-meals")

    fun save(idea: MealIdea, id: String, consumedAt: OffsetDateTime): Unit = synchronized(MealWriteLock) {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Meal directory unavailable")
        }
        val file = File(directory, "$id.json")
        if (file.isFile) return@synchronized

        val bytes = JSONObject()
            .put("title", idea.title)
            .put("moment", idea.moment.title)
            .put("momentId", idea.moment.name)
            .put("consumedAt", consumedAt.toString())
            .toString().toByteArray(Charsets.UTF_8)
        val record = AtomicFile(file)
        val output = record.startWrite()
        try {
            output.write(bytes)
            record.finishWrite(output)
        } catch (error: IOException) {
            record.failWrite(output)
            throw error
        }
        if (!file.isFile) {
            throw IOException("Meal record unavailable")
        }
    }

    fun list(): List<ConsumedMeal> =
        directory.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "json" }
            .mapNotNull { file ->
                try {
                    val record = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
                    val momentId = record.optString("momentId")
                    val moment = MealMoment.entries.firstOrNull {
                        if (momentId.isEmpty()) it.title == record.optString("moment") else it.name == momentId
                    } ?: return@mapNotNull null
                    ConsumedMeal(
                        id = file.nameWithoutExtension,
                        title = record.getString("title"),
                        moment = moment,
                        consumedAt = OffsetDateTime.parse(record.getString("consumedAt")),
                    )
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                } catch (_: DateTimeParseException) {
                    null
                }
            }.sortedByDescending { it.consumedAt.toInstant() }
}

private val MealDateTimeFormat =
    DateTimeFormatter.ofPattern("d MMM uuuu · h:mm a", Locale.forLanguageTag("es-CO"))

@Composable
internal fun MealIdeasScreen(
    onViewLog: () -> Unit,
    onViewPlan: () -> Unit,
    onViewAnnex: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val log = remember(context) { MealLog(context) }
    val preferences = remember(context) { context.getSharedPreferences("nivela_guide_rotation", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var moment by rememberSaveable { mutableStateOf(MealMoment.BREAKFAST) }
    var ingredientQuery by rememberSaveable { mutableStateOf("") }
    var confirmationId by rememberSaveable { mutableStateOf<String?>(null) }
    var registrationId by rememberSaveable { mutableStateOf<String?>(null) }
    var savedTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedAtText by rememberSaveable { mutableStateOf(LocalDateTime.now().toString()) }
    var isSaving by remember { mutableStateOf(false) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }

    val day = LocalDate.now()
    val choices = remember(moment, ingredientQuery) { recipeOptions(moment, ingredientQuery) }
    val hasFilter = ingredientQuery.isNotBlank()
    var ideaId by remember(moment, day, ingredientQuery) {
        val previousId = preferences.getString("${moment.name}_idea", null)
        val previousIndex = choices.indexOfFirst { it.id == previousId }
        val sameDay = preferences.getString("${moment.name}_day", null) == day.toString()
        val initialIndex = when {
            choices.isEmpty() -> 0
            hasFilter -> 0
            previousIndex < 0 -> Math.floorMod(day.toEpochDay(), choices.size.toLong()).toInt()
            sameDay -> previousIndex
            else -> (previousIndex + 1) % choices.size
        }
        mutableStateOf(choices.getOrNull(initialIndex)?.id)
    }
    val index = choices.indexOfFirst { it.id == ideaId }.coerceAtLeast(0)
    val idea = choices.getOrNull(index)
    if (idea != null && !hasFilter) {
        LaunchedEffect(moment, day, idea.id) {
            preferences.edit()
                .putString("${moment.name}_day", day.toString())
                .putString("${moment.name}_idea", idea.id)
                .apply()
        }
    }

    val recipeScroll = rememberScrollState()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Column(modifier = modifier.fillMaxWidth().imePadding()) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(recipeScroll)
                .padding(bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "¿Qué puedo preparar hoy?",
                style = MaterialTheme.typography.headlineLarge,
                fontFamily = FontFamily.Serif,
            )
            MealMoment.entries.chunked(3).forEach { group ->
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    group.forEach { item ->
                        FilterChip(
                            selected = moment == item,
                            onClick = { moment = item },
                            label = { Text(item.title) },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = ingredientQuery,
                onValueChange = { ingredientQuery = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ingredientes que tienes") },
                placeholder = { Text("Ej. pollo, calabacín") },
                singleLine = true,
                trailingIcon = if (hasFilter) {
                    { TextButton(onClick = { ingredientQuery = "" }) { Text("Borrar") } }
                } else {
                    null
                },
            )

            if (idea == null) {
                Text(
                    "No hay recetas de ${moment.title.lowercase()} con todos esos ingredientes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    if (choices.size == 1) "1 receta disponible" else "${choices.size} recetas disponibles",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RecipeCard(
                    idea = idea,
                    onViewPlan = onViewPlan,
                    onViewAnnex = onViewAnnex,
                )
            }
            TextButton(onClick = onViewLog, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Ver comidas registradas")
            }
        }
        if (idea != null && !keyboardVisible) {
            RecipeActions(
                hasAnother = choices.size > 1,
                isSaving = isSaving,
                savedTitle = savedTitle?.takeIf { it == idea.title },
                onNext = {
                    ideaId = choices[(index + 1) % choices.size].id
                    scope.launch { recipeScroll.animateScrollTo(0) }
                },
                onRegister = {
                    consumedAtText = LocalDateTime.now().toString()
                    registrationId = UUID.randomUUID().toString()
                    confirmationId = idea.id
                    saveFailed = false
                },
            )
        }
    }

    val pendingIdea = MenuIdeas.firstOrNull { it.id == confirmationId }
    val pendingRegistration = registrationId
    if (pendingIdea != null && pendingRegistration != null) {
        val consumedAt = LocalDateTime.parse(consumedAtText)
        val futureTime = consumedAt.isAfter(LocalDateTime.now())
        AlertDialog(
            onDismissRequest = { if (!isSaving) confirmationId = null },
            title = { Text("¿Registrar esta comida?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pendingIdea.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        consumedAt.format(MealDateTimeFormat),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            enabled = !isSaving,
                            onClick = {
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day ->
                                        consumedAtText = LocalDate.of(year, month + 1, day)
                                            .atTime(consumedAt.toLocalTime()).toString()
                                    },
                                    consumedAt.year,
                                    consumedAt.monthValue - 1,
                                    consumedAt.dayOfMonth,
                                ).apply {
                                    datePicker.maxDate = System.currentTimeMillis()
                                }.show()
                            },
                        ) { Text("Cambiar fecha") }
                        TextButton(
                            enabled = !isSaving,
                            onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, hour, minute ->
                                        consumedAtText = consumedAt.toLocalDate()
                                            .atTime(LocalTime.of(hour, minute)).toString()
                                    },
                                    consumedAt.hour,
                                    consumedAt.minute,
                                    false,
                                ).show()
                            },
                        ) { Text("Cambiar hora") }
                    }
                    if (futureTime) {
                        Text("Elige una fecha y hora que ya ocurrieron.", color = MaterialTheme.colorScheme.error)
                    }
                    if (saveFailed) {
                        Text("No se pudo guardar. Intenta de nuevo.", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isSaving && !futureTime,
                    onClick = {
                        if (!isSaving && !futureTime) {
                            isSaving = true
                            saveFailed = false
                            scope.launch {
                                try {
                                    val time = consumedAt.atZone(ZoneId.systemDefault()).toOffsetDateTime()
                                    withContext(Dispatchers.IO) { log.save(pendingIdea, pendingRegistration, time) }
                                    savedTitle = pendingIdea.title
                                    confirmationId = null
                                    registrationId = null
                                } catch (_: IOException) {
                                    saveFailed = true
                                } finally {
                                    isSaving = false
                                }
                            }
                        }
                    },
                ) { Text("Registrar") }
            },
            dismissButton = {
                TextButton(enabled = !isSaving, onClick = { confirmationId = null }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun RecipeActions(
    hasAnother: Boolean,
    isSaving: Boolean,
    savedTitle: String?,
    onNext: () -> Unit,
    onRegister: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (savedTitle != null) {
            Text(
                "Registrado: $savedTitle",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val horizontal = hasAnother && maxWidth >= 278.dp && LocalDensity.current.fontScale < 1.25f
            if (horizontal) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onNext, modifier = Modifier.weight(1f)) { Text("Ver otra opción") }
                    Button(
                        onClick = onRegister,
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f),
                    ) { Text("Comí esto") }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (hasAnother) {
                        OutlinedButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Ver otra opción") }
                    }
                    Button(
                        onClick = onRegister,
                        enabled = !isSaving,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Comí esto") }
                }
            }
        }
    }
}

@Composable
private fun RecipeCard(
    idea: MealIdea,
    onViewPlan: () -> Unit,
    onViewAnnex: () -> Unit,
) {
    var expanded by rememberSaveable(idea.id) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = Color.White,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                "${idea.method} · aprox. ${idea.minutes} min",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                idea.title,
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Serif,
            )
            if (!expanded) {
                Text(
                    idea.ingredients.take(4).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Ocultar receta" else "Ver ingredientes y pasos")
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Ingredientes", style = MaterialTheme.typography.titleSmall)
                idea.ingredients.forEach { ingredient ->
                    Text("• $ingredient", style = MaterialTheme.typography.bodyMedium)
                }
                Text("Preparación", style = MaterialTheme.typography.titleSmall)
                idea.preparation.forEachIndexed { index, step ->
                    Text("${index + 1}. $step", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    idea.planDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Fuentes de la receta", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onViewPlan) { Text("Mi plan de alimentación") }
                TextButton(onClick = onViewAnnex) { Text("Anexo de frutas y verduras") }
                if (idea.hasFish) {
                    TextButton(
                        onClick = { uriHandler.openUri("https://www.fda.gov/food/consumers/advice-about-eating-fish") },
                    ) { Text("Guía de pescados de la FDA") }
                }
                if (idea.method != "Sin cocción") {
                    TextButton(
                        onClick = { uriHandler.openUri("https://www.foodsafety.gov/food-safety-charts/safe-minimum-internal-temperatures") },
                    ) { Text("Temperaturas de cocción") }
                }
            }
        }
    }
}

@Composable
internal fun MealLogScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val entries by produceState<List<ConsumedMeal>?>(initialValue = null, key1 = context) {
        value = withContext(Dispatchers.IO) { MealLog(context).list() }
    }
    val meals = entries
    Column(modifier = modifier.fillMaxWidth()) {
        when {
            meals == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            meals.isEmpty() -> Text("Las comidas que confirmes aparecerán aquí.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(meals, key = { it.id }) { meal ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = Color.White,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier.padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(meal.title, style = MaterialTheme.typography.titleMedium)
                            Text(meal.moment.title, style = MaterialTheme.typography.bodySmall)
                            Text(meal.consumedAt.format(MealDateTimeFormat), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MealLinkPicker(
    moment: MealMoment,
    mealDate: LocalDate,
    readingTime: LocalDateTime,
    onChoose: (LinkedMeal) -> Unit,
) {
    val context = LocalContext.current
    val meals by produceState<List<ConsumedMeal>?>(initialValue = null, key1 = context) {
        value = withContext(Dispatchers.IO) { MealLog(context).list() }
    }
    val matching = meals?.filter { meal ->
        meal.moment == moment &&
            meal.consumedAt.toLocalDate() == mealDate &&
            meal.consumedAt.toLocalDateTime().isBefore(readingTime)
    }
    when {
        matching == null -> CircularProgressIndicator()
        matching.isEmpty() -> Text(
            "No hay comidas registradas de ese momento y fecha antes de la toma.",
            style = MaterialTheme.typography.bodyMedium,
        )
        else -> matching.forEach { meal ->
            Surface(
                onClick = { onChoose(LinkedMeal(meal.id, meal.title)) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(meal.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        meal.consumedAt.format(MealDateTimeFormat),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

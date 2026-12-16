package com.nivela.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class GuidePage(
    val title: String,
    val detail: String,
    val asset: String? = null,
) {
    IDEAS("¿Qué puedo preparar hoy?", "Encuentra recetas por momento e ingredientes"),
    PLAN("Mi plan de alimentación", "Consulta el plan original", "plan-alimentacion.pdf"),
    SEARCH("Frutas y verduras", "Busca un alimento en el anexo"),
    ANNEX("Anexo de frutas y verduras", "Abre el documento original", "anexo-frutas-verduras.pdf"),
    JUICES("Jugos de referencia", "Consulta el listado de tu guía"),
    MEALS("Comidas registradas", "Consulta qué comiste y a qué hora"),
}

@Composable
internal fun GuideScreen(modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableStateOf<GuidePage?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(FoodCategory.ALL) }
    var returnToIdeas by rememberSaveable { mutableStateOf(false) }
    val ideasState = rememberSaveableStateHolder()

    fun openFromIdeas(destination: GuidePage) {
        returnToIdeas = true
        page = destination
    }

    fun goBack() {
        page = if (returnToIdeas) GuidePage.IDEAS else null
        returnToIdeas = false
    }

    BackHandler(enabled = page != null) { goBack() }
    val activePage = page
    Column(modifier = modifier.padding(horizontal = 22.dp, vertical = 12.dp)) {
        if (activePage == null) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NivelaMark()
                    Text("Nivela", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                GuideTitle("Mi guía de alimentación", Modifier.padding(top = 4.dp, bottom = 8.dp))
                GuidePage.entries.forEach { item ->
                    val featured = item == GuidePage.IDEAS
                    Surface(
                        onClick = { page = item },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = if (featured) MaterialTheme.colorScheme.primary else Color.White,
                        contentColor = if (featured) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    item.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (featured) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("›", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
        } else {
            TextButton(onClick = { goBack() }) {
                Text(if (returnToIdeas) "‹  Ideas de comida" else "‹  Guía")
            }
            if (activePage != GuidePage.IDEAS) {
                GuideTitle(activePage.title, Modifier.padding(bottom = 12.dp))
            }
            when (activePage) {
                GuidePage.PLAN, GuidePage.ANNEX -> GuideDocument(
                    asset = checkNotNull(activePage.asset),
                    title = activePage.title,
                    modifier = Modifier.weight(1f),
                )
                GuidePage.SEARCH -> FoodSearch(
                    query = query,
                    category = category,
                    onQueryChange = { query = it },
                    onCategoryChange = { category = it },
                    modifier = Modifier.weight(1f),
                )
                GuidePage.JUICES -> JuiceReference()
                GuidePage.IDEAS -> ideasState.SaveableStateProvider("ideas") {
                    MealIdeasScreen(
                        onViewLog = { openFromIdeas(GuidePage.MEALS) },
                        onViewPlan = { openFromIdeas(GuidePage.PLAN) },
                        onViewAnnex = { openFromIdeas(GuidePage.ANNEX) },
                        modifier = Modifier.weight(1f),
                    )
                }
                GuidePage.MEALS -> MealLogScreen(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GuideTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier,
        style = MaterialTheme.typography.headlineLarge,
        fontFamily = FontFamily.Serif,
    )
}

private enum class FoodCategory(val label: String) {
    ALL("Todos"),
    FRUIT("Frutas"),
    VEGETABLE("Verduras"),
}

private val Diacritics = Regex("\\p{M}+")
private val Words = Regex("\\s+")

private fun searchKey(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Diacritics, "")
        .lowercase(Locale.ROOT)
        .trim()

private data class FoodEntry(val category: FoodCategory, val status: String, val name: String, val detail: String) {
    val key = searchKey(name)
}

private fun readFoodIndex(context: Context): List<FoodEntry> =
    context.assets.open("nivela/alimentos.tsv").bufferedReader().useLines { lines ->
        lines.filter { it.isNotBlank() }.map { line ->
            val fields = line.split('\t', limit = 4)
            val category = FoodCategory.entries.first { it.label == fields[0] }
            FoodEntry(category, fields[1], fields[2], fields.getOrElse(3) { "" })
        }.toList().sortedBy { it.key }
    }

@Composable
private fun FoodSearch(
    query: String,
    category: FoodCategory,
    onQueryChange: (String) -> Unit,
    onCategoryChange: (FoodCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val index by produceState<Result<List<FoodEntry>>?>(initialValue = null, key1 = context) {
        value = try {
            Result.success(withContext(Dispatchers.IO) { readFoodIndex(context) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val result = index
    val words = searchKey(query).split(Words).filter { it.isNotEmpty() }
    val foods = result?.getOrNull().orEmpty().filter { food ->
        (category == FoodCategory.ALL || category == food.category) &&
            words.all { it in food.key }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Buscar alimento") },
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FoodCategory.entries.forEach { option ->
                FilterChip(
                    selected = category == option,
                    onClick = { onCategoryChange(option) },
                    label = { Text(option.label) },
                )
            }
        }
        when {
            result == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            result.isFailure -> Text("No se pudo abrir el índice del anexo.")
            foods.isEmpty() -> Text("No hay coincidencias en el anexo.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(foods) { food ->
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
                            Text(food.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${food.status} · ${food.category.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (food.detail.isNotBlank()) {
                                Text(food.detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JuiceReference() {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Text(
                "Almuerzo: el plan indica que va sin jugo.",
                modifier = Modifier.padding(14.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        listOf("Lulo", "Maracuyá", "Mora", "Tomate de árbol", "Limón").forEach { juice ->
            Text(juice, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun GuideDocument(asset: String, title: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var zoomed by rememberSaveable { mutableStateOf(false) }
    val pages by produceState<Result<List<Bitmap>>?>(initialValue = null, key1 = asset) {
        value = try {
            Result.success(withContext(Dispatchers.IO) { loadDocumentPages(context, asset) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val result = pages
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val pageWidth = if (zoomed) maxOf(maxWidth, 640.dp) else maxWidth
        when {
            result == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            result.isFailure -> Text("No se pudo abrir el documento.")
            else -> Column {
                TextButton(onClick = { zoomed = !zoomed }) {
                    Text(if (zoomed) "Ajustar a pantalla" else "Ampliar")
                }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    Column(
                        modifier = Modifier.width(pageWidth).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        result.getOrThrow().forEachIndexed { index, bitmap ->
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "$title, página ${index + 1}",
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.FillWidth,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun loadDocumentPages(context: Context, asset: String): List<Bitmap> {
    val temporary = File.createTempFile("guia-", ".pdf", context.cacheDir)
    try {
        context.assets.open("nivela/$asset").use { input ->
            temporary.outputStream().use { output -> input.copyTo(output) }
        }
        val descriptor = ParcelFileDescriptor.open(temporary, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        return renderer.use { document ->
            (0 until document.pageCount).map { index ->
                document.openPage(index).use { page ->
                    val width = 1360
                    val height = (page.height * (width.toFloat() / page.width)).roundToInt()
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(android.graphics.Color.WHITE)
                        page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    } finally {
        temporary.delete()
    }
}

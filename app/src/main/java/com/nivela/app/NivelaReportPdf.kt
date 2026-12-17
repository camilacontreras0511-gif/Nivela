package com.nivela.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NivelaReportProvider : FileProvider()

internal data class NivelaPdfReport(
    val filename: String,
    val title: String,
    val period: String,
    val includesFood: Boolean,
    val rows: List<List<String>>,
    val isDemo: Boolean = BuildConfig.IS_DEMO,
)

@Composable
internal fun ReportExportActions(report: NivelaPdfReport) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savingOrSharing by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var hasError by rememberSaveable { mutableStateOf(false) }

    fun export(failure: String, work: suspend () -> Unit) {
        if (savingOrSharing) return
        savingOrSharing = true
        message = null
        hasError = false
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                hasError = true
                message = failure
            } finally {
                savingOrSharing = false
            }
        }
    }

    val saveDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            export("No se pudo guardar el PDF en esa ubicación.") {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "w")
                        ?: throw IOException("No output stream")
                    output.use { writeReportPdf(report, it) }
                }
                message = "PDF guardado."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val currentMessage = message
        if (currentMessage != null) {
            Text(
                currentMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { saveDocument.launch(report.filename) },
                enabled = !savingOrSharing,
                modifier = Modifier.weight(1f),
            ) { Text("Guardar PDF") }
            Button(
                onClick = {
                    export("No se pudo preparar el PDF para compartir.") {
                        val uri = withContext(Dispatchers.IO) { createSharedReport(context, report) }
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(context.contentResolver, report.filename, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Compartir informe"))
                    }
                },
                enabled = !savingOrSharing,
                modifier = Modifier.weight(1f),
            ) { Text("Compartir") }
        }
    }
}

private fun createSharedReport(context: Context, report: NivelaPdfReport): Uri {
    val reportsDir = File(context.cacheDir, "reports")
    if (!reportsDir.isDirectory && !reportsDir.mkdirs()) {
        throw IOException("Report cache directory unavailable")
    }
    val draft = Files.createTempDirectory(reportsDir.toPath(), "pdf-").toFile()
    val file = File(draft, report.filename)
    try {
        file.outputStream().use { writeReportPdf(report, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (error: Exception) {
        file.delete()
        draft.delete()
        throw error
    }
}

private const val A4_WIDTH = 595
private const val A4_HEIGHT = 842
private const val TABLE_LEFT = 40
private const val TABLE_RIGHT = A4_WIDTH - TABLE_LEFT
private const val BODY_TOP = 172
private const val BODY_BOTTOM = 786
private const val CELL_PADDING = 8
private const val LINE_HEIGHT = 15

private fun writeReportPdf(report: NivelaPdfReport, output: OutputStream) {
    val headers = listOf("Fecha", "Hora", "mg/dL", "Momento") +
        if (report.includesFood) listOf("Qué comí") else emptyList()
    val widths = if (report.includesFood) {
        listOf(72, 78, 55, 148, 162)
    } else {
        listOf(86, 88, 69, 272)
    }
    val layout = PdfReportLayout(report, headers, widths)
    val wrappedRows = report.rows.map(layout::wrap)
    val document = PdfDocument()
    var row = 0
    var firstLine = 0
    var pageNumber = 0
    val linesOnAnEmptyPage = (BODY_BOTTOM - BODY_TOP - 2 * CELL_PADDING) / LINE_HEIGHT

    try {
        while (row < wrappedRows.size) {
            val pageInfo = PdfDocument.PageInfo.Builder(A4_WIDTH, A4_HEIGHT, ++pageNumber).create()
            val page = document.startPage(pageInfo)
            try {
                layout.drawFrame(page.canvas, pageNumber)
                var top = BODY_TOP
                while (row < wrappedRows.size) {
                    val cells = wrappedRows[row]
                    val totalLines = cells.maxOf { it.size }
                    val remaining = totalLines - firstLine
                    val available = (BODY_BOTTOM - top - 2 * CELL_PADDING) / LINE_HEIGHT
                    if (available <= 0 || (firstLine == 0 && remaining > available && remaining <= linesOnAnEmptyPage)) {
                        break
                    }
                    val lineCount = minOf(remaining, available)
                    top = layout.drawRow(page.canvas, cells, top, firstLine, lineCount, shaded = row % 2 != 0)
                    firstLine += lineCount
                    if (firstLine == totalLines) {
                        row++
                        firstLine = 0
                    } else {
                        break
                    }
                }
            } finally {
                document.finishPage(page)
            }
        }
        document.writeTo(output)
    } finally {
        document.close()
    }
}

private class PdfReportLayout(
    private val report: NivelaPdfReport,
    private val headers: List<String>,
    private val widths: List<Int>,
) {
    private val plum = Color.rgb(84, 39, 68)
    private val ink = Color.rgb(46, 32, 48)
    private val titlePaint = textPaint(plum, 23f, bold = true)
    private val headerPaint = textPaint(plum, 11f, bold = true)
    private val bodyPaint = textPaint(ink, 11f)
    private val mutedPaint = textPaint(Color.rgb(97, 80, 95), 10f)
    private val fill = Paint()

    fun wrap(cells: List<String>): List<List<String>> = cells.zip(widths).map { (value, width) ->
        val cellLayout = StaticLayout.Builder
            .obtain(value, 0, value.length, bodyPaint, width - 2 * CELL_PADDING)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setIncludePad(false)
            .build()
        List(cellLayout.lineCount.coerceAtLeast(1)) { index ->
            if (index < cellLayout.lineCount) {
                value.substring(cellLayout.getLineStart(index), cellLayout.getLineEnd(index)).trimEnd()
            } else {
                ""
            }
        }
    }

    fun drawFrame(canvas: Canvas, pageNumber: Int) {
        canvas.drawText("Nivela", TABLE_LEFT.toFloat(), 54f, titlePaint)
        canvas.drawText(report.title, TABLE_LEFT.toFloat(), 86f, titlePaint)
        canvas.drawText(report.period, TABLE_LEFT.toFloat(), 108f, bodyPaint)
        if (report.isDemo) {
            canvas.drawText("Datos de ejemplo", TABLE_LEFT.toFloat(), 126f, mutedPaint)
        }

        fill.color = Color.rgb(242, 228, 237)
        canvas.drawRect(TABLE_LEFT.toFloat(), 144f, TABLE_RIGHT.toFloat(), BODY_TOP.toFloat(), fill)
        var left = TABLE_LEFT
        headers.zip(widths).forEach { (label, width) ->
            canvas.drawText(label, (left + CELL_PADDING).toFloat(), 162f, headerPaint)
            left += width
        }
        val footer = "Página $pageNumber"
        canvas.drawText(footer, TABLE_RIGHT - mutedPaint.measureText(footer), 814f, mutedPaint)
    }

    fun drawRow(
        canvas: Canvas,
        cells: List<List<String>>,
        top: Int,
        firstLine: Int,
        lineCount: Int,
        shaded: Boolean,
    ): Int {
        val bottom = top + 2 * CELL_PADDING + lineCount * LINE_HEIGHT
        if (shaded) {
            fill.color = Color.rgb(252, 247, 250)
            canvas.drawRect(TABLE_LEFT.toFloat(), top.toFloat(), TABLE_RIGHT.toFloat(), bottom.toFloat(), fill)
        }
        var left = TABLE_LEFT
        cells.zip(widths).forEach { (lines, width) ->
            for (index in 0 until lineCount) {
                val content = lines.getOrElse(firstLine + index) { "" }
                val baseline = top + CELL_PADDING + (index + 1) * LINE_HEIGHT - bodyPaint.descent()
                canvas.drawText(content, (left + CELL_PADDING).toFloat(), baseline, bodyPaint)
            }
            left += width
        }
        fill.color = Color.rgb(234, 223, 230)
        canvas.drawLine(TABLE_LEFT.toFloat(), bottom.toFloat(), TABLE_RIGHT.toFloat(), bottom.toFloat(), fill)
        return bottom
    }
}

private fun textPaint(color: Int, size: Float, bold: Boolean = false): TextPaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

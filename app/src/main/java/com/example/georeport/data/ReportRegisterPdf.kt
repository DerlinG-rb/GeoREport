package com.example.georeport.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.example.georeport.domain.ReportState
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Genera un registro PDF de tamaño A4 con cabecera, resumen y tabla paginada. */
internal fun writeReportRegisterPdf(
    output: OutputStream,
    selection: ReportRegisterSelection,
    rows: List<ReportRegisterEntry>,
    issuedAt: Long
) {
    val document = PdfDocument()
    try {
        RegisterPages(document, selection, rows, issuedAt).render()
        document.writeTo(output)
    } finally {
        document.close()
    }
}

private class RegisterPages(
    private val document: PdfDocument,
    private val selection: ReportRegisterSelection,
    private val rows: List<ReportRegisterEntry>,
    private val issuedAt: Long
) {
    private val ink = Color.rgb(19, 43, 54)
    private val muted = Color.rgb(69, 92, 103)
    private val teal = Color.rgb(0, 96, 91)
    private val line = Color.rgb(209, 224, 227)
    private val tint = Color.rgb(239, 247, 247)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val title = textStyle(ink, 27f, true)
    private val bolder = textStyle(ink, 10f, true)
    private val body = textStyle(ink, 10f)
    private val secondary = textStyle(muted, 9f)
    private val tableHeading = textStyle(Color.WHITE, 9f, true)
    private val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT)
    private val summary = listOf(
        "Total exportado" to rows.size,
        "Aceptados" to rows.count { ReportRegisterFilter.ACCEPTED.includes(it.state) },
        "Rechazados" to rows.count { ReportRegisterFilter.REJECTED.includes(it.state) },
        "No atendidos" to rows.count { ReportRegisterFilter.UNHANDLED.includes(it.state) }
    )
    private val columnX = intArrayOf(36, 216, 310, 427)
    private val columnWidth = intArrayOf(180, 94, 117, 132)
    private lateinit var page: PdfDocument.Page
    private var pageNumber = 0
    private var top = 0

    /** Dibuja cada fila completa y repite los encabezados al cambiar de página. */
    fun render() {
        startPage()
        try {
            if (rows.isEmpty()) {
                page.canvas.drawText("No hay reportes para los filtros seleccionados.", 46f, (top + 26).toFloat(), body)
            }
            rows.forEachIndexed { index, row ->
                val cells = buildCells(row)
                val height = cells.maxOf { column -> column.sumOf { it.height } + (column.size - 1) * 3 } + 20
                if (top + height > PAGE_HEIGHT - 66) {
                    finishPage()
                    startPage()
                }
                drawRow(index, cells, height)
            }
        } finally {
            finishPage()
        }
    }

    /** Crea una página con el filtro activo, la fecha de emisión y las columnas del registro. */
    private fun startPage() {
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        val canvas = page.canvas
        rectangle(canvas, 0f, 0f, PAGE_WIDTH.toFloat(), 10f, teal)
        canvas.drawText("GeoREport", 36f, 39f, textStyle(teal, 12f, true))
        canvas.drawText("Registro de reportes", 36f, 74f, title)
        canvas.drawText("${selection.filter.label}  ·  ${selection.periodLabel}", 36f, 98f, bolder)
        canvas.drawText("Emitido el ${date.format(Date(issuedAt))}", 36f, 115f, secondary)
        summary.forEachIndexed { index, (label, count) ->
            val left = 36f + index * 133f
            rectangle(canvas, left, 132f, left + 124f, 181f, tint)
            canvas.drawText(count.toString(), left + 9, 155f, textStyle(teal, 17f, true))
            canvas.drawText(label, left + 9, 172f, secondary)
        }
        rectangle(canvas, 36f, 197f, 559f, 224f, teal)
        listOf("Reporte y categoría", "Estado", "Registro y atención", "Entidad y comprobante")
            .forEachIndexed { index, label ->
                canvas.drawText(label, (columnX[index] + 9).toFloat(), 214f, tableHeading)
            }
        top = 224
    }

    /** Agrupa cada campo en su columna y ajusta los textos largos a varias líneas. */
    private fun buildCells(row: ReportRegisterEntry): List<List<StaticLayout>> {
        val state = when (row.state) {
            ReportState.ENVIADO -> "Enviado"
            ReportState.EN_VALIDACION -> "En revisión"
            ReportState.APROBADO -> "Aprobado"
            ReportState.RECHAZADO -> "Rechazado"
            ReportState.CANALIZADO -> "Derivado"
            ReportState.RESUELTO -> "Resuelto"
        }
        val statusColor = when {
            ReportRegisterFilter.ACCEPTED.includes(row.state) -> teal
            row.state == ReportState.RECHAZADO -> Color.rgb(145, 46, 42)
            else -> Color.rgb(112, 74, 24)
        }
        return listOf(
            listOf(layout(row.code, bolder, 0, 1), layout(row.category, body, 0, 4)),
            listOf(layout(state, textStyle(statusColor, 10f, true), 1, 2)),
            listOf(
                layout(date.format(Date(row.createdAt)), body, 2, 2),
                layout(row.handledAt?.let { date.format(Date(it)) } ?: "Sin atención", secondary, 2, 2)
            ),
            listOf(
                layout(row.institution.ifBlank { "Sin entidad" }, body, 3, 4),
                layout(row.receipt.ifBlank { "Sin comprobante" }, secondary, 3, 5)
            )
        )
    }

    /** Dibuja una fila con fondo alterno y separación visual entre registros. */
    private fun drawRow(index: Int, cells: List<List<StaticLayout>>, height: Int) {
        val canvas = page.canvas
        val bottom = top + height
        if (index % 2 == 0) rectangle(canvas, 36f, top.toFloat(), 559f, bottom.toFloat(), tint)
        cells.forEachIndexed { column, layouts ->
            var y = top + 10
            layouts.forEach { layout ->
                canvas.save()
                canvas.translate((columnX[column] + 9).toFloat(), y.toFloat())
                layout.draw(canvas)
                canvas.restore()
                y += layout.height + 3
            }
        }
        rectangle(canvas, 36f, (bottom - 1).toFloat(), 559f, bottom.toFloat(), line)
        top = bottom
    }

    /** Añade el pie con el número de página y confirma la página en el PDF. */
    private fun finishPage() {
        val canvas = page.canvas
        rectangle(canvas, 36f, 792f, 559f, 793f, line)
        canvas.drawText("GeoREport · Registro administrativo", 36f, 809f, secondary)
        val label = "Página $pageNumber"
        canvas.drawText(label, 559f - secondary.measureText(label), 809f, secondary)
        document.finishPage(page)
    }

    /** Prepara un texto ajustado al ancho y al espacio máximo de su celda. */
    private fun layout(value: String, style: TextPaint, column: Int, maxLines: Int): StaticLayout {
        val width = columnWidth[column] - 18
        return StaticLayout.Builder.obtain(value, 0, value.length, style, width)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    /** Define el color, tamaño y peso del texto. */
    private fun textStyle(tint: Int, size: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** Traza una superficie de color en las coordenadas indicadas. */
    private fun rectangle(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        fill.color = color
        canvas.drawRect(left, top, right, bottom, fill)
    }

    private companion object {
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
    }
}

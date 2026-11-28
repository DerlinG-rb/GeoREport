package com.example.georeport.data

import com.example.georeport.domain.ReportState
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class HandledReport(
    val code: String,
    val category: String,
    val createdAt: Long,
    val handledAt: Long,
    val state: ReportState,
    val institution: String,
    val receipt: String
)

/** Escribe el registro mensual en CSV UTF-8 con encabezado, fechas con zona y campos protegidos para hojas de cálculo. */
internal fun writeMonthlyReportCsv(output: Writer, reports: List<HandledReport>) {
    val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss XXX", Locale.ROOT)
    output.write("\uFEFFCódigo,Categoría,Fecha de reporte,Última atención,Estado,Institución,Comprobante\r\n")
    reports.forEach { report ->
        val state = when (report.state) {
            ReportState.ENVIADO -> "Enviado"
            ReportState.EN_VALIDACION -> "En revisión"
            ReportState.APROBADO -> "Aprobado"
            ReportState.RECHAZADO -> "Descartado"
            ReportState.CANALIZADO -> "Derivado"
            ReportState.RESUELTO -> "Resuelto"
        }
        val fields = listOf(report.code, report.category, date.format(Date(report.createdAt)),
            date.format(Date(report.handledAt)), state, report.institution, report.receipt)
        output.write(fields.joinToString(",", postfix = "\r\n") { field ->
            val safe = if (field.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$field" else field
            "\"${safe.replace("\"", "\"\"")}\""
        })
    }
}

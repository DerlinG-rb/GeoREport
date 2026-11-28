package com.example.georeport.data

import com.example.georeport.domain.ReportState
import java.util.concurrent.TimeUnit

internal data class ReportRegisterEntry(
    val code: String,
    val category: String,
    val createdAt: Long,
    val handledAt: Long?,
    val state: ReportState,
    val institution: String,
    val receipt: String
)

internal enum class ReportRegisterFilter(val label: String) {
    ALL("Todos los reportes"),
    HANDLED("Atendidos"),
    ACCEPTED("Aceptados"),
    REJECTED("Rechazados"),
    UNHANDLED("No atendidos");

    /** Decide si el estado actual del reporte corresponde al grupo seleccionado. */
    fun includes(state: ReportState): Boolean = when (this) {
        ALL -> true
        HANDLED -> ACCEPTED.includes(state) || REJECTED.includes(state)
        ACCEPTED -> state == ReportState.APROBADO || state == ReportState.CANALIZADO || state == ReportState.RESUELTO
        REJECTED -> state == ReportState.RECHAZADO
        UNHANDLED -> state == ReportState.ENVIADO || state == ReportState.EN_VALIDACION
    }
}

internal data class ReportRegisterSelection(
    val filter: ReportRegisterFilter = ReportRegisterFilter.ALL,
    val last30Days: Boolean = false
) {
    val periodLabel: String get() = if (last30Days) "Últimos 30 días" else "Todo el historial"

    /** Filtra por estado y, si se solicitó, por la fecha de la última atención o del registro. */
    fun apply(rows: List<ReportRegisterEntry>, now: Long): List<ReportRegisterEntry> {
        val recent = (now - TimeUnit.DAYS.toMillis(30))..now
        return rows.filter { row ->
            filter.includes(row.state) && (!last30Days || (row.handledAt ?: row.createdAt) in recent)
        }
    }
}

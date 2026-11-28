package com.example.georeport.data

import com.example.georeport.domain.ReportState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class ReportRegisterTest {
    @Test fun filtersCoverAllWorkflowStates() {
        val states = ReportState.entries
        assertEquals(states, states.filter(ReportRegisterFilter.ALL::includes))
        assertEquals(states.drop(2), states.filter(ReportRegisterFilter.HANDLED::includes))
        assertEquals(
            listOf(ReportState.APROBADO, ReportState.CANALIZADO, ReportState.RESUELTO),
            states.filter(ReportRegisterFilter.ACCEPTED::includes)
        )
        assertEquals(listOf(ReportState.RECHAZADO), states.filter(ReportRegisterFilter.REJECTED::includes))
        assertEquals(states.take(2), states.filter(ReportRegisterFilter.UNHANDLED::includes))
    }

    @Test fun periodUsesLatestAttentionOrCreationAndIncludesItsBoundary() {
        val now = 1_800_000_000_000L
        val cutoff = now - TimeUnit.DAYS.toMillis(30)
        val accepted = ReportRegisterEntry("GR-1", "Inundaciones", cutoff - 1, cutoff, ReportState.APROBADO, "", "")
        val pending = accepted.copy(code = "GR-2", createdAt = now, handledAt = null, state = ReportState.ENVIADO)
        val older = pending.copy(code = "GR-3", createdAt = cutoff - 1)
        val rows = listOf(accepted, pending, older)
        assertEquals(listOf(accepted, pending), ReportRegisterSelection(last30Days = true).apply(rows, now))
        assertEquals(listOf(pending), ReportRegisterSelection(ReportRegisterFilter.UNHANDLED, true).apply(rows, now))
        assertEquals(rows, ReportRegisterSelection().apply(rows, now))
    }
}

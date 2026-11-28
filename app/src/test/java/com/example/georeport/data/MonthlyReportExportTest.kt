package com.example.georeport.data

import com.example.georeport.domain.ReportState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class MonthlyReportExportTest {
    @Test fun writesSpanishHeadersAndEscapesSpreadsheetFields() {
        val output = StringWriter()
        val first = HandledReport("GR-12345", "Árbol, \"rama\"", 0, 1, ReportState.CANALIZADO,
            "Gestión de Riesgos", "=1+1")
        writeMonthlyReportCsv(output, listOf(first))
        val lines = output.toString().split("\r\n")
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("\uFEFFCódigo,Categoría,"))
        assertTrue(lines[1].startsWith("\"GR-12345\",\"Árbol, \"\"rama\"\"\","))
        assertTrue(lines[1].endsWith("\"Derivado\",\"Gestión de Riesgos\",\"'=1+1\""))
    }
}

package com.example.georeport

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.georeport.data.ReportRegisterEntry
import com.example.georeport.data.ReportRegisterSelection
import com.example.georeport.data.writeReportRegisterPdf
import com.example.georeport.domain.ReportState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReportRegisterPdfTest {
    @Test fun producesReadableA4PagesForEmptyAndLongRegisters() {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val output = File.createTempFile("registro-", ".pdf", directory)
        val now = 1_800_000_000_000L
        val register = (1..44).map { ticket ->
            ReportRegisterEntry("GR-$ticket", "Alcantarillas obstruidas o sin tapa", now, now,
                ReportState.CANALIZADO, "Gestión de Riesgos — DEMOSTRACIÓN", "3e0f9e1a-8000-4b18-91e6-2ed431d5d449")
        }
        try {
            for (rows in listOf(emptyList(), register)) {
                output.outputStream().use { writeReportRegisterPdf(it, ReportRegisterSelection(), rows, now) }
                PdfRenderer(ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                    if (rows.isEmpty()) assertEquals(1, pdf.pageCount) else assertTrue(pdf.pageCount > 1)
                    for (index in 0 until pdf.pageCount) {
                        pdf.openPage(index).use { page ->
                            assertEquals(595, page.width)
                            assertEquals(842, page.height)
                        }
                    }
                }
            }
        } finally {
            output.delete()
        }
    }
}

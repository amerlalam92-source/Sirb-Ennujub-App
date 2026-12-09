package com.example

import com.example.presentation.reports.PdfCacheCleaner
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PdfCacheCleanerTest {

    private lateinit var tempCacheDir: File

    @Before
    fun setUp() {
        tempCacheDir = Files.createTempDirectory("pdf_cache_test").toFile()
    }

    @After
    fun tearDown() {
        tempCacheDir.deleteRecursively()
    }

    @Test
    fun `getReportsDir creates reports subdirectory under cacheDir`() {
        val reportsDir = PdfCacheCleaner.getReportsDir(tempCacheDir)
        assertTrue(reportsDir.exists())
        assertTrue(reportsDir.isDirectory)
        assertEquals("reports", reportsDir.name)
        assertEquals(tempCacheDir, reportsDir.parentFile)
    }

    @Test
    fun `cleanOldPdfs deletes only files older than 24 hours`() {
        val reportsDir = PdfCacheCleaner.getReportsDir(tempCacheDir)
        val now = 1_800_000_000_000L

        val expiredFile1 = File(reportsDir, "expired_1.pdf").apply {
            writeText("old")
            setLastModified(now - PdfCacheCleaner.MAX_AGE_MILLIS - 1_000L)
        }
        val expiredFile2 = File(reportsDir, "expired_2.pdf").apply {
            writeText("very old")
            setLastModified(now - PdfCacheCleaner.MAX_AGE_MILLIS * 3)
        }
        val boundaryFile = File(reportsDir, "boundary.pdf").apply {
            writeText("exact 24h")
            setLastModified(now - PdfCacheCleaner.MAX_AGE_MILLIS)
        }
        val recentFile = File(reportsDir, "recent.pdf").apply {
            writeText("fresh")
            setLastModified(now - 60_000L)
        }
        val nestedDir = File(reportsDir, "subdir").apply {
            mkdirs()
            setLastModified(now - PdfCacheCleaner.MAX_AGE_MILLIS * 5)
        }

        val deletedCount = PdfCacheCleaner.cleanOldPdfs(
            reportsDir = reportsDir,
            nowMillis = now
        )

        assertEquals(2, deletedCount)
        assertFalse(expiredFile1.exists())
        assertFalse(expiredFile2.exists())
        assertTrue(boundaryFile.exists())
        assertTrue(recentFile.exists())
        assertTrue(nestedDir.exists())
    }

    @Test
    fun `cleanOldPdfs returns zero when reports directory does not exist`() {
        val missingDir = File(tempCacheDir, "reports")
        assertEquals(0, PdfCacheCleaner.cleanOldPdfs(missingDir))
    }

    @Test
    fun `file_paths restricts cache access to reports and PDF exporters do not use raw cacheDir`() {
        val baseDir = listOf(File("app/src/main"), File("src/main")).firstOrNull { it.exists() }
            ?: error("Could not locate src/main directory")

        val filePathsXml = File(baseDir, "res/xml/file_paths.xml").readText()
        assertFalse(
            "file_paths.xml must not expose the root cache directory",
            filePathsXml.contains("""path="." """) || filePathsXml.contains("""path="." />""") || filePathsXml.contains("""path="."/>""")
        )
        assertTrue(
            "file_paths.xml must expose only reports/ under cache-path",
            filePathsXml.contains("""<cache-path name="reports" path="reports/"/>""")
        )

        val pdfExporterText = File(baseDir, "java/com/example/presentation/reports/PdfExporter.kt").readText()
        assertFalse(
            "PdfExporter must save files inside reports subdirectory, not raw context.cacheDir",
            pdfExporterText.contains("context.cacheDir")
        )

        val matrixHelperText = File(baseDir, "java/com/example/presentation/evaluation/matrix/EvaluationMatrixPdfHelper.kt").readText()
        assertFalse(
            "EvaluationMatrixPdfHelper must save files inside reports subdirectory, not raw context.cacheDir",
            matrixHelperText.contains("context.cacheDir")
        )
    }
}

package com.example.presentation.reports

import android.content.Context
import java.io.File

/**
 * أداة مساعدة لإدارة مجلد تقارير PDF المؤقتة وتنظيف الملفات القديمة تلقائياً.
 */
object PdfCacheCleaner {

    const val REPORTS_DIR_NAME = "reports"
    const val MAX_AGE_MILLIS = 24L * 60 * 60 * 1000 // 24 ساعة

    fun getReportsDir(context: Context): File =
        getReportsDir(context.cacheDir)

    fun getReportsDir(cacheDir: File): File {
        val reportsDir = File(cacheDir, REPORTS_DIR_NAME)
        if (!reportsDir.exists()) {
            reportsDir.mkdirs()
        }
        return reportsDir
    }

    fun cleanOldPdfs(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = MAX_AGE_MILLIS
    ): Int = cleanOldPdfs(
        reportsDir = File(context.cacheDir, REPORTS_DIR_NAME),
        nowMillis = nowMillis,
        maxAgeMillis = maxAgeMillis
    )

    fun cleanOldPdfs(
        reportsDir: File,
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = MAX_AGE_MILLIS
    ): Int {
        if (!reportsDir.exists() || !reportsDir.isDirectory) return 0
        val files = reportsDir.listFiles() ?: return 0
        var deletedCount = 0
        for (file in files) {
            if (file.isFile && (nowMillis - file.lastModified()) > maxAgeMillis) {
                if (file.delete()) {
                    deletedCount++
                }
            }
        }
        return deletedCount
    }
}

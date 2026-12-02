package com.example.presentation.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/**
 * تغليف آمن لنقل ملف التحديث (APK) من مجلد التنزيلات الخارجي إلى التخزين الداخلي للتطبيق
 * وحساب بصمة SHA-256 في تمريرة واحدة مع تنظيف الملف الخارجي غير الموثوق.
 */
object ApkStaging {

    const val UPDATES_DIR_NAME = "updates"
    const val STAGED_APK_FILE_NAME = "app-update.apk"
    private const val TEMP_APK_FILE_NAME = "app-update.apk.staging"

    data class StagedApk(
        val file: File,
        val sha256: String,
        val sizeBytes: Long
    )

    fun stageFromExternal(
        externalSourceFile: File,
        internalFilesDir: File,
        targetFileName: String = STAGED_APK_FILE_NAME
    ): Result<StagedApk> {
        val updatesDir = File(internalFilesDir, UPDATES_DIR_NAME)
        val tempFile = File(updatesDir, "$targetFileName.tmp")
        val targetFile = File(updatesDir, targetFileName)

        var movedToTarget = false
        try {
            if (!externalSourceFile.exists() || !externalSourceFile.isFile) {
                return Result.failure(IOException("External APK file does not exist"))
            }
            if (!updatesDir.exists() && !updatesDir.mkdirs()) {
                return Result.failure(IOException("Unable to create internal updates directory"))
            }
            if (tempFile.exists()) {
                tempFile.delete()
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            var totalBytes = 0L

            externalSourceFile.inputStream().use { input ->
                tempFile.outputStream().use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        if (read > 0) {
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            totalBytes += read
                        }
                    }
                    output.fd.sync()
                }
            }

            if (totalBytes <= 0L) {
                return Result.failure(IOException("Downloaded APK is empty"))
            }

            if (targetFile.exists() && !targetFile.delete()) {
                return Result.failure(IOException("Unable to replace existing staged APK"))
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            movedToTarget = true

            val sha256 = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
            return Result.success(
                StagedApk(
                    file = targetFile,
                    sha256 = sha256,
                    sizeBytes = totalBytes
                )
            )
        } catch (t: Throwable) {
            return Result.failure(t)
        } finally {
            if (!movedToTarget && tempFile.exists()) {
                tempFile.delete()
            }
            if (externalSourceFile.exists()) {
                externalSourceFile.delete()
            }
        }
    }

    fun isInsideInternalUpdatesDir(file: File, internalFilesDir: File): Boolean {
        val updatesDir = File(internalFilesDir, UPDATES_DIR_NAME)
        return try {
            file.canonicalPath.startsWith(updatesDir.canonicalPath + File.separator)
        } catch (_: Exception) {
            false
        }
    }
}

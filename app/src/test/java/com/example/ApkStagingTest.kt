package com.example

import com.example.presentation.update.ApkStaging
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkStagingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `stageFromExternal copies atomically, computes SHA-256, and deletes external file`() {
        val externalDir = tempFolder.newFolder("external_downloads")
        val internalFilesDir = tempFolder.newFolder("internal_files")

        val payload = ByteArray(32_768) { idx -> (idx * 31 and 0xFF).toByte() }
        val externalFile = File(externalDir, "app-update.apk").apply {
            writeBytes(payload)
        }
        val expectedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val result = ApkStaging.stageFromExternal(externalFile, internalFilesDir)

        assertTrue(result.isSuccess)
        val staged = result.getOrThrow()
        assertEquals(payload.size.toLong(), staged.sizeBytes)
        assertEquals(expectedSha256, staged.sha256)
        assertTrue(staged.file.exists())
        assertArrayEquals(payload, staged.file.readBytes())
        assertTrue(ApkStaging.isInsideInternalUpdatesDir(staged.file, internalFilesDir))

        // External untrusted file and staging temp file must be cleaned up
        assertFalse(externalFile.exists())
        assertFalse(File(staged.file.parentFile, "${ApkStaging.STAGED_APK_FILE_NAME}.tmp").exists())
    }

    @Test
    fun `stageFromExternal rejects empty and missing files and cleans up external file`() {
        val externalDir = tempFolder.newFolder("external_downloads_err")
        val internalFilesDir = tempFolder.newFolder("internal_files_err")

        val emptyFile = File(externalDir, "empty.apk").apply { writeBytes(ByteArray(0)) }
        val emptyResult = ApkStaging.stageFromExternal(emptyFile, internalFilesDir)
        assertTrue(emptyResult.isFailure)
        assertFalse(emptyFile.exists())
        assertFalse(File(File(internalFilesDir, ApkStaging.UPDATES_DIR_NAME), ApkStaging.STAGED_APK_FILE_NAME).exists())

        val missingResult = ApkStaging.stageFromExternal(File(externalDir, "missing.apk"), internalFilesDir)
        assertTrue(missingResult.isFailure)
    }

    @Test
    fun `isInsideInternalUpdatesDir blocks paths outside internal updates directory and path traversal`() {
        val internalFilesDir = tempFolder.newFolder("files")
        val updatesDir = File(internalFilesDir, ApkStaging.UPDATES_DIR_NAME).apply { mkdirs() }
        val valid = File(updatesDir, "app-update.apk")
        val siblingInFilesDir = File(internalFilesDir, "app-update.apk")
        val traversal = File(updatesDir, "../app-update.apk")
        val external = tempFolder.newFile("external.apk")

        assertTrue(ApkStaging.isInsideInternalUpdatesDir(valid, internalFilesDir))
        assertFalse(ApkStaging.isInsideInternalUpdatesDir(siblingInFilesDir, internalFilesDir))
        assertFalse(ApkStaging.isInsideInternalUpdatesDir(traversal, internalFilesDir))
        assertFalse(ApkStaging.isInsideInternalUpdatesDir(external, internalFilesDir))
    }
}

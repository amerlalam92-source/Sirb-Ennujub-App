package com.example.presentation.update

import java.net.URI
import java.util.Locale

/**
 * سياسة التحقق الصارم من روابط تنزيل التحديثات (OTA Download URL Pinning).
 */
object OtaUrlPolicy {
    const val TRUSTED_SCHEME = "https"
    const val TRUSTED_HOST = "github.com"
    const val TRUSTED_PATH_PREFIX = "/amerlalam92-source/Sirb-Ennujub-App/releases/download/"

    fun isTrustedDownloadUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        if (!trimmed.startsWith("$TRUSTED_SCHEME://", ignoreCase = false)) return false

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }

        if (uri.scheme != TRUSTED_SCHEME) return false
        if (uri.userInfo != null || uri.rawUserInfo != null) return false
        if (uri.port != -1) return false

        val rawAuthority = uri.rawAuthority ?: return false
        if (rawAuthority.contains(':') || rawAuthority.contains('@')) return false
        if (uri.host != TRUSTED_HOST) return false

        val rawPath = uri.rawPath ?: return false
        val lowerRawPath = rawPath.lowercase(Locale.US)
        if (lowerRawPath.contains("%2e") || lowerRawPath.contains("%2f") || lowerRawPath.contains("%5c")) {
            return false
        }
        if (rawPath.contains('\\') || rawPath.contains("//")) return false
        if (!rawPath.startsWith(TRUSTED_PATH_PREFIX)) return false

        val relativePath = rawPath.removePrefix(TRUSTED_PATH_PREFIX)
        if (relativePath.isEmpty()) return false
        val segments = relativePath.split('/')
        if (segments.size < 2 || segments.any { it.isBlank() || it == "." || it == ".." }) {
            return false
        }

        val fileName = segments.last()
        if (!fileName.endsWith(".apk", ignoreCase = false) || fileName.length <= ".apk".length) {
            return false
        }

        return true
    }
}

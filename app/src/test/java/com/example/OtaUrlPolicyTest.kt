package com.example

import com.example.presentation.update.OtaUrlPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaUrlPolicyTest {

    @Test
    fun `accepts exact pinned GitHub release apk URLs`() {
        assertTrue(
            OtaUrlPolicy.isTrustedDownloadUrl(
                "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk"
            )
        )
        assertTrue(
            OtaUrlPolicy.isTrustedDownloadUrl(
                "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v2.0.0-rc1/sirb-ennujub-v2.apk"
            )
        )
    }

    @Test
    fun `rejects untrusted schemes hosts traversal encoding ports userinfo case and suffixes`() {
        val rejectedUrls = listOf(
            "",
            "   ",
            "http://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://evil.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://github.com.evil.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://raw.githubusercontent.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://user@github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://github.com:443/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/../evil.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/%2e%2e/evil.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/%2E%2E/evil.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/sub%2fapp.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.zip",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/.apk",
            "HTTPS://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://GITHUB.COM/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.APK",
            "https://github.com/amerlalam92-source/Sirb-Ennujub-App/releases/download/v1.2.9/app release.apk",
            "https://github.com/other-user/Sirb-Ennujub-App/releases/download/v1.2.9/app-release.apk"
        )

        rejectedUrls.forEach { url ->
            assertFalse("Expected URL to be rejected: $url", OtaUrlPolicy.isTrustedDownloadUrl(url))
        }
    }
}

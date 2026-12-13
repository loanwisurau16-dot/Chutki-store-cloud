package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreUpdateDownloadUrlTest {
    @Test
    fun acceptsOnlyTheHttpsChutkiWorkerDownloadEndpoint() {
        assertTrue(
            isTrustedStoreUpdateDownloadUrl(
                "https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download"
            )
        )
    }

    @Test
    fun rejectsGithubBrowserLinksAndOtherHosts() {
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://github.com/loanwisurau16-dot/Chutki-store-cloud/releases/latest/download/Chutki-Store.apk"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://example.com/api/app-updates/store/download"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("http://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download"))
    }

    @Test
    fun rejectsPathAndAuthorityTricks() {
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev.evil.example/api/app-updates/store/download"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev@evil.example/api/app-updates/store/download"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev:8443/api/app-updates/store/download"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download/other"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download?redirect=https://github.com"))
    }
}

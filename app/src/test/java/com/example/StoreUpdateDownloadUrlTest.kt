package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreUpdateDownloadUrlTest {
    private val productionUrl =
        "https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download"
    private val betaUrl =
        "https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/beta/download"

    @Test
    fun acceptsOnlyTheHttpsChutkiWorkerEndpointForTheSelectedChannel() {
        assertTrue(isTrustedStoreUpdateDownloadUrl(productionUrl, "production"))
        assertTrue(isTrustedStoreUpdateDownloadUrl(betaUrl, "beta"))
    }

    @Test
    fun rejectsCrossChannelAndUntrustedDownloadUrls() {
        assertFalse(isTrustedStoreUpdateDownloadUrl(betaUrl, "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl(productionUrl, "beta"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://github.com/loanwisurau16-dot/Chutki-store-cloud/releases/latest/download/Chutki-Store.apk", "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://example.com/api/app-updates/store/download", "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("http://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/download", "production"))
    }

    @Test
    fun rejectsPathAndAuthorityTricksForBothChannels() {
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev.evil.example/api/app-updates/store/download", "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev@evil.example/api/app-updates/store/download", "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpraman15.workers.dev:8443/api/app-updates/store/download", "production"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/beta/download/other", "beta"))
        assertFalse(isTrustedStoreUpdateDownloadUrl("https://chutki-api.nurhussainpramanik15.workers.dev/api/app-updates/store/beta/download?redirect=https://github.com", "beta"))
    }
}

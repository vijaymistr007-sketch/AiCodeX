package com.aicode.feature.settings.data.repository

import com.aicode.feature.settings.data.remote.GITHUB_RELEASES_API
import com.aicode.feature.settings.data.remote.GITHUB_RELEASES_URL
import com.aicode.feature.settings.data.remote.UpdateAsset
import com.aicode.feature.settings.data.remote.selectUpdateAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateDownloadUrlTest {
    @Test
    fun usesOriginForChecksAndBrowser() {
        assertEquals("https://api.github.com/repos/vijaymistr007-sketch/AiCodeX/releases", GITHUB_RELEASES_API)
        assertEquals("https://github.com/vijaymistr007-sketch/AiCodeX/releases", GITHUB_RELEASES_URL)
    }

    @Test
    fun rejectsRewrittenOrMismatchedAssetUrls() {
        val tag = "v1.12.0"
        val name = "aicode-arm64-$tag.apk"
        val url = "$GITHUB_RELEASES_URL/download/$tag/$name"
        val asset = UpdateAsset(name, url, 100L, null)
        assertEquals(asset, selectUpdateAsset(listOf(asset), tag, "arm64"))
        for (invalid in listOf(
            url.replace("AiCodeX", "other"), url.replace("https:", "http:"),
            url.replaceFirst(tag, "v1.11.0"), url.replace("arm64", "x86_64"),
            "$GITHUB_RELEASES_URL/$url", "$url?redirect=true"
        )) {
            assertNull(selectUpdateAsset(listOf(asset.copy(url = invalid)), tag, "arm64"))
        }
    }
}

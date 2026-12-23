package com.aicode.feature.settings.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateAssetSelectorTest {
    private val tag = "v1.12.0-rc4"

    private fun asset(abi: String, version: String = tag): UpdateAsset {
        val name = "aicode-$abi-$version.apk"
        return UpdateAsset(name, "$GITHUB_RELEASES_URL/download/$version/$name", 123L, null)
    }

    @Test
    fun followsDeviceOrderAndPrefersExactAbi() {
        val arm = asset("arm64")
        val x86 = asset("x86_64")
        val assets = listOf(asset("universal"), arm, x86)
        val abis = listOf("arm64-v8a", "x86_64")
        assertEquals(arm, selectUpdateAsset(assets, tag, preferredAbiToken(abis)))
        assertEquals(x86, selectUpdateAsset(assets, tag, preferredAbiToken(abis.reversed())))
        assertNull(selectUpdateAsset(assets, tag, preferredAbiToken(listOf("armeabi-v7a", "x86"))))
        assertNull(selectUpdateAsset(assets, tag, preferredAbiToken(emptyList())))
    }

    @Test
    fun acceptsTwoPartReleaseTagsOnlyWithMatchingAssetNames() {
        val arm = asset("arm64", "v1.6")
        assertEquals(arm, selectUpdateAsset(listOf(arm), "v1.6", "arm64"))
        assertNull(selectUpdateAsset(listOf(arm), "v1.6.0", "arm64"))
        assertNull(selectUpdateAsset(listOf(asset("arm64", "v1")), "v1", "arm64"))
    }

    @Test
    fun onlySameTagUniversalCanSubstitute() {
        val wrong = listOf(asset("x86_64"), asset("arm64", "v1.12.0"), asset("universal", "beta-123abcd"),
            asset("universal", "v1.12.0-rc3"), asset("arm64").copy(name = "mapping.txt.gz"))
        assertNull(selectUpdateAsset(wrong, tag, "arm64"))
        assertEquals(asset("universal"), selectUpdateAsset(wrong + asset("universal"), tag, "arm64"))
        assertNull(selectUpdateAsset(listOf(asset("universal", "beta-123abcd")), "beta-123abcd", "arm64"))
    }
}

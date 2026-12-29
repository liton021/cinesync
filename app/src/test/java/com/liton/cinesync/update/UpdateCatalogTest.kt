package com.liton.cinesync.update

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class UpdateCatalogTest {
    @get:Rule val folder = TemporaryFolder()
    private fun release(version: String, preview: Boolean, prefix: String, draft: Boolean = false) = """
        {"tag_name":"v$version","prerelease":$preview,"draft":$draft,"body":"Better chat","assets":[
        {"name":"$prefix-arm64-v8a.apk","size":123,"browser_download_url":"https://github.com/liton021/cinesync/releases/download/v$version/$prefix-arm64-v8a.apk"}]}
    """.trimIndent()

    @Test fun versionsComparePreviewNumbersAndPromoteStableAtTheSameVersion() {
        assertTrue(UpdateCatalog.compareVersions("0.6.0-preview.12", "0.6.0-preview.9") > 0)
        assertTrue(UpdateCatalog.compareVersions("0.6.0", "0.6.0-preview.12") > 0)
        assertTrue(UpdateCatalog.compareVersions("0.10.0", "0.9.9") > 0)
    }

    @Test fun channelAndArchitectureChooseTheMatchingPackageWithoutDrafts() {
        val catalog = "[${release("0.6.0", false, "cinesync")},${release("0.7.0-preview.2", true, "cinesync-preview")},${release("1.0.0", false, "cinesync", true)}]"
        val stable = UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "0.5.5", "com.liton.cinesync")!!
        assertEquals("0.6.0", stable.version)
        assertEquals("Better chat", stable.notes)
        val preview = UpdateCatalog.select(catalog, UpdateChannel.PREVIEW, "arm64-v8a", "0.6.0-preview.1", "com.liton.cinesync.preview")!!
        assertEquals("cinesync-preview-arm64-v8a.apk", preview.assetName)
        assertNull(UpdateCatalog.select(catalog, UpdateChannel.STABLE, "x86_64", "0.5.5", "com.liton.cinesync"))
        assertNull(UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "0.6.0", "com.liton.cinesync"))
        assertNotNull(UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "0.7.0-preview.2", "com.liton.cinesync.preview"))
    }

    @Test fun corruptedDownloadsFailVerification() {
        val file = folder.newFile().apply { writeText("complete apk fixture") }
        val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        UpdateCatalog.verifyChecksum(file, hash)
        file.appendText("modified")
        assertTrue(runCatching { UpdateCatalog.verifyChecksum(file, hash) }.isFailure)
    }

    @Test fun launchPromotesStableWithoutMixingPreviewPackages() {
        val catalog = "[${release("1.0.0", false, "cinesync")},${release("0.7.0-preview.125", true, "cinesync-preview")},${release("0.6.0", false, "cinesync")}]"
        val upgrade = UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "0.6.0", "com.liton.cinesync")!!
        assertEquals("1.0.0", upgrade.version)
        assertEquals("cinesync-arm64-v8a.apk", upgrade.assetName)
        assertNull(UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "1.0.0", "com.liton.cinesync"))
        assertNull(UpdateCatalog.select(catalog, UpdateChannel.PREVIEW, "arm64-v8a", "0.7.0-preview.125", "com.liton.cinesync.preview"))
        assertEquals("1.0.0", UpdateCatalog.select(catalog, UpdateChannel.STABLE, "arm64-v8a", "0.7.0-preview.125", "com.liton.cinesync.preview")?.version)
    }
}

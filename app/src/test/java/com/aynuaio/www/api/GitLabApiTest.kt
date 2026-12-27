package com.aynuaio.www.api

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class GitLabApiTest {
    private val sha = "a".repeat(64)
    private fun release(links: String) = GitLabApi.parseRelease(JsonParser.parseString(
        """{"tag_name":"v26.12.31","description":"更新说明","released_at":"2026-12-31T10:00:00Z",
            "assets":{"links":[$links],"sources":[{"format":"zip"}]}}"""
    ).asJsonObject)

    @Test fun missingAttachmentKeepsReleaseNotes() {
        val result = release("")
        assertEquals("更新说明", result.body)
        assertEquals("2026-12-31", result.publishedAt)
        assertNull(result.apkAsset)
    }

    @Test fun prefersArm64AndDirectLink() {
        val file = release("""
            {"name":"app.apk","url":"https://gitlab.com/generic.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"下载","direct_asset_url":"https://gitlab.com/app-arm64.apk","url":"https://gitlab.com/file","digest":"sha256:$sha","size":"2000"}
        """).apkAsset!!
        assertEquals("app-arm64.apk", file.name)
        assertEquals("https://gitlab.com/app-arm64.apk", file.downloadUrl)
        assertEquals(sha, file.sha256)
        assertEquals(2000L, file.sizeBytes)
    }

    @Test fun ignoresUnsupportedFiles() {
        assertNull(release("""
            {"name":"a.apk","url":"http://gitlab.com/a.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"debug.apk","url":"https://gitlab.com/debug.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"x86.apk","url":"https://gitlab.com/x86.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"source.zip","url":"https://gitlab.com/source.zip","digest":"sha256:$sha","size":"1000"}
        """).apkAsset)
    }

    @Test fun rejectsUntrustedHostMissingDigestAndInvalidSize() {
        assertNull(release("""
            {"name":"a.apk","url":"https://evil.example/a.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"b.apk","url":"https://gitlab.com.evil.example/b.apk","digest":"sha256:$sha","size":"1000"},
            {"name":"c.apk","url":"https://gitlab.com/c.apk","size":"1000"},
            {"name":"d.apk","url":"https://gitlab.com/d.apk","digest":"sha256:abc","size":"1000"},
            {"name":"e.apk","url":"https://gitlab.com/e.apk","digest":"sha256:$sha","size":"0"},
            {"name":"f.apk","url":"https://gitlab.com/f.apk","digest":"sha256:$sha"}
        """).apkAsset)
    }

    @Test fun productionReleaseDescriptionProvidesSizeAndDigestContract() {
        // Shape observed from the live GitLab releases API: links have no digest/size fields.
        val json = """
            {
              "tag_name":"v26.12.33",
              "description":"### 修复\r\n\r\n- APK：`aynu-aio-v26.12.33-arm64-v8a.apk`\r\n- 大小：`2,234,816` 字节\r\n- SHA-256：`0f24a2e597503e3160cc62f9ea6e03d112a525243e8deac112e6fa80882eab3c`",
              "released_at":"2026-12-27T15:52:04.207Z",
              "assets":{"links":[{
                "id":15528347,
                "name":"aynu-aio-v26.12.33-arm64-v8a.apk",
                "url":"https://gitlab.com/api/v4/projects/staryears07%2Faynu-aio/packages/generic/release-assets/v26.12.33/aynu-aio-v26.12.33-arm64-v8a.apk",
                "direct_asset_url":"https://gitlab.com/staryears07/aynu-aio/-/releases/v26.12.33/downloads/aynu-aio-v26.12.33-arm64-v8a.apk",
                "link_type":"other"
              }]}
            }
        """.trimIndent()
        val file = GitLabApi.parseRelease(JsonParser.parseString(json).asJsonObject).apkAsset!!
        assertEquals("aynu-aio-v26.12.33-arm64-v8a.apk", file.name)
        assertEquals(2_234_816L, file.sizeBytes)
        assertEquals("0f24a2e597503e3160cc62f9ea6e03d112a525243e8deac112e6fa80882eab3c", file.sha256)
        assertEquals(
            "https://gitlab.com/staryears07/aynu-aio/-/releases/v26.12.33/downloads/aynu-aio-v26.12.33-arm64-v8a.apk",
            file.downloadUrl
        )
    }

    @Test fun descriptionMetadataMustMatchAssetName() {
        val json = """
            {
              "tag_name":"v1",
              "description":"- APK：`other.apk`\n- 大小：`100` 字节\n- SHA-256：`$sha`",
              "released_at":"2026-12-27T15:52:04Z",
              "assets":{"links":[{"name":"app.apk","direct_asset_url":"https://gitlab.com/app.apk"}]}
            }
        """.trimIndent()
        assertNull(GitLabApi.parseRelease(JsonParser.parseString(json).asJsonObject).apkAsset)
    }
}

package com.aynuaio.www.api

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class GitLabApiTest {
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
            {"name":"app.apk","url":"https://example.org/generic.apk"},
            {"name":"下载","direct_asset_url":"https://example.org/app-arm64.apk","url":"https://example.org/file"}
        """).apkAsset!!
        assertEquals("app-arm64.apk", file.name)
        assertEquals("https://example.org/app-arm64.apk", file.downloadUrl)
    }

    @Test fun ignoresUnsupportedFiles() {
        assertNull(release("""
            {"name":"a.apk","url":"http://example.org/a.apk"},
            {"name":"debug.apk","url":"https://example.org/debug.apk"},
            {"name":"x86.apk","url":"https://example.org/x86.apk"},
            {"name":"source.zip","url":"https://example.org/source.zip"}
        """).apkAsset)
    }
}

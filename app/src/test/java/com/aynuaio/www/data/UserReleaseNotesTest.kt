package com.aynuaio.www.data

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class UserReleaseNotesTest {
    private fun document(): String = listOf(
        File("src/main/assets/APP_CHANGELOG.md"),
        File("app/src/main/assets/APP_CHANGELOG.md")
    ).first { it.isFile }.readText(Charsets.UTF_8)

    @Test fun bundledChangelogContainsReleaseMarkdown() {
        val note = UserReleaseNotes.parse(document()).single { it.version == "v26.12.32" }
        assertTrue(note.items.isNotEmpty())
        assertTrue(note.markdown.contains("**「其他」页取件码**"))
    }

    @Test fun noSemanticKeywordFilter() {
        val source = "<!-- linyu-release-notes:1 -->\n## v1.0.0 | 2026-12-01\n- 改善体验\n- 兼容新设备\n- [Android] 精简提示\n## v1.1.0 | 待发布\n- 未发布"
        val note = UserReleaseNotes.parse(source).single()
        assertEquals("v1.0.0", note.version)
        assertEquals(listOf("改善体验", "兼容新设备", "精简提示"), note.items)
    }

    @Test fun displayRemovesOnlyTrailingSentenceStops() {
        val legacy = UserReleaseNote("v1.0.0", "2026-12-01", listOf("支持 Android 8.0。 ", "消费 0.025 元。", "区分“结算中”。金额准确。"))
        assertEquals("• 支持 Android 8.0\n• 消费 0.025 元\n• 区分“结算中”。金额准确", legacy.text)
    }

    @Test fun badOrPartialRemoteDoesNotEraseHistory() {
        val sample = "<!-- linyu-release-notes:1 -->\n## v1.0.0 | 2026-12-01\n- 初始版本"
        val notes = UserReleaseNotes.parse(sample)
        assertTrue(UserReleaseNotes.parse("<html>error</html>").isEmpty())
        assertEquals(notes, UserReleaseNotes.merge(emptyList(), notes))
        assertEquals(notes, UserReleaseNotes.parse(sample.replace("\n", "\r\n")))
        val updated = notes.first().copy(items = listOf("修订文案"))
        assertEquals(notes.size, UserReleaseNotes.merge(listOf(updated), notes).size)
        assertEquals(updated, UserReleaseNotes.merge(listOf(updated), notes).first())
    }
}

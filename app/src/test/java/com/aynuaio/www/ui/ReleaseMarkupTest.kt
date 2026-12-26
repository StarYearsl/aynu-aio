package com.aynuaio.www.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.aynuaio.www.data.UserReleaseNotes
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.*
import org.junit.Assert.*
import org.junit.Test

class ReleaseMarkupTest {
    @Test fun keepsSectionsAndCodeInVersionBody() {
        val source = """
            <!-- linyu-release-notes:1 -->
            ## v2.0 | 2026-12-26
            ### 安全与稳定性
            - [Android] **账号**说明
            > 提示
            ~~~
            ## v3.0 | 2026-12-27
            ~~~
            ## v1.0 | 2026-12-01
            一段普通文字。
        """.trimIndent()
        val notes = UserReleaseNotes.parse(source)
        assertEquals(listOf("v2.0", "v1.0"), notes.map { it.version })
        val first = ReleaseMarkup.parse(notes.first().markdown).firstChild
        assertTrue(first is Heading)
        assertTrue(first.next is BulletList)
        assertTrue(first.next.next is BlockQuote)
        assertTrue(first.next.next.next is FencedCodeBlock)
        assertFalse(notes.first().markdown.contains("[Android]"))
        assertEquals("一段普通文字。", notes.last().markdown)
    }

    @Test fun inlineStylesAndSafeLinks() {
        val node = ReleaseMarkup.parse("**加粗** *斜体* ~~删除~~ [官网](https://example.com) [其它](intent://test)").firstChild
        val text = ReleaseMarkup.inline(node, Color.Black, Color.Blue)
        assertEquals("加粗 斜体 删除 官网 其它", text.text)
        assertTrue(text.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertEquals(1, text.getLinkAnnotations(0, text.length).size)
    }

    @Test fun recognizesTables() {
        val doc = ReleaseMarkup.parse("| 分类 | 内容 |\n| --- | --- |\n| 新增 | 电费 |")
        assertTrue(doc.firstChild is TableBlock)
    }
}

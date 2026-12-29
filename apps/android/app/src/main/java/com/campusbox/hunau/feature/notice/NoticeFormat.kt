package com.campusbox.hunau.feature.notice

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.nodes.Entities

// 只输出排版标记，链接统一走附件区，避免正文链接绕过作业导航。
internal fun noticeHtml(root: Element): String = buildString {
    fun visit(node: org.jsoup.nodes.Node) {
        if (node is TextNode) {
            append(Entities.escape(node.wholeText)
                .replace(Regex("""!?\[([^\]]+)]\(https?://[^\s)]+\)"""), "<u>$1</u>")
                .replace(Regex("""(^|\n)#{1,6}\s+([^\n]+)"""), "$1<big><b>$2</b></big>")
                .replace(Regex("""(^|\n)[-*+]\s+"""), "$1• ")
                .replace(Regex("""(^|\n)&gt; """), "$1┃ ")
                .replace(Regex("""\*\*(.+?)\*\*|__(.+?)__"""), "<b>$1$2</b>")
                .replace(Regex("""\*([^*\n]+)\*"""), "<i>$1</i>")
                .replace(Regex("""~~(.+?)~~"""), "<s>$1</s>")
                .replace(Regex("""`([^`\n]+)`"""), "<tt>$1</tt>"))
            return
        }
        if (node !is Element) return
        val tag = node.tagName()
        if (tag == "br") { append("<br>"); return }
        val block = tag in setOf("p","div","li","tr","h1","h2","h3","h4","blockquote")
        if (block && isNotEmpty() && !endsWith("<br>")) append("<br>")
        val css = node.attr("style").lowercase().replace(" ", "")
        val styles = mutableListOf<String>()
        if (tag in listOf("strong","b","h1","h2","h3","h4") || Regex("font-weight:(bold|[6-9]00)").containsMatchIn(css)) styles += "b"
        if (tag in listOf("em","i") || "font-style:italic" in css) styles += "i"
        if (tag in listOf("a","u") || "underline" in css) styles += "u"
        if (tag in listOf("s","del")) styles += "s"
        if (tag in listOf("h1","h2","big") || Regex("""font-size:([2-9]\dpx|1\.[3-9]em)""").containsMatchIn(css)) styles += "big"
        if (tag == "mark" && "background" !in css) styles += "span style=\"background-color:#fff39b;\""
        for (key in listOf("color","background-color")) {
            val value = Regex("(?:^|;)$key:([^;]+)").find(css.replace("background:", "background-color:"))?.groupValues?.get(1)?.removeSuffix("!important")
                ?: if (key == "color") node.attr("color") else ""
            val rgb = Regex("""rgb\((\d{1,3}),(\d{1,3}),(\d{1,3})\)""").matchEntire(value)
            val color = if (value.matches(Regex("#[a-fA-F0-9]{3}"))) "#" + value.drop(1).map { "$it$it" }.joinToString("") else rgb?.groupValues?.drop(1)?.joinToString("", "#") { "%02x".format(it.toInt().coerceAtMost(255)) } ?: value
            if (color.matches(Regex("#[a-fA-F0-9]{6}|[a-z]+"))) styles += "span style=\"$key:$color;\""
        }
        styles.forEach { append("<$it>") }
        node.childNodes().forEach { visit(it) }
        styles.asReversed().forEach { append("</" + it.substringBefore(' ') + ">") }
        if (block && !endsWith("<br>")) append("<br>")
    }
    visit(root)
}.removeSuffix("<br>")

internal fun formattedNotice(row: Notice): AnnotatedString =
    if (row.html.isBlank()) AnnotatedString(row.body) else AnnotatedString.fromHtml(row.html)

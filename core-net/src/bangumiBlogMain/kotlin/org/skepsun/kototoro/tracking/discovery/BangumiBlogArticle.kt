package org.skepsun.kototoro.tracking.discovery

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

data class BangumiBlogBlock(val kind: String, val text: String, val imageUrl: String? = null)

private val bangumiImage = Regex("""https://lain\.bgm\.tv/pic/[a-zA-Z0-9_./-]+\.(?:jpg|jpeg|png|webp|gif|avif)""", RegexOption.IGNORE_CASE)
private val skippedTags = setOf("script", "style", "iframe", "noscript", "object", "embed", "svg", "video", "audio", "form")
private val blockTags = setOf("div", "p", "blockquote", "li", "ol", "ul", "pre", "hr", "h1", "h2", "h3", "h4", "h5", "h6")

/** Parse only the public blog body. Never pass page HTML to the renderer. */
fun parseBangumiBlogArticle(html: String): List<BangumiBlogBlock> {
    if (html.length > 768 * 1024) return emptyList()
    val article = Ksoup.parse(html, "").getElementById("entry_content") ?: return emptyList()
    val blocks = mutableListOf<BangumiBlogBlock>()
    val text = StringBuilder()
    var images = 0
    fun flush() {
        val value = text.toString().trim()
        if (value.isNotEmpty()) blocks += BangumiBlogBlock("text", value)
        text.clear()
    }
    fun walk(node: Node, depth: Int) {
        if (depth > 96) return
        when (node) {
            is TextNode -> text.append(node.getWholeText())
            is Element -> {
                val tag = node.normalName()
                if (tag in skippedTags || node.hasAttr("hidden")) return
                if (tag == "img") {
                    val src = node.attr("src").trim().let { if (it.startsWith("//")) "https:$it" else it }
                    if (images < 32 && bangumiImage.matches(src) && ".." !in src) {
                        flush()
                        images++
                        blocks += BangumiBlogBlock("image", node.attr("alt").trim(), src)
                    }
                    return
                }
                if (tag == "br") {
                    if (text.isNotEmpty() && text.last() == '\n') flush() else text.append('\n')
                    return
                }
                if (tag in blockTags) flush()
                if (tag == "li") text.append("• ")
                node.childNodes().forEach { walk(it, depth + 1) }
                if (tag in blockTags) flush()
            }
        }
    }
    article.childNodes().forEach { walk(it, 0) }
    flush()
    return blocks
}

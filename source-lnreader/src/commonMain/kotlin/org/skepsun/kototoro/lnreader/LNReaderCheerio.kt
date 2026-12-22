package org.skepsun.kototoro.lnreader

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Comment
import com.fleeksoft.ksoup.nodes.DataNode
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.select.Elements
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The native side of the cheerio front end (`__nativeCheerio(type, ...)`): Android's Jsoup implementation from
 * `LNReaderEngine.registerCheerioBridge`, on Ksoup, with the same commands and the same JSON answers. Elements are
 * kept by numeric handle for the lifetime of one plugin context.
 */
internal class LNReaderCheerio {
    private val parsedElements = HashMap<Int, Element>()
    private val contentNodes = HashMap<Int, Node>()
    private var idCounter = 0

    fun call(args: List<String?>): String {
        val type = args.getOrNull(0) ?: return "{}"
        return when (type) {
            "outerHtml" -> {
                val id = args.getOrNull(1)?.toIntOrNull()
                (contentNodes[id] ?: parsedElements[id])?.outerHtml().orEmpty()
            }
            "contents" -> contents(args.getOrNull(1)?.toIntOrNull())
            "parse" -> {
                val docId = idCounter++
                try {
                    parsedElements[docId] = Ksoup.parse(args.getOrNull(1) ?: "")
                    docId.toString()
                } catch (_: Exception) {
                    "-1"
                }
            }
            "mutate" -> mutate(
                args.getOrNull(1)?.toIntOrNull() ?: -1,
                args.getOrNull(2) ?: "",
                args.getOrNull(3) ?: "",
                args.getOrNull(4),
            )
            "query" -> query(args.getOrNull(1)?.toIntOrNull() ?: -1, args.getOrNull(2) ?: "")
            else -> "{}"
        }
    }

    private fun parseNodes(htmlOrText: String): List<Node> {
        if (htmlOrText.isEmpty()) return emptyList()
        return if (htmlOrText.contains("<") && htmlOrText.contains(">")) {
            Ksoup.parseBodyFragment(htmlOrText).body().childNodesCopy()
        } else {
            listOf(TextNode(htmlOrText))
        }
    }

    private fun contents(id: Int?): String {
        val items = mutableListOf<JsonObject>()
        for (node in parsedElements[id]?.childNodes().orEmpty()) {
            val nodeId = idCounter++
            contentNodes[nodeId] = node
            val element = node as? Element
            if (element != null) parsedElements[nodeId] = element
            val attrs = JsonObject(element?.attributes()?.associate { it.key to JsonPrimitive(it.value) }.orEmpty())
            val nodeType = when (node) {
                is TextNode -> "text"
                is Comment -> "comment"
                is DataNode -> "text"
                else -> "tag"
            }
            val data = when (node) {
                is TextNode -> node.getWholeText()
                is Comment -> node.getData()
                is DataNode -> node.getWholeData()
                else -> ""
            }
            items += buildJsonObject {
                put("id", nodeId.toString())
                put("type", nodeType)
                put("data", data)
                put("name", element?.normalName().orEmpty())
                put("tagName", element?.tagName().orEmpty())
                put("text", element?.text() ?: data)
                put("html", element?.html().orEmpty())
                put("attrs", attrs)
                put("attribs", attrs)
            }
        }
        return JsonObject(mapOf("items" to JsonArray(items))).toString()
    }

    private fun mutate(targetId: Int, action: String, value: String, extra: String?): String {
        val element = parsedElements[targetId] ?: return "false"
        try {
            when (action) {
                "replaceWith" -> {
                    if (element.parent() == null) return "false"
                    val nodes = parseNodes(value)
                    for (node in nodes) element.before(node)
                    element.remove()
                }
                "before" -> {
                    if (element.parent() == null) return "false"
                    for (node in parseNodes(value)) element.before(node)
                }
                "after" -> {
                    if (element.parent() == null) return "false"
                    for (node in parseNodes(value).asReversed()) element.after(node)
                }
                "append" -> for (node in parseNodes(value)) element.appendChild(node)
                "prepend" -> for (node in parseNodes(value).asReversed()) element.prependChild(node)
                "empty" -> element.empty()
                "remove" -> element.remove()
                "removeAttr" -> element.removeAttr(value)
                "addClass" -> element.addClass(value)
                "removeClass" -> element.removeClass(value)
                "toggleClass" -> element.toggleClass(value)
                "wrap" -> if (value.isNotEmpty()) element.wrap(value)
                "unwrap" -> element.unwrap()
                "setText" -> element.text(value)
                "setHtml" -> element.html(value)
                "setAttr" -> element.attr(value, extra ?: "")
                else -> return "false"
            }
            return "true"
        } catch (_: Exception) {
            return "false"
        }
    }

    private fun Element.textLikeCheerio(): String {
        val whole = wholeText()
        return if (whole.contains("\n")) whole else text()
    }

    private fun query(parentId: Int, selector: String): String {
        val parent = parsedElements[parentId] ?: return "{}"
        try {
            if (selector.startsWith("__is__:")) {
                return if (parent.`is`(selector.substringAfter("__is__:"))) "true" else "false"
            }
            if (selector == "__root_text__" || selector == "__text__") return parent.textLikeCheerio()
            if (selector == "__root_html__" || selector == "__html__") return parent.html()
            if (selector == "__remove__") {
                parent.remove()
                return "true"
            }
            val selection: List<Element> = when {
                selector.startsWith("__parent__") -> {
                    val sub = selector.substringAfter("__parent__").removePrefix(":")
                    val p = parent.parent()
                    if (p == null || (sub.isNotEmpty() && !p.`is`(sub))) emptyList() else listOf(p)
                }
                selector.startsWith("__parents__") -> {
                    val sub = selector.substringAfter("__parents__").removePrefix(":")
                    val parents = parent.parents()
                    if (sub.isNotEmpty()) parents.filter { it.`is`(sub) } else parents
                }
                selector.startsWith("__next__") -> {
                    val sub = selector.substringAfter("__next__").removePrefix(":")
                    val next = parent.nextElementSibling()
                    if (next == null || (sub.isNotEmpty() && !next.`is`(sub))) emptyList() else listOf(next)
                }
                selector.startsWith("__prev__") -> {
                    val sub = selector.substringAfter("__prev__").removePrefix(":")
                    val prev = parent.previousElementSibling()
                    if (prev == null || (sub.isNotEmpty() && !prev.`is`(sub))) emptyList() else listOf(prev)
                }
                selector.startsWith("__nextUntil__") || selector.startsWith("__prevUntil__") -> {
                    val forward = selector.startsWith("__nextUntil__")
                    val stop = selector.substringAfter("__", "").substringAfter("__").removePrefix(":")
                    val result = mutableListOf<Element>()
                    var sibling = if (forward) parent.nextElementSibling() else parent.previousElementSibling()
                    while (sibling != null && (stop.isEmpty() || !sibling.`is`(stop))) {
                        result.add(sibling)
                        sibling = if (forward) sibling.nextElementSibling() else sibling.previousElementSibling()
                    }
                    result
                }
                selector.startsWith("__nextAll__") -> {
                    val sub = selector.substringAfter("__nextAll__").removePrefix(":")
                    val index = parent.elementSiblingIndex()
                    val all = parent.parent()?.children().orEmpty().filter { it.elementSiblingIndex() > index }
                    if (sub.isNotEmpty()) selectWithin(all, sub) else all
                }
                selector.startsWith("__prevAll__") -> {
                    val sub = selector.substringAfter("__prevAll__").removePrefix(":")
                    val index = parent.elementSiblingIndex()
                    val all = parent.parent()?.children().orEmpty().filter { it.elementSiblingIndex() < index }.reversed()
                    if (sub.isNotEmpty()) selectWithin(all, sub) else all
                }
                selector.startsWith("__siblings__") -> {
                    val sub = selector.substringAfter("__siblings__").removePrefix(":")
                    val siblings = parent.siblingElements()
                    if (sub.isNotEmpty()) selectWithin(siblings, sub) else siblings
                }
                selector.startsWith("__closest__:") -> listOfNotNull(parent.closest(selector.substringAfter("__closest__:")))
                selector.startsWith("__children__") -> {
                    val sub = selector.substringAfter("__children__").removePrefix(":")
                    val children = parent.children()
                    if (sub.isNotEmpty()) selectWithin(children, sub) else children
                }
                selector.isNotEmpty() -> parent.select(selector)
                else -> emptyList()
            }
            val items = selection.map { element ->
                val id = idCounter++
                parsedElements[id] = element
                val attrs = JsonObject(element.attributes().associate { it.key to JsonPrimitive(it.value) })
                buildJsonObject {
                    put("id", id.toString())
                    put("text", element.textLikeCheerio())
                    put("html", element.html())
                    put("tagName", element.tagName())
                    put("name", element.tagName().lowercase())
                    put("attrs", attrs)
                    put("attribs", attrs)
                }
            }
            val selectionText = if (selection.size == 1) {
                selection.first().textLikeCheerio()
            } else {
                val whole = selection.joinToString("") { it.wholeText() }
                if (whole.contains("\n")) whole else Elements(selection).text()
            }
            val firstAttrs = JsonObject(selection.firstOrNull()?.attributes()?.associate { it.key to JsonPrimitive(it.value) }.orEmpty())
            return buildJsonObject {
                put("text", selectionText)
                put("html", Elements(selection).html())
                put("attrs", firstAttrs)
                put("items", JsonArray(items))
            }.toString()
        } catch (_: Exception) {
            return "{}"
        }
    }

    /**
     * cheerio's `children(sel)`, `siblings(sel)`, `nextAll(sel)`, `prevAll(sel)`: the given elements that match [sub].
     * (Android passes these through Jsoup's `Elements.select`, which also returns matching descendants.)
     */
    private fun selectWithin(elements: List<Element>, sub: String): List<Element> = elements.filter { it.`is`(sub) }
}

package org.skepsun.kototoro.sourcescore

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

class SourceScoreBackupRulesTest {

    private fun xmlFile(name: String): File {
        val candidates = listOf(
            File("src/main/res/xml/$name"),
            File("app/src/main/res/xml/$name"),
        )
        return candidates.firstOrNull { it.isFile } ?: error("cannot find $name in ${File(".").absolutePath}")
    }

    private fun excludes(file: File): List<Pair<String, String>> {
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
        val nodes = document.getElementsByTagName("exclude")
        return (0 until nodes.length).map { index ->
            val element = nodes.item(index) as Element
            element.getAttribute("domain") to element.getAttribute("path")
        }
    }

    @Test
    fun `both backup and device transfer exclude local score state, upload state and sealed key`() {
        val file = xmlFile("backup_rules.xml")
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
        for (section in listOf("cloud-backup", "device-transfer")) {
            val nodes = document.getElementsByTagName(section)
            assertTrue(nodes.length == 1, "$section section missing in ${file.name}")
            val sectionElement = nodes.item(0) as Element
            val excluded = (0 until sectionElement.childNodes.length).map { sectionElement.childNodes.item(it) }
                .filterIsInstance<Element>()
                .filter { it.tagName == "exclude" }
                .map { it.getAttribute("domain") to it.getAttribute("path") }
            assertTrue(("sharedpref" to "source_score_upload_local.xml") in excluded, "$section must exclude upload state")
            assertTrue(("sharedpref" to "source_score_upload_key.xml") in excluded, "$section must exclude sealed key")
            assertTrue(("sharedpref" to "source_score_local.xml") in excluded, "$section must exclude local score state")
        }
    }

    @Test
    fun `full backup content excludes local score state, upload state and sealed key`() {
        val excluded = excludes(xmlFile("backup_content.xml"))
        assertTrue(("sharedpref" to "source_score_upload_local.xml") in excluded)
        assertTrue(("sharedpref" to "source_score_upload_key.xml") in excluded)
        assertTrue(("sharedpref" to "source_score_local.xml") in excluded)
    }
}

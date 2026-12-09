package com.appora.app.data.plist

import androidx.compose.foundation.layout.size
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.w3c.dom.Element

/**
 * XML property-list reader used for plists that are not bplist-encoded.
 *
 * This uses the JDK DOM parser rather than android.util.Xml so the IPA inspector
 * can be unit-tested on a plain JVM and reused outside the Android process.
 */
object XmlPlistReader {

    fun parse(bytes: ByteArray): Map<String, PlistValue> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isValidating = false
        factory.isNamespaceAware = false
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }

        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val root = document.documentElement
        val dict = root.childElements().firstOrNull { it.tagName == "dict" } ?: root
        return parseElement(dict).dict()
    }

    private fun parseElement(element: Element): PlistValue = when (element.tagName) {
        "dict" -> {
            val map = LinkedHashMap<String, PlistValue>()
            val children = element.childElements()
            var index = 0
            while (index < children.size) {
                val child = children[index]
                if (child.tagName == "key" && index + 1 < children.size) {
                    map[child.textContent.trim()] = parseElement(children[index + 1])
                    index += 2
                } else {
                    index++
                }
            }
            PlistValue.DictValue(map)
        }

        "array" -> PlistValue.ArrayValue(element.childElements().map(::parseElement))
        "true" -> PlistValue.BooleanValue(true)
        "false" -> PlistValue.BooleanValue(false)
        "integer" -> PlistValue.IntegerValue(element.textContent.trim().toLongOrNull() ?: 0L)
        "real" -> PlistValue.RealValue(element.textContent.trim().toDoubleOrNull() ?: 0.0)
        "date" -> PlistValue.StringValue(element.textContent.trim())
        "string" -> PlistValue.StringValue(element.textContent)
        "data" -> runCatching {
            PlistValue.DataValue(Base64.getDecoder().decode(element.textContent.trim()))
        }.getOrDefault(PlistValue.DataValue(ByteArray(0)))

        else -> {
            if (element.childElements().isNotEmpty()) {
                parseElement(element.childElements().first())
            } else {
                PlistValue.StringValue(element.textContent)
            }
        }
    }

    private fun Element.childElements(): List<Element> {
        val result = mutableListOf<Element>()
        var node = firstChild
        while (node != null) {
            if (node is Element) result += node
            node = node.nextSibling
        }
        return result
    }
}

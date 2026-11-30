package com.niblet.app.util

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** XML parsing for untrusted catalog and EPUB metadata. DTDs and external entities are disabled. */
object SecureXml {
    const val DEFAULT_MAX_BYTES = 8L * 1024L * 1024L

    fun parse(input: InputStream, maxBytes: Long = DEFAULT_MAX_BYTES): org.w3c.dom.Document {
        require(maxBytes > 0) { "XML size limit must be positive" }
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "XML document exceeds the ${maxBytes}-byte limit" }
            output.write(buffer, 0, count)
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            setExpandEntityReferences(false)
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            // These JAXP attributes are defense in depth; older Android releases may
            // not expose them. The required parser features above still fail closed.
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
            setErrorHandler(object : DefaultHandler() {
                override fun error(exception: SAXParseException) = throw exception
                override fun fatalError(exception: SAXParseException) = throw exception
            })
        }
        return builder.parse(ByteArrayInputStream(output.toByteArray()))
    }

    fun directChildren(parent: Element, localName: String): List<Element> {
        val result = ArrayList<Element>()
        val nodes: NodeList = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == Node.ELEMENT_NODE &&
                (node.localName == localName || node.nodeName.substringAfter(':') == localName)
            ) result.add(node as Element)
        }
        return result
    }

    fun descendants(parent: Element, localName: String): List<Element> {
        val nodes = parent.getElementsByTagNameNS("*", localName)
        if (nodes.length > 0) return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
        val fallback = parent.getElementsByTagName(localName)
        return (0 until fallback.length).mapNotNull { fallback.item(it) as? Element }
    }

    fun firstChildText(parent: Element, localName: String): String? =
        directChildren(parent, localName).firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
}

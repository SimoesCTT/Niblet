package com.niblet.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class SecureXmlTest {
    @Test
    fun parsesNamespaceAwareFeedAndOnlyDirectLinks() {
        val xml = """<?xml version="1.0"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <link rel="next" href="page2.xml"/>
              <entry><title>Book</title><link rel="subsection" href="book.xml"/></entry>
            </feed>""".trimIndent()
        val document = SecureXml.parse(ByteArrayInputStream(xml.toByteArray()))
        assertEquals(1, SecureXml.directChildren(document.documentElement, "link").size)
        assertEquals(1, SecureXml.directChildren(document.documentElement, "entry").size)
    }

    @Test
    fun rejectsDoctypeAndExternalEntityDeclarations() {
        val xml = """<!DOCTYPE feed [<!ENTITY x SYSTEM "file:///etc/passwd">]><feed>&x;</feed>"""
        assertThrows(Exception::class.java) {
            SecureXml.parse(ByteArrayInputStream(xml.toByteArray()))
        }
    }

    @Test
    fun enforcesXmlInputLimit() {
        val xml = "<feed>123456789</feed>"
        assertThrows(IllegalArgumentException::class.java) {
            SecureXml.parse(ByteArrayInputStream(xml.toByteArray()), 8)
        }
    }
}

/*
 * Copyright (C) 2005, The Beangle Software.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.beangle.commons.xml

import org.beangle.commons.io.IOs
import org.beangle.commons.lang.ClassLoaders
import org.scalatest.funspec.AnyFunSpec
import org.scalatest.matchers.should.Matchers
import org.xml.sax.SAXParseException

import java.nio.file.Files

class DocumentTest extends AnyFunSpec, Matchers {
  val doc = Document.parse(IOs.readString(ClassLoaders.getResource("document-test.xml").get.openStream()))

  describe("Document") {
    it("parse") {
      val logbackxml =
        """
          |<configuration debug="false">
          |  <appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
          |    <encoder>
          |      <pattern>%d{MM-dd HH:mm:ss.SSS} %-5level %logger{30} - %msg%n</pattern>
          |    </encoder>
          |  </appender>
          |  <root level="INFO">
          |    <appender-ref ref="STDOUT"/>
          |  </root>
          |</configuration>
          |
          |""".stripMargin
      val config = Document.parse(logbackxml)
      (config \ "appender" \ "encoder" \ "pattern") foreach { e =>
        println(e.text)
      }
    }
    it("get attribute") {
      (doc \ "web" \ "initializer") foreach { i =>
        println((i \ "@class").text)
      }
    }
    it("get getDescendants") {
      val bundles = (doc \\ "static" \\ "bundle")
      assert(21 == bundles.size)
    }
    it("get children") {
      (doc \ "_").nonEmpty should be(true)
    }
    it("get deep path") {
      (doc \ "template" \ "freemarker" \ "props") foreach { ps =>
        val props = (ps \ "prop").map { p =>
          val key = (p \ "@key").text
          val value = p.text
          (key, value)
        }.toMap
        val isDefault = "true" == (ps \ "@default").text
        isDefault should be(true)
        props.isEmpty should be(false)
      }
    }
    it("get root") {
      val beangle = (doc \\ "beangle")
      beangle.size should equal(1)
    }
    it("merge") {
      val cfg1 =
        """<?xml version="1.0"?>
          |<beangle>
          |  <cdi>
          |    <module class="org.beangle.serializer.json.DefaultModule"/>
          |    <module class="org.beangle.serializer.xml.DefaultModule"/>
          |  </cdi>
          |</beangle>
          |""".stripMargin

      val cfg2 =
        """<?xml version="1.0"?>
          |<beangle>
          |  <cdi>
          |    <module class="org.beangle.serializer.json.DefaultModule"/>
          |    <module class="org.beangle.serializer.text.DefaultModule"/>
          |  </cdi>
          |</beangle>
          |""".stripMargin

      val doc1 = Document.parse(cfg1)
      val doc2 = Document.parse(cfg2)
      doc1.merge(doc2)
      val cdi = (doc1 \ "cdi")
      assert(cdi.length == 2)
    }
    it("parse innerText with tag"){
      val doc = Document.parse("<?xml version=\"1.0\"?><table><tr><td>text1<span>ddd</span></td></tr></table>")
      val expected =
        """<?xml version="1.0" encoding="UTF-8" ?>
          |<table>
          |  <tr>
          |    <td>
          |      text1
          |      <span>
          |      ddd
          |      </span>
          |    </td>
          |  </tr>
          |</table>
          |""".stripMargin
      assert(doc.toXml.trim().equals(expected.trim()))
    }
    it("reject DTD and external entities") {
      val secret = Files.createTempFile("beangle-xxe-", ".txt")
      try {
        Files.writeString(secret, "xxe-secret")
        val internalDtd =
          s"""<?xml version="1.0"?>
             |<!DOCTYPE foo [<!ENTITY xxe SYSTEM "${secret.toUri}">]>
             |<foo>&xxe;</foo>""".stripMargin
        intercept[SAXParseException] {
          Document.parse(internalDtd)
        }

        val externalDtd =
          s"""<?xml version="1.0"?>
             |<!DOCTYPE foo SYSTEM "${secret.toUri}">
             |<foo/>""".stripMargin
        intercept[SAXParseException] {
          Document.parse(externalDtd)
        }
      } finally {
        Files.deleteIfExists(secret)
      }
    }
  }

}

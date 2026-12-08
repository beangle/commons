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

package org.beangle.commons.aot

import org.beangle.commons.aot.AotPolicy.Category.*
import org.beangle.commons.json.{Json, JsonArray, JsonObject}
import org.beangle.commons.lang.testbean.TestEnum
import org.scalatest.funspec.AnyFunSpec
import org.scalatest.matchers.should.Matchers

import java.nio.charset.StandardCharsets
import java.nio.file.Files

object TestInitializer

class PlainInitializer

private val TestInitializerName = "org.beangle.commons.aot.TestInitializer"

enum TestBodyEnum(val label: String) {
  case Plain extends TestBodyEnum("plain")
  case WithBody extends TestBodyEnum("body")
}

class AotHintsTest extends AnyFunSpec, Matchers {

  class AotParent
  trait AotTrait
  class AotChild extends AotParent with AotTrait

  private def reflectEntries(hints: AotHints): Vector[JsonObject] = {
    val dir = Files.createTempDirectory("aot-hints")
    AotHintGenerator.writeReachabilityMetadata(dir, hints)
    val json = Files.readString(dir.resolve("reachability-metadata.json"), StandardCharsets.UTF_8)
    val root = Json.parseObject(json)
    val reflection = root.get("reflection").get.asInstanceOf[JsonArray]
    reflection.toVector.map(_.asInstanceOf[JsonObject])
  }

  describe("AotPolicy") {
    it("default is public methods + public constructors only") {
      AotPolicy.default.categories shouldBe Set(PublicMethods, PublicConstructors)
      AotPolicy.default.recursive shouldBe false
      AotPolicy.default.unsafeAllocated shouldBe false
    }

    it("bean adds declared fields + declared methods + recursion") {
      AotPolicy.bean.categories shouldBe Set(PublicMethods, PublicConstructors, DeclaredFields, DeclaredMethods)
      AotPolicy.bean.recursive shouldBe true
      AotPolicy.bean.unsafeAllocated shouldBe false
    }

    it("full registers all public + declared members with recursion") {
      AotPolicy.full.categories shouldBe Set(
        PublicMethods, DeclaredMethods,
        PublicConstructors, DeclaredConstructors,
        PublicFields, DeclaredFields)
      AotPolicy.full.recursive shouldBe true
      AotPolicy.full.unsafeAllocated shouldBe false
    }

    it("enum adds public fields to bean policy") {
      AotPolicy.enumPolicy.categories shouldBe AotPolicy.bean.categories + PublicFields
      AotPolicy.enumPolicy.recursive shouldBe true
    }

    it("array is unsafeAllocated only") {
      AotPolicy.array.categories shouldBe empty
      AotPolicy.array.unsafeAllocated shouldBe true
    }

    it("merge unions categories and flags") {
      val a = AotPolicy(Set(PublicMethods, PublicConstructors))
      val b = AotPolicy(Set(DeclaredMethods, DeclaredFields), recursive = true, unsafeAllocated = true)
      a.merge(b) shouldBe AotPolicy(
        Set(PublicMethods, PublicConstructors, DeclaredMethods, DeclaredFields),
        recursive = true, unsafeAllocated = true)
    }

    it("merge keeps jniAccessible sticky") {
      val a = AotPolicy(Set(PublicMethods), jniAccessible = true)
      val b = AotPolicy(Set(DeclaredFields))
      a.merge(b).jniAccessible shouldBe true
      b.merge(a).jniAccessible shouldBe true
    }
  }

  describe("AotHints.registerType") {
    it("default policy: no fields, no recursion, public members invocable") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild])
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain only classOf[AotChild].getName
      val entry = entries.head
      entry("allPublicMethods") shouldBe true
      entry("allPublicConstructors") shouldBe true
      entry.get("allDeclaredMethods") shouldBe None
      entry.get("allDeclaredConstructors") shouldBe None
      entry.get("allDeclaredFields") shouldBe None
      entry.get("allPublicFields") shouldBe None
    }

    it("writes pretty-printed json with two-space indent") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild])
      val dir = Files.createTempDirectory("aot-hints")
      AotHintGenerator.writeReachabilityMetadata(dir, hints)
      val raw = Files.readString(dir.resolve("reachability-metadata.json"), StandardCharsets.UTF_8)
      raw should include ("\"type\": \"" + classOf[AotChild].getName)
      raw should include ("\"allPublicMethods\": true")
      raw should startWith ("{\n  \"reflection\":")
    }

    it("bean policy: declared fields + declared methods, recursive hierarchy") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild], AotPolicy.bean)
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain allOf (
        classOf[AotChild].getName, classOf[AotParent].getName, classOf[AotTrait].getName)
      entries foreach { entry =>
        entry("allPublicMethods") shouldBe true
        entry("allPublicConstructors") shouldBe true
        entry("allDeclaredFields") shouldBe true
        entry("allDeclaredMethods") shouldBe true
      }
    }

    it("custom policy: declared members, fields, recursion expands hierarchy") {
      val hints = new AotHints
      val policy = AotPolicy(Set(DeclaredMethods, DeclaredConstructors, DeclaredFields), recursive = true)
      hints.registerType(classOf[AotChild], policy)
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain allOf (
        classOf[AotChild].getName, classOf[AotParent].getName, classOf[AotTrait].getName)
      entries foreach { e =>
        e("allDeclaredMethods") shouldBe true
        e("allDeclaredConstructors") shouldBe true
        e("allDeclaredFields") shouldBe true
      }
    }

    it("never emits legacy queryAll* flags (GraalVM 25 schema has no query-only registration)") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild], AotPolicy.bean)
      hints.registerType(classOf[AotParent], AotPolicy.full)
      val dir = Files.createTempDirectory("aot-hints")
      AotHintGenerator.writeReachabilityMetadata(dir, hints)
      val raw = Files.readString(dir.resolve("reachability-metadata.json"), StandardCharsets.UTF_8)
      raw.contains("queryAll") shouldBe false
      raw should include ("\"allDeclaredMethods\": true")
    }

    it("unsafeAllocated is emitted when requested") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild], AotPolicy(Set(PublicMethods), unsafeAllocated = true))
      val entry = reflectEntries(hints).head
      entry("unsafeAllocated") shouldBe true
    }

    it("registering the same class twice merges policies") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild])
      hints.registerType(classOf[AotChild], AotPolicy(Set(DeclaredFields)))
      val entry = reflectEntries(hints).head
      entry("allPublicMethods") shouldBe true
      entry("allDeclaredFields") shouldBe true
    }

    it("registerType ignores enum specifics; use registerEnum for full registration") {
      val hints = new AotHints
      hints.registerType(classOf[TestEnum])
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain only classOf[TestEnum].getName
      val entry = entries.head
      entry("allPublicMethods") shouldBe true
      entry("allPublicConstructors") shouldBe true
      entry.get("allPublicFields") shouldBe None
    }
  }

  describe("AotHints.registerArrayOf") {
    it("registers array type from simple class name with unsafeAllocated (source form in json)") {
      val hints = new AotHints
      hints.registerArrayOf("java.sql.Statement", getClass.getClassLoader)
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain only "java.sql.Statement[]"
      entries.head("unsafeAllocated") shouldBe true
    }

    it("registers primitive arrays from simple type names") {
      val hints = new AotHints
      hints.registerArrayOf("int", getClass.getClassLoader)
      hints.registerArrayOf("boolean", getClass.getClassLoader)
      reflectEntries(hints).map(e => e("type").toString) should contain only ("int[]", "boolean[]")
    }

    it("passes through descriptors and skips missing classes") {
      val hints = new AotHints
      hints.registerArrayOf("[Ljava.lang.String;", getClass.getClassLoader)
      hints.registerArrayOf("no.such.ArrayClass", getClass.getClassLoader)
      reflectEntries(hints).map(e => e("type").toString) should contain only "java.lang.String[]"
    }

    it("normalizes serializable array types to source form") {
      val hints = new AotHints
      hints.registerSerializable(
        classOf[Array[String]], classOf[Array[Int]], classOf[Array[Object]], classOf[Array[Array[Int]]])
      reflectEntries(hints).map(e => e("type").toString) should contain only (
        "java.lang.String[]", "int[]", "java.lang.Object[]", "int[][]")
    }
  }

  describe("AotHints.registerConstructor") {
    it("emits precise <init> method entries for named JDK types") {
      val hints = new AotHints
      hints.registerConstructor("sun.net.www.protocol.http.Handler")
      hints.registerConstructor("sun.net.www.protocol.https.Handler")
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain only (
        "sun.net.www.protocol.http.Handler", "sun.net.www.protocol.https.Handler")
      entries foreach { e =>
        val methods = e("methods").asInstanceOf[JsonArray].toVector.map(_.asInstanceOf[JsonObject])
        methods.map(m => (m("name").toString, m("parameterTypes").asInstanceOf[JsonArray].isEmpty)) should
          contain (("<init>", true))
      }
    }

    it("merges into the existing entry when the type is also registered by class") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild])
      hints.registerConstructor(classOf[AotChild].getName)
      val entries = reflectEntries(hints)
      entries should have size 1
      val entry = entries.head
      entry("allPublicMethods") shouldBe true
      val methods = entry("methods").asInstanceOf[JsonArray].toVector.map(_.asInstanceOf[JsonObject])
      methods.map(m => (m("name").toString, m("parameterTypes").asInstanceOf[JsonArray].isEmpty)) should
        contain (("<init>", true))
    }

    it("BuiltinAotHints registers JDK URL protocol handlers") {
      val registrar = new BuiltinAotHints
      registrar.registering()
      registrar.aotHints.getConstructors should contain allOf (
        "sun.net.www.protocol.http.Handler", "sun.net.www.protocol.https.Handler")
    }

    it("BuiltinAotHints registers Page implementations for bean-style access") {
      val registrar = new BuiltinAotHints
      registrar.registering()
      val entries = reflectEntries(registrar.aotHints)
      val pages = entries
        .filter(e => e("type").toString.startsWith("org.beangle.commons.collection.page."))
        .map(e => (e("type").toString, e("allPublicMethods")))
        .toMap
      pages should contain allOf (
        "org.beangle.commons.collection.page.SinglePage" -> true,
        "org.beangle.commons.collection.page.PagedSeq" -> true)
    }

    it("BuiltinAotHints registers runtime-visible bean annotations") {
      val registrar = new BuiltinAotHints
      registrar.registering()
      val types = reflectEntries(registrar.aotHints).map(e => e("type").toString).toSet
      types should contain allOf (
        "org.beangle.commons.lang.annotation.description",
        "org.beangle.commons.lang.annotation.property")
    }

    it("BuiltinAotHints registers Scala serialization closure") {
      val registrar = new BuiltinAotHints
      registrar.registering()
      val names = registrar.aotHints.getSerializables.map(_.getName)
      names should contain allOf (
        "scala.Option",
        "scala.Some",
        "scala.None$",
        "scala.collection.immutable.Set",
        "scala.collection.immutable.Set$EmptySet$",
        "scala.collection.immutable.Set$Set1",
        "scala.collection.immutable.Set$Set2",
        "scala.collection.immutable.Set$Set3",
        "scala.collection.immutable.Set$Set4",
        "scala.runtime.ModuleSerializationProxy")
    }

    it("BuiltinAotHints registers @value types for ValueType reflection") {
      val registrar = new BuiltinAotHints
      registrar.registering()
      val entries = reflectEntries(registrar.aotHints)
        .filter(e => e("type").toString.startsWith("org.beangle.commons.lang."))
        .map(e => (e("type").toString, e))
        .toMap
      Seq(
        "org.beangle.commons.lang.math.Decimal5",
        "org.beangle.commons.lang.math.TinyDecimal5",
        "org.beangle.commons.lang.math.Fraction",
        "org.beangle.commons.lang.math.SmallFraction",
        "org.beangle.commons.lang.math.Interval",
        "org.beangle.commons.lang.math.SmallInterval",
        "org.beangle.commons.lang.time.HourMinute",
        "org.beangle.commons.lang.time.WeekState") foreach { name =>
        val entry = entries(name)
        entry("allDeclaredFields") shouldBe true
        entry("allPublicConstructors") shouldBe true
      }
      val serializables = registrar.aotHints.getSerializables.map(_.getName)
      serializables should contain allOf (
        "org.beangle.commons.lang.math.Decimal5",
        "org.beangle.commons.lang.math.TinyDecimal5",
        "org.beangle.commons.lang.math.Fraction",
        "org.beangle.commons.lang.math.SmallFraction",
        "org.beangle.commons.lang.math.Interval",
        "org.beangle.commons.lang.math.SmallInterval",
        "org.beangle.commons.lang.time.HourMinute",
        "org.beangle.commons.lang.time.WeekState")
    }
  }

  describe("AotHints JNI registration") {
    def jniEntry(hints: AotHints, name: String): JsonObject =
      reflectEntries(hints).find(e => e("type").toString == name).get

    it("policy jniAccessible flag marks coarse members as JNI accessible") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild], AotPolicy(Set(DeclaredMethods), jniAccessible = true))
      val entry = reflectEntries(hints).head
      entry("jniAccessible") shouldBe true
      entry("allDeclaredMethods") shouldBe true
      entry.get("methods") shouldBe None
    }

    it("emits precise JNI methods and fields for by-name JDK types") {
      val hints = new AotHints
      hints.registerJniType("sun.font.Font2D")
      hints.registerJniMethod("sun.font.Font2D", "charToGlyphRaw", "int")
      hints.registerJniMethod("sun.font.Font2D", "charToVariationGlyphRaw", "int", "int")
      hints.registerJniMethod("sun.font.Font2D", "getMapper")
      hints.registerJniField("sun.font.GlyphList", "gposx", "len")

      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain only (
        "sun.font.Font2D", "sun.font.GlyphList")

      val font2d = jniEntry(hints, "sun.font.Font2D")
      font2d("jniAccessible") shouldBe true
      val methods = font2d("methods").asInstanceOf[JsonArray].toVector.map(_.asInstanceOf[JsonObject])
      methods.map(m => (m("name").toString,
        m("parameterTypes").asInstanceOf[JsonArray].toVector.map(_.toString))) should contain allOf (
        ("charToGlyphRaw", Vector("int")),
        ("charToVariationGlyphRaw", Vector("int", "int")),
        ("getMapper", Vector.empty[String]))

      val glyphList = jniEntry(hints, "sun.font.GlyphList")
      glyphList("jniAccessible") shouldBe true
      glyphList("fields").asInstanceOf[JsonArray].toVector
        .map(_.asInstanceOf[JsonObject]("name").toString) should contain only ("gposx", "len")
    }

    it("merges JNI members into an existing reflection entry and constructor methods") {
      val hints = new AotHints
      hints.registerType(classOf[AotChild])
      hints.registerConstructor(classOf[AotChild].getName)
      hints.registerJniMethod(classOf[AotChild].getName, "run")
      val entries = reflectEntries(hints)
      entries should have size 1
      val entry = entries.head
      entry("allPublicMethods") shouldBe true
      entry("jniAccessible") shouldBe true
      entry("methods").asInstanceOf[JsonArray].toVector
        .map(_.asInstanceOf[JsonObject]("name").toString) should contain only ("<init>", "run")
    }

    it("addAll merges JNI types, methods and fields") {
      val a = new AotHints
      a.registerJniMethod("sun.font.Font2D", "charToGlyphRaw", "int")
      val b = new AotHints
      b.registerJniField("sun.font.Font2D", "nope")
      b.registerJniType("sun.font.GlyphList")
      a.addAll(b)
      a.getJniTypes should contain allOf ("sun.font.Font2D", "sun.font.GlyphList")
      a.getJniMethods("sun.font.Font2D") should contain (("charToGlyphRaw", List("int")))
      a.getJniFields("sun.font.Font2D") should contain ("nope")
    }

    it("isEmpty accounts for JNI-only hints") {
      val hints = new AotHints
      hints.isEmpty shouldBe true
      hints.registerJniType("sun.font.Font2D")
      hints.isEmpty shouldBe false
    }
  }

  describe("AotHints.registerEnum") {
    it("registers enum, companion and value classes with bean + public fields policy") {
      val hints = new AotHints
      hints.registerEnum(classOf[TestEnum])
      val entries = reflectEntries(hints)
      entries.map(e => e("type").toString) should contain allOf (
        classOf[TestEnum].getName, classOf[TestEnum.type].getName)
      entries foreach { e =>
        e("allPublicFields") shouldBe true
        e("allPublicMethods") shouldBe true
        e("allPublicConstructors") shouldBe true
        e("allDeclaredFields") shouldBe true
        e("allDeclaredMethods") shouldBe true
      }
    }

    it("registers anonymous value classes and serialization entries") {
      val hints = new AotHints
      hints.registerEnum(classOf[TestBodyEnum])
      val dir = Files.createTempDirectory("aot-serializable")
      AotHintGenerator.writeReachabilityMetadata(dir, hints)
      val json = Files.readString(dir.resolve("reachability-metadata.json"), StandardCharsets.UTF_8)
      val root = Json.parseObject(json)
      val reflection = root.get("reflection").get.asInstanceOf[JsonArray]
      reflection.toVector.map(_.asInstanceOf[JsonObject]("type").toString) should contain allOf (
        classOf[TestBodyEnum].getName,
        classOf[TestBodyEnum.type].getName,
        TestBodyEnum.WithBody.getClass.getName)
      val serializableEntries = reflection.toVector.map(_.asInstanceOf[JsonObject]).filter { e =>
        e.get("serializable").exists(_.asInstanceOf[Boolean])
      }
      serializableEntries.map(e => e("type").toString) should contain allOf (
        classOf[TestBodyEnum].getName, TestBodyEnum.WithBody.getClass.getName)
    }

    it("rejects non-Scala3-enum classes") {
      val hints = new AotHints
      an [IllegalArgumentException] should be thrownBy hints.registerEnum(classOf[String])
    }
  }

  describe("resource patterns") {
    it("MetaAotHints registers beanmeta.idx pattern") {
      val registrar = new org.beangle.commons.bean.meta.MetaAotHints
      registrar.registering()
      registrar.aotHints.getPatterns should contain("META-INF/beangle/beanmeta.idx")
    }

    it("LogbackAotHints registers logback.xml pattern") {
      val registrar = new org.beangle.commons.logging.LogbackAotHints
      registrar.registering()
      registrar.aotHints.getPatterns should contain("logback.xml")
    }
  }

  describe("AotHintRegistrar") {
    it("hints use the overridable default policy") {
      val policy = AotPolicy(Set(DeclaredMethods, DeclaredConstructors, DeclaredFields), recursive = true)
      class CustomRegistrar extends AotHintRegistrar {
        override protected def aotPolicy: AotPolicy = policy
        override def registering(): Unit = hints.registerType(classOf[AotChild])
      }
      val registrar = new CustomRegistrar
      registrar.aotHints.policy shouldBe policy
      registrar.registering()
      val entries = reflectEntries(registrar.aotHints)
      entries.map(e => e("type").toString) should contain allOf (
        classOf[AotChild].getName, classOf[AotParent].getName, classOf[AotTrait].getName)
      entries.head("allDeclaredMethods") shouldBe true
    }
  }

  describe("registerClass") {
    it("registers an object initializer with its $ companion") {
      val hints = new AotHints
      val registered = AotHintGenerator.registerClass(TestInitializerName, getClass.getClassLoader, hints)
      registered shouldBe true
      val names = hints.getTypePolicies.keySet.map(_.getName)
      names should contain allOf (TestInitializerName, TestInitializerName + "$")
      hints.getTypePolicies(Class.forName(TestInitializerName)).categories shouldBe Set(PublicConstructors)
      hints.getTypePolicies(Class.forName(TestInitializerName + "$")).categories shouldBe
        Set(DeclaredConstructors, DeclaredFields)
    }

    it("registers a plain class without companion") {
      val hints = new AotHints
      val registered = AotHintGenerator.registerClass(
        classOf[PlainInitializer].getName, getClass.getClassLoader, hints)
      registered shouldBe true
      hints.getTypes.map(_.getName) should contain only classOf[PlainInitializer].getName
      hints.getTypePolicies(classOf[PlainInitializer]).categories shouldBe Set(PublicConstructors)
    }

    it("returns false for a missing class") {
      val hints = new AotHints
      AotHintGenerator.registerClass("org.beangle.commons.aot.NoSuchInitializer",
        getClass.getClassLoader, hints) shouldBe false
      hints.isEmpty shouldBe true
    }
  }
}

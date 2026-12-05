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

package org.beangle.commons.lang.reflect

import org.beangle.commons.collection.Properties
import org.beangle.commons.lang.Primitives
import org.beangle.commons.lang.annotation.noreflect
import org.beangle.commons.lang.reflect.TypeInfo.*
import org.beangle.commons.bean.meta.MetaModels
import org.beangle.commons.lang.testbean.*
import org.scalatest.funspec.AnyFunSpec
import org.scalatest.matchers.should.Matchers

import java.lang.reflect.Modifier
import scala.collection.immutable.ArraySeq

enum NoticeStatus(val title: String) {
  case Draft extends NoticeStatus("草稿")
  case Submited extends NoticeStatus("已提交")
  case Unpassed extends NoticeStatus("审核不通过")
  case Passed extends NoticeStatus("审核通过")
}

class BeanInfosTest extends AnyFunSpec, Matchers {
  BeanInfos.register(MetaModels.of(classOf[Book]))
  BeanInfos.register(MetaModels.of(classOf[BookPrimitiveId]))
  BeanInfos.register(MetaModels.of(classOf[BookStore]))
  BeanInfos.register(MetaModels.of(classOf[Author]))
  BeanInfos.register(MetaModels.of(classOf[BigBookStore]))
  BeanInfos.register(MetaModels.of(classOf[Department]))
  BeanInfos.register(MetaModels.of(classOf[Menu]))

  describe("BeanInfos") {
    it("find real template parameter") {
      assert(BeanInfos.get(classOf[Book]).getPropertyType("id") == Some(classOf[java.lang.Long]))
      assert(BeanInfos.get(classOf[BookPrimitiveId]).getPropertyType("id") == Some(classOf[Long]))
      assert(BeanInfos.get(classOf[BookStore]).getPropertyType("id") == Some(classOf[String]))
      assert(BeanInfos.get(classOf[Author]).getPropertyType("id") == Some(classOf[Integer]))
    }

    it("ignore normal read property") {
      assert(BeanInfos.get(classOf[Book]).getGetter("empty").isDefined)
    }

    it("Can get iterface methods") {
      val method = classOf[NumIdBean[?]].getMethod("name")
      assert(Modifier.isAbstract(method.getModifiers))
      // MetaLoader only discovers JavaBean-style getters (getXxx/isXxx) or field-backed methods;
      // Scala parameterless methods (def persisted, def name) are indistinguishable from
      // empty-parens methods at bytecode level, so they are excluded.
      assert(BeanInfos.get(classOf[NumIdBean[?]]).properties.size == 1)
      assert(BeanInfos.get(classOf[NumIdBean[?]]).properties.contains("id"))
    }

    it("fallback to enum meta for anonymous value class") {
      val valueClass = NoticeStatus.Passed.getClass
      assert(valueClass.getName.contains("$$anon"))
      val bi = BeanInfos.get(valueClass)
      assert(bi.clazz == valueClass)
      assert(bi.properties.contains("title"))
      assert(bi.getGetter("title").get.invoke(NoticeStatus.Passed) == "审核通过")
    }

    it("Have correct virtual getter") {
      val empty = BeanInfos.get(classOf[Book]).properties.get("empty")
      assert(empty.isDefined)
      assert(empty.get.isTransient)
    }

    it("Have correct trait fields (template generic) type") {
      val t = BeanInfos.get(classOf[Department]).properties("parent")
      val typeinfo = t.typeinfo
      assert(typeinfo.isInstanceOf[OptionType])
      assert(typeinfo.asInstanceOf[OptionType].elementType.clazz == classOf[Department])
      assert(typeinfo.asInstanceOf[OptionType].isOptional)
    }
    it("find option inner type") {
      val t = BeanInfos.get(classOf[Author]).properties("age")
      val typeinfo = t.typeinfo
      assert(typeinfo.isOptional)
      assert(typeinfo.asInstanceOf[OptionType].elementType.clazz == classOf[Int])
    }
    it("find escaped key method") {
      val t = BeanInfos.get(classOf[Author]).properties("type")
      assert(t.getter != null)
    }
    it("find list author") {
      val t = BeanInfos.get(classOf[Book]).properties("authors")
      val typeinfo = t.typeinfo
      assert(typeinfo.isInstanceOf[IterableType])
      assert(typeinfo.asInstanceOf[IterableType].elementType.clazz == classOf[Author])
    }
    it("find primitives") {
      val bm = BeanInfos.get(classOf[Book])
      val typeinfo = bm.properties("versions").typeinfo
      assert(typeinfo.isInstanceOf[IterableType])
      assert(typeinfo.asInstanceOf[IterableType].elementType.clazz == classOf[Int])

      val typeinfo2 = bm.properties("versionSales").typeinfo
      assert(typeinfo2.asInstanceOf[IterableType].isMap)
      assert(typeinfo2.asInstanceOf[IterableType].args == ArraySeq(get(classOf[Int]), get(classOf[Integer])))

      val typeinfo3 = bm.properties("versionSales2").typeinfo
      assert(typeinfo3.asInstanceOf[IterableType].isMap)
      assert(typeinfo3.asInstanceOf[IterableType].args == ArraySeq(get(classOf[Int]), get(classOf[Integer])))
    }

    it("find correct get") {
      val t = BeanInfos.get(classOf[Menu])
      assert(t.properties("id").getter != null)
      assert(!t.properties.contains("childrenCount"))
      assert(t.properties.contains("deepSize"))
    }

    it("find correct constructor info") {
      val t = BeanInfos.get(classOf[BigBookStore])
      assert(t.ctors.nonEmpty)
      val ctor = t.ctors.head
      assert(2 == ctor.parameters.size)
      assert(ctor.parameters.head.typeinfo.isInstanceOf[IterableType])
      assert(ctor.parameters.head.typeinfo.asInstanceOf[IterableType].elementType.clazz == classOf[Department])

      assert(ctor.parameters(1).typeinfo.isInstanceOf[IterableType])
      assert(ctor.parameters(1).typeinfo.asInstanceOf[IterableType].args == ArraySeq(get(classOf[String]), get(classOf[Book])))

      val p = t.properties("properties")
      assert(p.clazz == classOf[java.util.Properties])
      assert(p.typeinfo.isIterable)
      assert(p.typeinfo.asInstanceOf[IterableType].isMap)
      assert(p.typeinfo.asInstanceOf[IterableType].args == List(get(classOf[Object]), get(classOf[Object])))

      val prices = t.properties("prices")
      assert(prices.clazz == classOf[Range])
      assert(prices.typeinfo.isInstanceOf[IterableType])
      assert(prices.typeinfo.asInstanceOf[IterableType].elementType.clazz == classOf[Object])

      val p2 = t.properties("properties2")
      assert(p2.clazz == classOf[org.beangle.commons.collection.Properties])
      assert(p2.typeinfo.asInstanceOf[IterableType].isMap)
      assert(p2.typeinfo.asInstanceOf[IterableType].args == List(get(classOf[String]), get(classOf[Object])))

      val p3 = t.properties("tempName")
      assert(p3.isTransient)
    }
    it("get case class method") {
      val t = BeanInfos.register(MetaModels.of(classOf[Loader]))
      assert(t.properties.contains("name"))
      assert(!t.properties("name").isTransient)
    }
    it("get generic method") {
      val t = BeanInfos.register(MetaModels.of(classOf[LongFactory]))
      assert(t.properties.contains("result"))
      assert(!t.properties.contains("typeName"))
      // handle.type() 保留精确签名；reflectAs 对 primitive 返回会恢复成桥接形态（见 PropertyInfo.getterMethod 注）
      assert(t.properties("result").getter.`type`().returnType() == classOf[Long])
    }
    it("get java bean methods") {
      // TestJavaBean has only setName (no getName) — no getter, no property
      val t = BeanInfos.register(MetaModels.of(classOf[TestJavaBean]))
      assert(!t.properties.contains("name"))

      val t2 = BeanInfos.get(classOf[TT])
      assert(!t2.properties("name").isTransient)
    }
    it("it get primary constructor") {
      val a = BeanInfos.get(classOf[CaseT])
      assert(!a.properties.head._2.isTransient)
      assert(BeanInfos.get(classOf[Course]).ctors.size == 2)
      assert(BeanInfos.get(classOf[Room]).ctors.size == 1)
      val t = BeanInfos.get(classOf[Teacher])
      assert(t.ctors.size == 2)
      assert(t.ctors.exists(c => c.parameters.exists(p => p.defaultValue.nonEmpty)))
      t.ctors.foreach { ct =>
        val p = ct.parameters(2)
        p.defaultValue foreach { dv =>
          assert(Primitives.wrap(p.typeinfo.clazz).isAssignableFrom(dv.getClass))
        }
      }
    }
    it("test apply parent beaninfo agaist child object") {
      val a = BeanInfos.register(MetaModels.of(classOf[Teacher]))
      val m = a.getGetter("skills")
      assert(m.nonEmpty)
      assert("teaching,research" == m.get.invoke(new Professor(1L)))
    }

    it("find setter method of primitive property") {
      val setter = BeanInfos.get(classOf[Menu]).getSetterMethod("id")
      assert(setter.isDefined)
      assert(setter.get.getName == "id_$eq")
      assert(setter.get.getParameterTypes.head == classOf[Long])
    }

    it("find setter method of option property") {
      val ageSetter = BeanInfos.get(classOf[Author]).getSetterMethod("age")
      assert(ageSetter.isDefined)
      assert(ageSetter.get.getName == "age_$eq")
      assert(ageSetter.get.getParameterTypes.head == classOf[Option[?]])

      val parentSetter = BeanInfos.get(classOf[Department]).getSetterMethod("parent")
      assert(parentSetter.isDefined)
      assert(parentSetter.get.getParameterTypes.head == classOf[Option[?]])
    }

    it("read-only property has no setter method") {
      assert(BeanInfos.get(classOf[Book]).getSetterMethod("empty").isEmpty)
    }

    it("find returns None for non-reflectable classes without throwing") {
      assert(BeanInfos.find(classOf[String]).isEmpty)
      assert(BeanInfos.find(classOf[scala.collection.immutable.List[?]]).isEmpty)
      assert(BeanInfos.find(classOf[Book]).isDefined)
    }

    it("get throws a clear error for non-reflectable classes") {
      val e = intercept[RuntimeException](BeanInfos.get(classOf[String]))
      assert(e.getMessage.contains("Cannot reflect class"))
    }

    it("complete missing JavaBean getter with Option generic type") {
      val a = BeanInfos.register(MetaModels.of(classOf[T2]))
      assert(a.properties.contains("name"))
      val typeinfo = a.properties("name").typeinfo
      assert(typeinfo.isInstanceOf[OptionType])
      assert(typeinfo.asInstanceOf[OptionType].elementType.clazz == classOf[String])
    }
  }
}

case class CaseT(name: String)

class T2 {
  def getName(): Option[String] = None
}

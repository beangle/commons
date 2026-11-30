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

package org.beangle.commons.codec.binary

import org.scalatest.funspec.AnyFunSpec
import org.scalatest.matchers.should.Matchers

import java.nio.charset.StandardCharsets

class Base32Test extends AnyFunSpec, Matchers {
  describe("Base32") {
    it("encode RFC 4648 vectors without padding") {
      assert(Base32.encode(bytes("")) == "")
      assert(Base32.encode(bytes("f")) == "MY")
      assert(Base32.encode(bytes("fo")) == "MZXQ")
      assert(Base32.encode(bytes("foo")) == "MZXW6")
      assert(Base32.encode(bytes("foob")) == "MZXW6YQ")
      assert(Base32.encode(bytes("fooba")) == "MZXW6YTB")
      assert(Base32.encode(bytes("foobar")) == "MZXW6YTBOI")
    }

    it("encode RFC 4648 vectors with padding") {
      assert(Base32.encode(bytes(""), padded = true) == "")
      assert(Base32.encode(bytes("f"), padded = true) == "MY======")
      assert(Base32.encode(bytes("fo"), padded = true) == "MZXQ====")
      assert(Base32.encode(bytes("foo"), padded = true) == "MZXW6===")
      assert(Base32.encode(bytes("foob"), padded = true) == "MZXW6YQ=")
      assert(Base32.encode(bytes("fooba"), padded = true) == "MZXW6YTB")
      assert(Base32.encode(bytes("foobar"), padded = true) == "MZXW6YTBOI======")
    }

    it("decode padded, lower-case and whitespace-separated input") {
      assert(text(Base32.decode("MY======")) == "f")
      assert(text(Base32.decode("mzxw6===")) == "foo")
      assert(text(Base32.decode(" MZXW 6YTB\n")) == "fooba")
      assert(text(Base32.decode(Base32.encode(bytes("foobar"), padded = true))) == "foobar")
    }

    it("reject invalid characters") {
      an[IllegalArgumentException] should be thrownBy Base32.decode("MZXW6!")
    }
  }

  private def bytes(text: String): Array[Byte] = text.getBytes(StandardCharsets.UTF_8)

  private def text(data: Array[Byte]): String = new String(data, StandardCharsets.UTF_8)
}

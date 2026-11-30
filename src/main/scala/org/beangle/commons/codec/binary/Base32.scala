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

import org.beangle.commons.codec.{Decoder, Encoder}

import java.io.ByteArrayOutputStream

/** RFC 4648 Base32 encode and decode.
 *
 *  Encoding omits padding by default, as required by TOTP secrets and
 *  `otpauth://` URIs. Use [[Base32.encode(data:Array[Byte],padded:Boolean)*]]
 *  when the padded form is needed. Decoding accepts both padded and unpadded
 *  input, mixed case, and whitespace.
 */
object Base32 {

  /** Encodes bytes to unpadded Base32. */
  def encode(data: Array[Byte]): String = Base32Encoder.encode(data)

  /** Encodes bytes to Base32, optionally padded to a multiple of 8 characters. */
  def encode(data: Array[Byte], padded: Boolean): String = Base32Encoder.encode(data, padded)

  /** Decodes Base32, accepting optional padding, mixed case and whitespace. */
  def decode(data: String): Array[Byte] = Base32Decoder.decode(data)
}

/** Base32 encoder (bytes -> string). */
object Base32Encoder extends Encoder[Array[Byte], String] {

  private val Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

  /** Encodes bytes to unpadded Base32. */
  def encode(data: Array[Byte]): String = encode(data, padded = false)

  /** Encodes bytes to Base32 with optional RFC 4648 padding. */
  def encode(data: Array[Byte], padded: Boolean): String = {
    if (null == data || data.isEmpty) return ""
    val out = new java.lang.StringBuilder
    var buffer = 0
    var bits = 0
    data foreach { b =>
      buffer = (buffer << 8) | (b & 0xff)
      bits += 8
      while (bits >= 5) {
        bits -= 5
        out.append(Alphabet.charAt((buffer >> bits) & 0x1f))
      }
    }
    if (bits > 0) {
      out.append(Alphabet.charAt((buffer << (5 - bits)) & 0x1f))
      if (padded) {
        while ((out.length & 7) != 0) out.append('=')
      }
    }
    out.toString
  }
}

/** Base32 decoder (string -> bytes). */
object Base32Decoder extends Decoder[String, Array[Byte]] {

  private val Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

  /** Decodes Base32, accepting optional padding, mixed case and whitespace. */
  def decode(data: String): Array[Byte] = {
    if (null == data || data.isEmpty) return Array.emptyByteArray
    val out = new ByteArrayOutputStream
    var buffer = 0
    var bits = 0
    var i = 0
    while (i < data.length) {
      val ch = data.charAt(i)
      if (ch != '=' && !Character.isWhitespace(ch)) {
        val index = Alphabet.indexOf(Character.toUpperCase(ch))
        if (index < 0) throw new IllegalArgumentException("Invalid Base32 character: " + ch)
        buffer = (buffer << 5) | index
        bits += 5
        if (bits >= 8) {
          bits -= 8
          out.write((buffer >> bits) & 0xff)
        }
      }
      i += 1
    }
    out.toByteArray
  }
}

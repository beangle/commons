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

package org.beangle.commons.file.watch

import org.scalatest.funspec.AnyFunSpec
import org.scalatest.matchers.should.Matchers

import java.nio.file.{Files, Path}
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import scala.collection.mutable

class FileWatcherTest extends AnyFunSpec, Matchers {

  private val waitMillis = 10000L

  describe("FileWatcher") {
    it("watches nested directories and reports create, modify and delete") {
      withTempDir { root =>
        val nested = Files.createDirectories(root.resolve("a/b"))
        val events = new LinkedBlockingQueue[Change]()
        val watcher = FileWatcher.newBuilder().add(root).build((kind, path) => events.add(Change(kind, path)))
        try {
          val file = nested.resolve("test.txt")
          Files.createFile(file)
          awaitEvent(events, "Create", file)

          Files.writeString(file, "changed content")
          awaitEvent(events, "Modify", file)

          Files.delete(file)
          awaitEvent(events, "Delete", file)
        } finally {
          watcher.close()
        }
      }
    }

    it("registers directories created after start") {
      withTempDir { root =>
        val events = new LinkedBlockingQueue[Change]()
        val watcher = FileWatcher.newBuilder().add(root).build((kind, path) => events.add(Change(kind, path)))
        try {
          val dir = Files.createDirectory(root.resolve("newdir"))
          awaitEvent(events, "Create", dir)

          val file = dir.resolve("new.txt")
          Files.createFile(file)
          awaitEvent(events, "Create", file)

          Files.writeString(file, "changed content")
          awaitEvent(events, "Modify", file)
        } finally {
          watcher.close()
        }
      }
    }

    it("filters notifications with ant patterns") {
      withTempDir { root =>
        val events = new LinkedBlockingQueue[Change]()
        val seen = mutable.ArrayBuffer.empty[Change]
        val watcher = FileWatcher.newBuilder().add(root.toString, "*.txt").build((kind, path) => events.add(Change(kind, path)))
        try {
          val ignored = root.resolve("ignored.log")
          val accepted = root.resolve("accepted.txt")
          Files.createFile(ignored)
          Files.createFile(accepted)
          awaitEvent(events, "Create", accepted, seen)

          var next = events.poll(300, TimeUnit.MILLISECONDS)
          while (next != null) {
            seen.addOne(next)
            next = events.poll(50, TimeUnit.MILLISECONDS)
          }
          seen.exists(_.path == ignored) should be(false)
        } finally {
          watcher.close()
        }
      }
    }
  }

  private def awaitEvent(
      events: LinkedBlockingQueue[Change],
      kind: String,
      path: Path,
      seen: mutable.Buffer[Change] = mutable.ArrayBuffer.empty): Change = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis)
    var remaining = deadline - System.nanoTime()
    while (remaining > 0) {
      val event = events.poll(remaining, TimeUnit.NANOSECONDS)
      if (event != null) {
        seen.addOne(event)
        if (event.kind == kind && event.path == path) return event
      }
      remaining = deadline - System.nanoTime()
    }
    fail(s"Timed out waiting for $kind $path")
  }

  private def withTempDir(test: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("file-watcher-test-")
    try test(dir)
    finally deleteRecursively(dir)
  }

  private def deleteRecursively(dir: Path): Unit = {
    if (Files.isDirectory(dir)) {
      val it = Files.list(dir)
      try it.forEach(path => deleteRecursively(path))
      finally it.close()
    }
    Files.deleteIfExists(dir)
  }

  private case class Change(kind: String, path: Path)
}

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

import org.beangle.commons.collection.Collections
import org.beangle.commons.file.watch.FileWatcher.{Observer, WatcherPath}
import org.beangle.commons.regex.AntPathPattern

import java.io.IOException
import java.nio.file.*
import java.nio.file.StandardWatchEventKinds.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet
import java.util.concurrent.atomic.AtomicBoolean
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

/** Watches paths for file changes with optional Ant-style globs.
 *
 * Directories are watched recursively, and directories created after the watcher starts are registered
 * automatically. When the underlying JDK WatchService reports an overflow, watched trees are rescanned
 * and existing entries are reported as Modify; deletions during the overflow may not be detected.
 * On platforms where the JDK WatchService polls, such as macOS, change notification is delayed by the
 * polling interval.
 *
 * Example:
 * {{{
 *   val watcher = FileWatcher.newBuilder().add("D:\\tmp","*.jpg","*.png")
 *     .build((kind: String, path: Path) => println(s"$kind $path"))
 *   try Thread.sleep(1000000) finally watcher.close()
 * }}}
 */
class FileWatcher private (configuredPaths: Iterable[WatcherPath], o: Observer) extends AutoCloseable {
  private val paths = configuredPaths.map(p => WatcherPath(p.path.toAbsolutePath.normalize, p.patterns*)).toList
  private val watchService = FileSystems.getDefault.newWatchService()
  private val keyPaths = Collections.newMap[WatchKey, Path]
  private val pathKeys = Collections.newMap[Path, WatchKey]
  private val closed = new AtomicBoolean(false)

  private val watchThread = {
    paths.foreach(registerRoot)
    Thread.ofPlatform().daemon().name("beangle-file-watcher").start(() => watchLoop())
  }

  /** Stops watching and releases resources. */
  override def close(): Unit = {
    if (closed.compareAndSet(false, true)) {
      try watchService.close()
      finally {
        if (Thread.currentThread() ne watchThread) {
          try watchThread.join(5000)
          catch {
            case _: InterruptedException => Thread.currentThread().interrupt()
          }
        }
      }
    }
  }

  private def watchLoop(): Unit = {
    var running = true
    while (running && !closed.get) {
      try {
        val key = watchService.take()
        var overflow = false
        keyPaths.get(key) match {
          case Some(dir) =>
            key.pollEvents().asScala.foreach { event =>
              val kind = event.kind()
              if (kind == OVERFLOW) {
                overflow = true
              } else {
                val child = dir.resolve(event.context().asInstanceOf[Path])
                if (kind == ENTRY_CREATE) {
                  if (shouldWatch(child) && Files.isDirectory(child)) {
                    registerDirectory(child)
                    fire("Create", child)
                    walkTree(child, path => fire("Create", path))
                  } else {
                    fire("Create", child)
                  }
                } else if (kind == ENTRY_MODIFY) {
                  fire("Modify", child)
                } else if (kind == ENTRY_DELETE) {
                  fire("Delete", child)
                }
              }
            }
          case None =>
            key.pollEvents()
        }
        if (!key.reset()) forgetKey(key)
        if (overflow && !closed.get) rescan()
      } catch {
        case _: ClosedWatchServiceException => running = false
        case _: InterruptedException => running = false
        case NonFatal(_) =>
      }
    }
  }

  private def registerRoot(wp: WatcherPath): Unit = {
    val root = wp.path
    if (Files.isDirectory(root)) {
      walkTree(root, _ => ())
    } else {
      val parent = root.getParent
      if (parent != null && Files.isDirectory(parent)) registerDirectory(parent)
    }
  }

  private def registerDirectory(dir: Path): Unit = {
    if (!pathKeys.get(dir).exists(_.isValid)) {
      try {
        val key = dir.register(watchService, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE)
        pathKeys.put(dir, key)
        keyPaths.put(key, dir)
      } catch {
        case NonFatal(_) =>
      }
    }
  }

  private def walkTree(root: Path, onEntry: Path => Unit): Unit = {
    if (Files.isDirectory(root)) {
      try {
        Files.walkFileTree(
          root,
          EnumSet.of(FileVisitOption.FOLLOW_LINKS),
          Integer.MAX_VALUE,
          new SimpleFileVisitor[Path] {
            override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult = {
              registerDirectory(dir)
              if (dir != root) onEntry(dir)
              FileVisitResult.CONTINUE
            }

            override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult = {
              onEntry(file)
              FileVisitResult.CONTINUE
            }

            override def visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
          }
        )
      } catch {
        case NonFatal(_) =>
      }
    }
  }

  private def rescan(): Unit = {
    keyPaths.clear()
    pathKeys.clear()
    val notified = Collections.newSet[Path]
    paths.foreach { wp =>
      val root = wp.path
      if (Files.isDirectory(root)) {
        walkTree(root, path => if (notified.add(path)) fire("Modify", path))
      } else {
        val parent = root.getParent
        if (parent != null && Files.isDirectory(parent)) registerDirectory(parent)
        if (Files.exists(root) && notified.add(root)) fire("Modify", root)
      }
    }
  }

  private def forgetKey(key: WatchKey): Unit = {
    keyPaths.remove(key).foreach { dir =>
      if (pathKeys.get(dir).exists(_ == key)) pathKeys.remove(dir)
    }
  }

  private def shouldWatch(path: Path): Boolean =
    paths.exists(wp => path == wp.path || path.startsWith(wp.path))

  private def fire(kind: String, path: Path): Unit = {
    if (!closed.get && accepts(path)) {
      try o.onChange(kind, path)
      catch {
        case NonFatal(_) =>
      }
    }
  }

  private def accepts(path: Path): Boolean = {
    val fileName = Option(path.getFileName).map(_.toString)
    paths.exists { wp =>
      path.startsWith(wp.path) &&
      (wp.patterns.isEmpty || fileName.exists(name => wp.patterns.exists(_.matches(name))))
    }
  }
}

/** FileWatcher factory and types. */
object FileWatcher {

  /** Creates a new builder. */
  def newBuilder(): Builder = new Builder

  private def absolute(path: Path): Path = path.toAbsolutePath.normalize

  @FunctionalInterface
  trait Observer {
    /** Callback invoked when a file change is detected.
     *
     * @param kind event kind (e.g. Create, Modify, Delete)
     * @param path affected file path
     */
    def onChange(kind: String, path: Path): Unit
  }

  class Builder {
    private val paths = Collections.newBuffer[WatcherPath]

    /** Adds path with optional Ant patterns. */
    def add(path: Path, patterns: AntPathPattern*): Builder = {
      paths.addOne(WatcherPath(absolute(path), patterns*))
      this
    }

    /** Adds path by string with optional glob patterns. */
    def add(path: String, patterns: String*): Builder = {
      paths.addOne(WatcherPath(absolute(Paths.get(path)), patterns.map(x => new AntPathPattern(x))*))
      this
    }

    /** Builds FileWatcher with observer. */
    def build(o: Observer): FileWatcher = {
      new FileWatcher(paths, o)
    }
  }

  private case class WatcherPath(path: Path, patterns: AntPathPattern*)
}

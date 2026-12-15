package com.openleaf.reader.comic

import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

object CbrArchiveHelper {
    private val imageExts = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp")

    fun isImageEntry(name: String): Boolean {
        val norm = name.replace('\\', '/')
        if (norm.endsWith("/") || norm.startsWith("__MACOSX/") || norm.contains("/__MACOSX/")) return false
        if (norm.substringAfterLast('/').startsWith("._")) return false
        val low = norm.lowercase()
        return imageExts.any { low.endsWith(it) }
    }

    fun listPages(cbrFile: File): List<String> {
        if (isZipSignature(cbrFile)) {
            ZipFile(cbrFile).use { zip ->
                val list = mutableListOf<String>()
                val en = zip.entries()
                while (en.hasMoreElements()) {
                    val entry = en.nextElement()
                    if (!entry.isDirectory && isImageEntry(entry.name)) {
                        list += entry.name
                    }
                }
                return list.sortedWith(::naturalCompare)
            }
        }
        Archive(cbrFile).use { arc ->
            if (arc.isPasswordProtected) error("Password-protected RAR/CBR archives are not supported")
            return arc.fileHeaders
                .asSequence()
                .filter { !it.isDirectory && isImageEntry(it.fileName) }
                .map { it.fileName }
                .sortedWith(::naturalCompare)
                .toList()
        }
    }

    fun readPageBytes(cbrFile: File, pageIndex: Int): ByteArray {
        val pages = listPages(cbrFile)
        val target = pages.getOrNull(pageIndex) ?: error("CBR page $pageIndex out of bounds")
        if (isZipSignature(cbrFile)) {
            ZipFile(cbrFile).use { zip ->
                val entry = zip.getEntry(target) ?: error("CBR entry missing: $target")
                return zip.getInputStream(entry).use { it.readBytes() }
            }
        }
        Archive(cbrFile).use { arc ->
            val header: FileHeader = arc.fileHeaders.firstOrNull { it.fileName == target }
                ?: error("CBR entry missing: $target")
            val out = ByteArrayOutputStream()
            arc.extractFile(header, out)
            return out.toByteArray()
        }
    }

    fun extractCover(cbrFile: File, destFile: File): Boolean = runCatching {
        val pages = listPages(cbrFile)
        if (pages.isEmpty()) return false
        val bytes = readPageBytes(cbrFile, 0)
        if (bytes.isEmpty()) return false
        destFile.parentFile?.mkdirs()
        destFile.writeBytes(bytes)
        true
    }.getOrDefault(false)

    private fun isZipSignature(file: File): Boolean = runCatching {
        file.inputStream().use { ins ->
            val buf = ByteArray(4)
            ins.read(buf) == 4 &&
                buf[0] == 0x50.toByte() &&
                buf[1] == 0x4B.toByte() &&
                buf[2] == 0x03.toByte() &&
                buf[3] == 0x04.toByte()
        }
    }.getOrDefault(false)

    private fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ea = i
                while (ea < a.length && a[ea].isDigit()) ea++
                var eb = j
                while (eb < b.length && b[eb].isDigit()) eb++
                val na = a.substring(i, ea).trimStart('0').ifEmpty { "0" }
                val nb = b.substring(j, eb).trimStart('0').ifEmpty { "0" }
                if (na.length != nb.length) return na.length.compareTo(nb.length)
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ea
                j = eb
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return a.length.compareTo(b.length)
    }
}

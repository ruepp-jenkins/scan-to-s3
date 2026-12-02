package com.ruepp.scantoupload.data.archive

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.Closeable
import java.io.File
import java.io.IOException

/** A password is missing or wrong. */
class ArchivePasswordException : IOException()

data class ArchiveEntry(
    /** Position in the archive, identifies the entry */
    val id: Int,
    /** '/' separated, without leading slash, "." or ".." */
    val path: String,
    val size: Long,
    val isFolder: Boolean,
    val encrypted: Boolean = false
) {
    // __MACOSX holds macOS metadata files which are named *.pdf but are no PDFs
    val isSelectable: Boolean
        get() = !isFolder && path.endsWith(".pdf", ignoreCase = true) &&
            "__MACOSX" !in path.split('/')
}

/**
 * Reads ZIP and 7z files on the device. Entry paths are never used as file system
 * paths, extracted files get generated names.
 */
interface ArchiveReader : Closeable {
    val entries: List<ArchiveEntry>

    /** Writes each of [selected] into [targetDir] and returns the files in the same order. */
    fun extract(selected: List<ArchiveEntry>, password: String, targetDir: File): List<File>

    override fun close() {}

    companion object {
        fun isArchive(name: String): Boolean =
            name.endsWith(".zip", ignoreCase = true) || name.endsWith(".7z", ignoreCase = true)

        /** @throws ArchivePasswordException if the file list of a 7z is encrypted */
        fun open(file: File, name: String, password: String): ArchiveReader =
            if (name.endsWith(".7z", ignoreCase = true)) {
                SevenZReader(file, password)
            } else {
                ZipReader(file)
            }

        internal fun normalizePath(path: String): String =
            path.replace('\\', '/').split('/')
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .joinToString("/")
    }
}

private class ZipReader(file: File) : ArchiveReader {
    private val zip = ZipFile(file)
    private val headers: List<FileHeader> = zip.fileHeaders

    override val entries = headers.mapIndexed { index, header ->
        ArchiveEntry(
            id = index,
            path = ArchiveReader.normalizePath(header.fileName),
            size = header.uncompressedSize,
            isFolder = header.isDirectory,
            encrypted = header.isEncrypted
        )
    }

    override fun extract(selected: List<ArchiveEntry>, password: String, targetDir: File): List<File> {
        if (password.isNotEmpty()) zip.setPassword(password.toCharArray())
        return selected.map { entry ->
            if (entry.encrypted && password.isEmpty()) throw ArchivePasswordException()
            val target = File(targetDir, "${entry.id}.pdf")
            try {
                zip.getInputStream(headers[entry.id]).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            } catch (e: IOException) {
                // A wrong ZipCrypto password can also show up as corrupt data
                if (entry.encrypted) throw ArchivePasswordException()
                throw e
            }
            target
        }
    }

    override fun close() = zip.close()
}

private class SevenZReader(private val file: File, private val openPassword: String) : ArchiveReader {

    override val entries: List<ArchiveEntry> = withArchive(openPassword) { archive ->
        archive.entries.mapIndexed { index, entry ->
            ArchiveEntry(
                id = index,
                path = ArchiveReader.normalizePath(entry.name.orEmpty()),
                size = entry.size,
                isFolder = entry.isDirectory
            )
        }
    }

    override fun extract(selected: List<ArchiveEntry>, password: String, targetDir: File): List<File> {
        val effectivePassword = password.ifEmpty { openPassword }
        val targets = selected.associate { it.id to File(targetDir, "${it.id}.pdf") }

        withArchive(effectivePassword) { archive ->
            val buffer = ByteArray(64 * 1024)
            var index = 0
            var remaining = targets.size
            while (remaining > 0) {
                val entry = archive.nextEntry ?: break
                val target = targets[index++] ?: continue
                target.outputStream().use { output ->
                    if (entry.hasStream()) {
                        while (true) {
                            val read = archive.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                remaining--
            }
        }
        return selected.map { targets.getValue(it.id) }
    }

    private fun <T> withArchive(password: String, block: (SevenZFile) -> T): T {
        try {
            val builder = SevenZFile.builder().setFile(file)
            if (password.isNotEmpty()) builder.setPassword(password.toCharArray())
            return builder.get().use(block)
        } catch (_: PasswordRequiredException) {
            throw ArchivePasswordException()
        } catch (e: IOException) {
            // 7z cannot tell a wrong password from corrupt data
            if (password.isNotEmpty()) throw ArchivePasswordException()
            throw e
        }
    }
}

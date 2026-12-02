package com.ruepp.scantoupload.data.archive

/** Folder tree of an archive. */
class ArchiveFolder(val name: String, val path: String) {
    val folders = LinkedHashMap<String, ArchiveFolder>()
    val files = mutableListOf<ArchiveEntry>()

    /** Ids of all selectable files in this folder and below */
    val selectableIds: Set<Int> by lazy {
        buildSet {
            folders.values.forEach { addAll(it.selectableIds) }
            files.filter { it.isSelectable }.forEach { add(it.id) }
        }
    }

    companion object {
        fun build(entries: List<ArchiveEntry>): ArchiveFolder {
            val root = ArchiveFolder("", "")
            for (entry in entries) {
                if (entry.path.isEmpty()) continue
                var parts = entry.path.split('/')
                if (!entry.isFolder) parts = parts.dropLast(1)
                var folder = root
                for (part in parts) {
                    val parent = folder
                    folder = parent.folders.getOrPut(part) {
                        ArchiveFolder(part, "${parent.path}/$part")
                    }
                }
                if (!entry.isFolder) folder.files.add(entry)
            }
            return root
        }
    }
}

sealed interface ArchiveRow {
    val depth: Int

    data class Folder(val folder: ArchiveFolder, override val depth: Int, val expanded: Boolean) : ArchiveRow
    data class File(val entry: ArchiveEntry, override val depth: Int) : ArchiveRow
}

/** The rows to display, leaving out the content of collapsed folders */
fun ArchiveFolder.visibleRows(collapsed: Set<String>, depth: Int = 0): List<ArchiveRow> =
    folders.values.flatMap { child ->
        val expanded = child.path !in collapsed
        listOf(ArchiveRow.Folder(child, depth, expanded)) +
            if (expanded) child.visibleRows(collapsed, depth + 1) else emptyList()
    } + files.map { ArchiveRow.File(it, depth) }

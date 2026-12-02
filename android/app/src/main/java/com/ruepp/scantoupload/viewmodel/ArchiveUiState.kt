package com.ruepp.scantoupload.viewmodel

import com.ruepp.scantoupload.data.archive.ArchiveEntry
import com.ruepp.scantoupload.data.archive.ArchiveFolder

/** State of the dialog which shows the content of an archive */
data class ArchiveUiState(
    val name: String,
    /** null while reading or while the file list needs a password */
    val root: ArchiveFolder? = null,
    /** Selectable entries in archive order */
    val pdfs: List<ArchiveEntry> = emptyList(),
    val uploadNames: Map<Int, String> = emptyMap(),
    val selected: Set<Int> = emptySet(),
    val collapsed: Set<String> = emptySet(),
    val password: String = "",
    val passwordRequired: Boolean = false,
    val busy: Boolean = true,
    val error: String? = null
) {
    val showPassword: Boolean
        get() = passwordRequired || pdfs.any { it.encrypted && it.id in selected }
}

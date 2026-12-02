package com.ruepp.scantoupload.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import com.ruepp.scantoupload.data.archive.ArchiveFolder
import com.ruepp.scantoupload.data.archive.ArchiveNames
import com.ruepp.scantoupload.data.archive.ArchivePasswordException
import com.ruepp.scantoupload.data.archive.ArchiveReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * Shows one archive after the other and extracts the selected PDFs into the cache.
 * The public functions are called from the main thread.
 */
class ArchiveController(
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val onExtracted: (List<FileItem>, ContentResolver) -> Unit
) {
    private class Source(val uri: Uri, val name: String, val resolver: ContentResolver) {
        var copy: File? = null
        var reader: ArchiveReader? = null
    }

    private val _state = MutableStateFlow<ArchiveUiState?>(null)
    val state: StateFlow<ArchiveUiState?> = _state.asStateFlow()

    private val queue = ArrayDeque<Source>()
    private var current: Source? = null
    private var job: Job? = null

    private val workDir = File(cacheDir, "archives")

    init {
        // Left over from an earlier session
        workDir.deleteRecursively()
    }

    fun add(uri: Uri, name: String, resolver: ContentResolver) {
        queue.addLast(Source(uri, name, resolver))
        if (current == null) openNext()
    }

    private fun openNext() {
        current = queue.removeFirstOrNull()
        val source = current
        _state.value = source?.let { ArchiveUiState(name = it.name) }
        if (source != null) load(source)
    }

    private fun load(source: Source) {
        _state.update { it?.copy(busy = true, error = null) }
        val password = _state.value?.password.orEmpty()

        job = scope.launch(Dispatchers.IO) {
            try {
                val copy = source.copy ?: copyToCache(source).also { source.copy = it }
                val reader = ArchiveReader.open(copy, source.name, password)
                currentCoroutineContext().ensureActive()
                source.reader = reader

                val pdfs = reader.entries.filter { it.isSelectable }
                val root = ArchiveFolder.build(reader.entries)
                val names = ArchiveNames.uploadNames(pdfs.map { it.path })
                _state.update {
                    it?.copy(
                        root = root,
                        pdfs = pdfs,
                        uploadNames = pdfs.map { entry -> entry.id }.zip(names).toMap(),
                        selected = root.selectableIds,
                        passwordRequired = false,
                        busy = false
                    )
                }
            } catch (_: ArchivePasswordException) {
                currentCoroutineContext().ensureActive()
                _state.update {
                    it?.copy(
                        passwordRequired = true,
                        busy = false,
                        error = if (password.isEmpty()) null else "Wrong password"
                    )
                }
            } catch (e: Throwable) {
                fail("Could not read the archive", e)
            }
        }
    }

    private suspend fun copyToCache(source: Source): File {
        val dir = File(workDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(dir, "source")
        val input = source.resolver.openInputStream(source.uri) ?: error("Cannot read file")
        input.use { stream -> copy.outputStream().use { stream.copyTo(it) } }
        currentCoroutineContext().ensureActive()
        return copy
    }

    fun setPassword(password: String) {
        _state.update { it?.copy(password = password, error = null) }
    }

    fun setSelected(ids: Set<Int>, selected: Boolean) {
        _state.update {
            it?.copy(selected = if (selected) it.selected + ids else it.selected - ids)
        }
    }

    fun toggleFolder(path: String) {
        _state.update {
            it?.copy(
                collapsed = if (path in it.collapsed) it.collapsed - path else it.collapsed + path
            )
        }
    }

    /** "Open" while the file list is locked, otherwise "Upload" */
    fun confirm() {
        val state = _state.value ?: return
        val source = current ?: return
        if (state.busy) return
        val reader = source.reader
        if (reader == null) {
            if (state.passwordRequired) load(source)
            return
        }

        val selected = state.pdfs.filter { it.id in state.selected }
        if (selected.isEmpty()) return
        _state.update { it?.copy(busy = true, error = null) }

        job = scope.launch(Dispatchers.IO) {
            // Next to the copy of the archive, but kept until the upload is done
            val target = File(workDir, UUID.randomUUID().toString()).apply { mkdirs() }
            try {
                val files = reader.extract(selected, state.password, target)
                currentCoroutineContext().ensureActive()
                val items = files.mapIndexed { i, file ->
                    FileItem(
                        uri = Uri.fromFile(file),
                        name = state.uploadNames.getValue(selected[i].id),
                        size = file.length()
                    )
                }
                finish()
                onExtracted(items, source.resolver)
            } catch (_: ArchivePasswordException) {
                target.deleteRecursively()
                _state.update {
                    it?.copy(
                        passwordRequired = true,
                        busy = false,
                        error = if (state.password.isEmpty()) "Please enter the password" else "Wrong password"
                    )
                }
            } catch (e: Throwable) {
                target.deleteRecursively()
                fail("Could not extract the archive", e)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        finish()
    }

    // Throwable: large 7z dictionaries can exceed the memory of the app
    private suspend fun fail(message: String, e: Throwable) {
        currentCoroutineContext().ensureActive()
        Log.e("ArchiveController", message, e)
        val reason = if (e is OutOfMemoryError) "Not enough memory" else e.message
        _state.update { it?.copy(busy = false, error = "$message: $reason") }
    }

    private fun finish() {
        current?.let {
            runCatching { it.reader?.close() }
            it.copy?.parentFile?.deleteRecursively()
        }
        openNext()
    }

    /** Deletes an extracted file which is no longer in the upload list */
    fun delete(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_FILE) return
        val file = uri.path?.let(::File) ?: return
        if (file.canonicalPath.startsWith(workDir.canonicalPath)) {
            file.delete()
            file.parentFile?.delete() // only succeeds once it is empty
        }
    }
}

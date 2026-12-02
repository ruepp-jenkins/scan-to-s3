package com.ruepp.scantoupload.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ruepp.scantoupload.data.api.ApiClient
import com.ruepp.scantoupload.data.api.ApiException
import com.ruepp.scantoupload.data.archive.ArchiveReader
import com.ruepp.scantoupload.data.preferences.ServerConfig
import com.ruepp.scantoupload.util.ProgressRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class FileUploadStatus {
    PENDING, UPLOADING, SUCCESS, ERROR
}

data class FileItem(
    val uri: Uri,
    val name: String,
    val size: Long,
    val status: FileUploadStatus = FileUploadStatus.PENDING,
    val progress: Int = 0,
    val errorMessage: String? = null
)

data class UploadUiState(
    val files: List<FileItem> = emptyList(),
    val isUploading: Boolean = false,
    val tokenInvalid: Boolean = false,
    val notice: String? = null
)

class UploadViewModel(
    private val serverConfig: ServerConfig,
    cacheDir: File
) : ViewModel() {

    private val _uiState = MutableStateFlow(UploadUiState())
    val uiState: StateFlow<UploadUiState> = _uiState.asStateFlow()

    private val apiClient = ApiClient(serverConfig)

    /** Extracted PDFs of archives are added and uploaded right away */
    val archives = ArchiveController(viewModelScope, cacheDir) { items, contentResolver ->
        _uiState.update { it.copy(files = it.files + items) }
        uploadAll(contentResolver)
    }

    private var sharedHandled = false

    /** PDFs shared by another app are uploaded right away, archives show their content first */
    fun addShared(uris: List<Uri>, contentResolver: ContentResolver) {
        // The screen is composed again after e.g. a rotation
        if (sharedHandled || uris.isEmpty()) return
        sharedHandled = true
        addFiles(uris, contentResolver)
        uploadAll(contentResolver)
    }

    fun addFiles(uris: List<Uri>, contentResolver: ContentResolver) {
        var ignored = false
        val newFiles = uris.mapNotNull { uri ->
            val name = getFileName(uri, contentResolver) ?: "document.pdf"
            val isPdf = name.endsWith(".pdf", ignoreCase = true) ||
                contentResolver.getType(uri) == "application/pdf"
            if (!isPdf) {
                if (ArchiveReader.isArchive(name)) {
                    archives.add(uri, name, contentResolver)
                } else {
                    ignored = true
                }
                return@mapNotNull null
            }

            val existing = _uiState.value.files.any { it.uri == uri }
            if (existing) return@mapNotNull null

            val size = getFileSize(uri, contentResolver)
            FileItem(uri = uri, name = name, size = size)
        }
        _uiState.update {
            it.copy(
                files = it.files + newFiles,
                notice = if (ignored) "Only PDF, ZIP and 7z files are supported" else null
            )
        }
    }

    fun removeFile(uri: Uri) {
        _uiState.update { it.copy(files = it.files.filter { f -> f.uri != uri }) }
        archives.delete(uri)
    }

    fun clearCompleted() {
        val completed = _uiState.value.files.filter { it.status == FileUploadStatus.SUCCESS }
        _uiState.update { it.copy(files = it.files - completed.toSet()) }
        completed.forEach { archives.delete(it.uri) }
    }

    fun uploadAll(contentResolver: ContentResolver) {
        if (_uiState.value.isUploading) return

        _uiState.update { it.copy(isUploading = true) }

        viewModelScope.launch(Dispatchers.IO) {
            // Looked up one by one, files can be added while uploading
            val attempted = mutableSetOf<Uri>()

            while (true) {
                val file = _uiState.value.files.firstOrNull {
                    it.status != FileUploadStatus.SUCCESS && it.uri !in attempted
                } ?: break
                attempted.add(file.uri)

                updateFileStatus(file.uri, FileUploadStatus.UPLOADING, 0)

                val result = uploadSingleFile(file, contentResolver)

                result.fold(
                    onSuccess = {
                        updateFileStatus(file.uri, FileUploadStatus.SUCCESS, 100)
                    },
                    onFailure = { error ->
                        if (error is ApiException && error.isUnauthorized) {
                            updateFileStatus(file.uri, FileUploadStatus.ERROR, 0, "Invalid app token")
                            _uiState.update {
                                it.copy(isUploading = false, tokenInvalid = true)
                            }
                            return@launch
                        }
                        updateFileStatus(
                            file.uri,
                            FileUploadStatus.ERROR,
                            0,
                            error.message ?: "Upload failed"
                        )
                    }
                )
            }

            _uiState.update { it.copy(isUploading = false) }
        }
    }

    fun disconnect() {
        serverConfig.clear()
    }

    private fun uploadSingleFile(
        file: FileItem,
        contentResolver: ContentResolver
    ): Result<Unit> {
        val presignedResult = apiClient.getPresignedUrl(file.name)
        val presigned = presignedResult.getOrElse { return Result.failure(it) }

        val inputStream = contentResolver.openInputStream(file.uri)
            ?: return Result.failure(Exception("Cannot read file"))

        return try {
            val requestBody = ProgressRequestBody(
                inputStream = inputStream,
                contentLength = file.size,
                onProgress = { progress ->
                    updateFileStatus(file.uri, FileUploadStatus.UPLOADING, progress)
                }
            )
            apiClient.uploadToS3(presigned.uploadUrl, presigned.headers, requestBody)
        } catch (e: Exception) {
            runCatching { inputStream.close() }
            Result.failure(e)
        }
    }

    private fun updateFileStatus(
        uri: Uri,
        status: FileUploadStatus,
        progress: Int,
        error: String? = null
    ) {
        _uiState.update { state ->
            state.copy(
                files = state.files.map { file ->
                    if (file.uri == uri) {
                        file.copy(status = status, progress = progress, errorMessage = error)
                    } else {
                        file
                    }
                }
            )
        }
    }

    private fun getFileName(uri: Uri, contentResolver: ContentResolver): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                return cursor.getString(nameIndex)
            }
        }
        return uri.lastPathSegment
    }

    private fun getFileSize(uri: Uri, contentResolver: ContentResolver): Long {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIndex >= 0 && cursor.moveToFirst()) {
                return cursor.getLong(sizeIndex)
            }
        }
        return -1L
    }
}

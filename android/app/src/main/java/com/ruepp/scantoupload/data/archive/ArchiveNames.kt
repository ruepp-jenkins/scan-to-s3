package com.ruepp.scantoupload.data.archive

/**
 * Upload names for the PDFs of one archive. The bucket is flat, so equal names
 * would overwrite each other. Same rules as frontend/js/archive/names.js.
 */
object ArchiveNames {

    private const val MAX_LENGTH = 255

    // Must match sanitizeFilename() in backend/src/services/s3.js
    fun bucketKey(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._-]"), "_").replace(Regex("_{2,}"), "_").take(MAX_LENGTH)

    private fun withSuffix(name: String, suffix: String): String {
        val extension = name.takeLast(4)
        return name.dropLast(4).take(MAX_LENGTH - extension.length - suffix.length) + suffix + extension
    }

    /** @return upload name per path of [paths] ('/' separated), same order */
    fun uploadNames(paths: List<String>): List<String> {
        fun baseName(path: String) = path.substringAfterLast('/')
        val count = paths.groupingBy { bucketKey(baseName(it)) }.eachCount()
        fun isDuplicate(path: String) = count.getValue(bucketKey(baseName(path))) > 1

        val used = mutableSetOf<String>()
        val names = MutableList(paths.size) { "" }
        fun assign(index: Int, wanted: String) {
            var name = withSuffix(wanted, "")
            var n = 2
            while (bucketKey(name) in used) name = withSuffix(wanted, "-${n++}")
            used.add(bucketKey(name))
            names[index] = name
        }

        // Unique names first, so that they stay unchanged
        paths.forEachIndexed { i, path -> if (!isDuplicate(path)) assign(i, baseName(path)) }
        paths.forEachIndexed { i, path -> if (isDuplicate(path)) assign(i, path.replace('/', '_')) }
        return names
    }
}

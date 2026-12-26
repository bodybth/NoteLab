package com.bodybth.notelab.core.storage.backup

import java.io.File
import java.io.IOException

/**
 * Pure-Kotlin Zip-Slip path-traversal protection for archive inspection & extraction.
 */
object ZipSecurity {
    /**
     * Validates that [entryName] is a clean relative archive path without traversal segments,
     * backslashes, null bytes, or absolute roots, and resolves strictly inside [destDir].
     */
    @Throws(IOException::class)
    fun resolveSafeEntry(destDir: File, entryName: String): File {
        validateEntryName(entryName)
        val canonicalDest = destDir.canonicalFile
        val target = File(canonicalDest, entryName).canonicalFile
        val destPrefix = canonicalDest.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!target.path.startsWith(destPrefix)) {
            throw IOException("Blocked unsafe zip entry escaping target directory: $entryName")
        }
        return target
    }

    @Throws(IOException::class)
    fun validateEntryName(entryName: String) {
        if (entryName.isBlank()) {
            throw IOException("Empty zip entry name")
        }
        if (entryName.contains('\u0000') || entryName.contains('\\')) {
            throw IOException("Invalid characters in zip entry: $entryName")
        }
        if (entryName.startsWith("/") || entryName.startsWith(":")) {
            throw IOException("Absolute path not allowed in zip entry: $entryName")
        }
        val segments = entryName.split('/')
        for (seg in segments) {
            if (seg == "..") {
                throw IOException("Path traversal ('..') not allowed in zip entry: $entryName")
            }
        }
    }
}

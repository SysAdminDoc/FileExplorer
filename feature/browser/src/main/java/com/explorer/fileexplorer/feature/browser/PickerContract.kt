package com.explorer.fileexplorer.feature.browser

import android.webkit.MimeTypeMap
import com.explorer.fileexplorer.core.model.FileItem
import java.util.Locale

enum class PickerMode {
    NONE,
    PICK_FILE,       // ACTION_GET_CONTENT, ACTION_OPEN_DOCUMENT
    CREATE_FILE,     // ACTION_CREATE_DOCUMENT
    PICK_DIRECTORY,  // ACTION_OPEN_DOCUMENT_TREE
}

data class PickerRequest(
    val mode: PickerMode = PickerMode.NONE,
    val mimeTypes: List<String> = emptyList(),
    val allowMultiple: Boolean = false,
    val initialTitle: String = "untitled",
    val requireLocalStorageRoot: Boolean = false,
) {
    val isPickerActive: Boolean get() = mode != PickerMode.NONE
}

object MimeTypeMatcher {
    fun matches(
        item: FileItem,
        requestedMimeTypes: List<String>,
        extensionLookup: (String) -> String? = ::systemMimeTypeForExtension,
    ): Boolean {
        if (item.isDirectory) return true
        return matchesMimeType(
            fileMimeType = item.mimeType,
            fileExtension = item.extension,
            requestedMimeTypes = requestedMimeTypes,
            extensionLookup = extensionLookup,
        )
    }

    fun matchesMimeType(
        fileMimeType: String,
        fileExtension: String,
        requestedMimeTypes: List<String>,
        extensionLookup: (String) -> String? = ::systemMimeTypeForExtension,
    ): Boolean {
        val normalizedFilters = requestedMimeTypes
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        if (normalizedFilters.isEmpty() || "*/*" in normalizedFilters) return true

        val effectiveMime = resolveEffectiveMimeType(fileMimeType, fileExtension, extensionLookup)
        return normalizedFilters.any { filter ->
            when {
                filter == "*/*" -> true
                filter.endsWith("/*") -> {
                    val prefix = filter.removeSuffix("*")
                    effectiveMime.startsWith(prefix)
                }
                else -> effectiveMime == filter
            }
        }
    }

    private fun resolveEffectiveMimeType(
        fileMimeType: String,
        fileExtension: String,
        extensionLookup: (String) -> String?,
    ): String {
        val normalized = fileMimeType.trim().lowercase(Locale.ROOT)
        if (normalized.isNotEmpty() && normalized != "application/octet-stream") {
            return normalized
        }
        val ext = fileExtension.trim().lowercase(Locale.ROOT)
        if (ext.isNotEmpty()) {
            extensionLookup(ext)?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let {
                return it
            }
        }
        return normalized.ifEmpty { "application/octet-stream" }
    }

    private fun systemMimeTypeForExtension(extension: String): String? =
        runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(extension) }.getOrNull()
}

object PickerFilenamePolicy {
    fun isValidFileName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return false
        if (trimmed.contains('/') || trimmed.contains('\\')) return false
        if (trimmed.any { it.isISOControl() }) return false
        return true
    }
}

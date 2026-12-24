// The SAF picker started as Rohit Singh's (Rohiyaa) pull request #7.
package com.explorer.fileexplorer

import android.content.Intent
import com.explorer.fileexplorer.feature.browser.PickerMode
import com.explorer.fileexplorer.feature.browser.PickerRequest
import com.explorer.fileexplorer.provider.DocumentPathPolicy
import java.io.File

internal object PickerIntentResolver {

    fun resolvePickerMode(intent: Intent?): PickerMode = resolvePickerMode(intent?.action)

    fun resolvePickerMode(action: String?): PickerMode {
        return when (action) {
            Intent.ACTION_GET_CONTENT,
            Intent.ACTION_OPEN_DOCUMENT -> PickerMode.PICK_FILE
            Intent.ACTION_CREATE_DOCUMENT -> PickerMode.CREATE_FILE
            Intent.ACTION_OPEN_DOCUMENT_TREE -> PickerMode.PICK_DIRECTORY
            else -> PickerMode.NONE
        }
    }

    fun resolvePickerRequest(intent: Intent?): PickerRequest {
        if (intent == null) return PickerRequest()
        return resolvePickerRequest(
            action = intent.action,
            type = intent.type,
            extraMimeTypes = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
            allowMultiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false),
            title = intent.getStringExtra(Intent.EXTRA_TITLE),
        )
    }

    fun resolvePickerRequest(
        action: String?,
        type: String?,
        extraMimeTypes: Array<String>? = null,
        allowMultiple: Boolean = false,
        title: String? = null,
    ): PickerRequest {
        val mode = resolvePickerMode(action)
        if (mode == PickerMode.NONE) return PickerRequest()

        val extras = extraMimeTypes
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val mimeTypes = if (extras.isNotEmpty()) {
            extras
        } else {
            listOfNotNull(type?.trim()?.takeIf { it.isNotEmpty() })
        }

        return PickerRequest(
            mode = mode,
            mimeTypes = mimeTypes,
            allowMultiple = mode == PickerMode.PICK_FILE && allowMultiple,
            initialTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "untitled",
            requireLocalStorageRoot = mode == PickerMode.PICK_DIRECTORY,
        )
    }

    fun isWithinDocumentsProviderRoot(candidate: File, externalRoot: File): Boolean {
        val canonicalRoot = runCatching { externalRoot.canonicalFile }.getOrNull() ?: return false
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        return DocumentPathPolicy.isSafePath(canonicalCandidate.toPath(), canonicalRoot.toPath())
    }
}

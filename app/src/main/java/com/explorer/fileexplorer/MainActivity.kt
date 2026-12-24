package com.explorer.fileexplorer

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.explorer.fileexplorer.core.designsystem.FileExplorerTheme
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import com.explorer.fileexplorer.core.designsystem.ThemeMode
import com.explorer.fileexplorer.core.storage.PermissionHelper
import com.explorer.fileexplorer.feature.browser.PickerFilenamePolicy
import com.explorer.fileexplorer.feature.browser.PickerMode
import com.explorer.fileexplorer.feature.browser.PickerRequest
import com.explorer.fileexplorer.feature.settings.SettingsRepository
import com.explorer.fileexplorer.navigation.AppNavigation
import com.explorer.fileexplorer.provider.DocumentIdCodec
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var permissionHelper: PermissionHelper
    @Inject lateinit var settingsRepository: SettingsRepository

    // Tracked at the activity level so onResume can refresh it after the user
    // returns from the system settings page — Compose will recompose any
    // collector when this MutableState changes.
    private val hasPermissionState = mutableStateOf(false)
    private val limitedStorageState = mutableStateOf(false)
    private val pickerRequestState = mutableStateOf(PickerRequest())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasPermissionState.value = permissionHelper.hasFullStorageAccess()
        pickerRequestState.value = PickerIntentResolver.resolvePickerRequest(intent)

        setContent {
            val themeModeFlow = remember(settingsRepository) {
                settingsRepository.settings.map { it.themeMode }
            }
            val themeMode by themeModeFlow
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)

            FileExplorerTheme(themeMode = themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    if (hasPermissionState.value || limitedStorageState.value) {
                        AppNavigation(
                            initialPath = if (limitedStorageState.value) {
                                permissionHelper.scopedStorageRootPath()
                            } else null,
                            pickerRequest = pickerRequestState.value,
                            isLocalStorageRootPath = { path ->
                                isWithinDocumentsRoot(File(path))
                            },
                            onPickFiles = { files ->
                                returnSelectedFiles(files)
                            },
                            onCreateFile = { directoryPath, fileName ->
                                createAndReturnFile(directoryPath, fileName)
                            },
                            onPickDirectory = { directory ->
                                returnSelectedDirectory(directory)
                            },
                            onCancelPicker = {
                                setResult(Activity.RESULT_CANCELED)
                                finish()
                            },
                        )
                    } else {
                        PermissionScreen(
                            onGrantPermission = {
                                startActivity(permissionHelper.getManageStorageIntent())
                            },
                            onContinueWithLimitedAccess = {
                                limitedStorageState.value = true
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pickerRequestState.value = PickerIntentResolver.resolvePickerRequest(intent)
    }

    override fun onResume() {
        super.onResume()
        hasPermissionState.value = permissionHelper.hasFullStorageAccess()
    }

    private fun returnSelectedFiles(files: List<File>) {
        if (files.isEmpty()) return
        val allowPersistable = intent?.action == Intent.ACTION_OPEN_DOCUMENT
        val resolved = files.mapNotNull { file ->
            runCatching { file to buildFileResultUri(file, allowPersistable) }.getOrNull()
        }
        if (resolved.isEmpty()) {
            Toast.makeText(this, getString(DesignSystemR.string.picker_return_failed), Toast.LENGTH_SHORT).show()
            return
        }

        val uris = resolved.map { it.second.first }
        val flags = resolved.fold(0) { acc, entry -> acc or entry.second.second }
        val result = Intent().apply {
            if (uris.size == 1) {
                data = uris.first()
            } else {
                clipData = ClipData.newUri(contentResolver, resolved.first().first.name, uris.first()).apply {
                    uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                }
            }
            addFlags(flags)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun createAndReturnFile(directoryPath: String, fileName: String) {
        val trimmedName = fileName.trim()
        if (!directoryPath.startsWith("/") || !PickerFilenamePolicy.isValidFileName(trimmedName)) {
            Toast.makeText(this, getString(DesignSystemR.string.picker_invalid_file_name), Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val directory = File(directoryPath)
                    if (!directory.isDirectory) error("Target folder does not exist")
                    val name = PickerFilenamePolicy.uniqueName(trimmedName) { File(directory, it).exists() }
                    val target = File(directory, name)
                    if (!target.createNewFile()) error("Unable to create file")
                    target
                }
            }
            result.onSuccess { createdFile ->
                if (createdFile.name != trimmedName) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(DesignSystemR.string.picker_saved_as, createdFile.name),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                val (uri, flags) = runCatching {
                    buildFileResultUri(createdFile, allowPersistable = true)
                }.getOrElse { error ->
                    Toast.makeText(
                        this@MainActivity,
                        getString(DesignSystemR.string.picker_create_failed, error.message ?: "URI error"),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@launch
                }
                val response = Intent().apply {
                    data = uri
                    addFlags(flags)
                }
                setResult(Activity.RESULT_OK, response)
                finish()
            }.onFailure { error ->
                Toast.makeText(
                    this@MainActivity,
                    getString(DesignSystemR.string.picker_create_failed, error.message ?: "error"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun returnSelectedDirectory(directory: File) {
        if (!directory.isDirectory || !isWithinDocumentsRoot(directory)) {
            Toast.makeText(this, getString(DesignSystemR.string.picker_local_storage_required), Toast.LENGTH_SHORT).show()
            return
        }
        val uri = runCatching {
            val canonical = directory.canonicalFile
            val docId = DocumentIdCodec.encode(canonical.absolutePath)
            DocumentsContract.buildTreeDocumentUri(documentsAuthority(), docId)
        }.getOrElse {
            Toast.makeText(this, getString(DesignSystemR.string.picker_return_failed), Toast.LENGTH_SHORT).show()
            return
        }

        val result = Intent().apply {
            data = uri
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun buildFileResultUri(file: File, allowPersistable: Boolean): Pair<Uri, Int> {
        if (allowPersistable && isWithinDocumentsRoot(file)) {
            val canonical = file.canonicalFile
            val docId = DocumentIdCodec.encode(canonical.absolutePath)
            val uri = DocumentsContract.buildDocumentUri(documentsAuthority(), docId)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            return uri to flags
        }

        val uri = FileProvider.getUriForFile(
            this,
            fileProviderAuthority(),
            file,
        )
        val flags = if (intent?.action == Intent.ACTION_GET_CONTENT) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        } else {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        }
        return uri to flags
    }

    private fun isWithinDocumentsRoot(file: File): Boolean {
        @Suppress("DEPRECATION")
        val externalRoot = Environment.getExternalStorageDirectory()
        return PickerIntentResolver.isWithinDocumentsProviderRoot(file, externalRoot)
    }

    private fun fileProviderAuthority(): String = "${applicationContext.packageName}.provider"

    private fun documentsAuthority(): String = "${applicationContext.packageName}.documents"
}

@Composable
private fun PermissionScreen(
    onGrantPermission: () -> Unit,
    onContinueWithLimitedAccess: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Storage,
            contentDescription = null,
            modifier = Modifier.size(80.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(DesignSystemR.string.storage_access_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(DesignSystemR.string.storage_access_message),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onGrantPermission,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(DesignSystemR.string.grant_storage_access))
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onContinueWithLimitedAccess,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(DesignSystemR.string.continue_limited_storage))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(DesignSystemR.string.storage_access_limited_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(DesignSystemR.string.storage_access_settings),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

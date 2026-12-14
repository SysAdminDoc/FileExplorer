package com.explorer.fileexplorer.feature.browser

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.widget.Toast
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.explorer.fileexplorer.core.data.ArchiveFormat
import com.explorer.fileexplorer.core.data.SecureDeleteCapability
import com.explorer.fileexplorer.core.database.TagEntity
import com.explorer.fileexplorer.core.database.RecentLocationEntity
import com.explorer.fileexplorer.core.database.SavedSearchEntity
import com.explorer.fileexplorer.core.designsystem.AccentOrange
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import com.explorer.fileexplorer.core.model.*
import com.explorer.fileexplorer.core.storage.RootState
import com.explorer.fileexplorer.core.ui.BreadcrumbBar
import com.explorer.fileexplorer.core.ui.FileGridItem
import com.explorer.fileexplorer.core.ui.FileListItem
import com.explorer.fileexplorer.feature.security.SecurityEntryPoint
import com.google.android.gms.cast.framework.CastButtonFactory
import androidx.mediarouter.app.MediaRouteButton
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel = hiltViewModel(),
    initialPath: String? = null,
    pickerRequest: PickerRequest = PickerRequest(),
    isLocalStorageRootPath: (String) -> Boolean = { true },
    onPickFiles: (List<File>) -> Unit = {},
    onCreateFile: (String, String) -> Unit = { _, _ -> },
    onPickDirectory: (File) -> Unit = {},
    onCancelPicker: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenSavedSearch: (SavedSearchEntity) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenNetwork: () -> Unit = {},
    onOpenShizuku: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    onOpenCloud: () -> Unit = {},
    onOpenCollections: () -> Unit = {},
    onOpenTags: () -> Unit = {},
    onOpenSecurity: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onOpenRootModules: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenAnalyzer: () -> Unit = {},
    onOpenTransfers: () -> Unit = {},
    onOpenEditor: (String) -> Unit = {},
    onOpenHexEditor: (String) -> Unit = {},
    onOpenPreview: (String) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val securityEntryPoint = remember(context) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            SecurityEntryPoint::class.java,
        )
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSortMenu by remember { mutableStateOf(false) }
    var createFileName by remember(pickerRequest.initialTitle) { mutableStateOf(pickerRequest.initialTitle) }
    var pendingOverwriteTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun isItemEnabledInPicker(item: FileItem): Boolean = when (pickerRequest.mode) {
        PickerMode.NONE -> true
        PickerMode.PICK_FILE -> {
            item.isDirectory ||
                (item.path.startsWith("/") && MimeTypeMatcher.matches(item, pickerRequest.mimeTypes))
        }
        PickerMode.CREATE_FILE -> item.isDirectory || item.path.startsWith("/")
        PickerMode.PICK_DIRECTORY -> item.isDirectory
    }

    fun handleItemClick(item: FileItem) {
        if (!pickerRequest.isPickerActive) {
            viewModel.onItemClick(item)
            return
        }
        if (item.isDirectory) {
            viewModel.navigateTo(item.path)
            return
        }
        when (pickerRequest.mode) {
            PickerMode.NONE -> viewModel.onItemClick(item)
            PickerMode.PICK_FILE -> {
                if (!item.path.startsWith("/")) {
                    Toast.makeText(context, context.getString(DesignSystemR.string.picker_local_files_only), Toast.LENGTH_SHORT).show()
                    return
                }
                if (!MimeTypeMatcher.matches(item, pickerRequest.mimeTypes)) {
                    Toast.makeText(context, context.getString(DesignSystemR.string.picker_type_mismatch), Toast.LENGTH_SHORT).show()
                    return
                }
                if (pickerRequest.allowMultiple) {
                    viewModel.toggleSelection(item.path)
                } else {
                    onPickFiles(listOf(File(item.path)))
                }
            }
            PickerMode.CREATE_FILE -> {
                if (item.path.startsWith("/")) {
                    createFileName = item.name
                }
            }
            PickerMode.PICK_DIRECTORY -> Unit
        }
    }

    fun handleItemLongClick(item: FileItem) {
        if (!pickerRequest.isPickerActive) {
            viewModel.onItemLongClick(item)
            return
        }
        if (pickerRequest.mode == PickerMode.PICK_FILE &&
            pickerRequest.allowMultiple &&
            !item.isDirectory &&
            item.path.startsWith("/") &&
            MimeTypeMatcher.matches(item, pickerRequest.mimeTypes)
        ) {
            viewModel.toggleSelection(item.path)
        }
    }
    val usbTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let(viewModel::addUsbTree)
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                viewModel.refreshUsbStorage()
            }
        }
        val filter = IntentFilter().apply {
            addAction("android.hardware.usb.action.USB_DEVICE_ATTACHED")
            addAction("android.hardware.usb.action.USB_DEVICE_DETACHED")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(initialPath) {
        initialPath?.takeIf { it.isNotBlank() }?.let(viewModel::navigateTo)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is BrowserEvent.Toast -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                is BrowserEvent.OpenFile -> {
                    val extension = event.item.extension.lowercase()
                    if (event.item.path.startsWith("/") && extension in setOf("pdf", "docx", "xlsx", "epub")) {
                        onOpenPreview(event.item.path)
                    } else if (event.item.path.startsWith("/") &&
                        (event.item.isText || extension in setOf("kt", "java", "py", "js", "ts", "json", "xml", "html", "css", "sh", "ps1", "md", "txt", "yml", "yaml", "toml", "cfg", "ini", "conf", "log", "csv", "sql", "c", "cpp", "h", "rs", "go", "rb", "php", "swift", "gradle", "properties"))) {
                        onOpenEditor(event.item.path)
                    } else {
                        openFile(context, event.item)
                    }
                }
                is BrowserEvent.ShareFiles -> shareFiles(context, event.items)
                is BrowserEvent.SendNearbyFiles -> sendNearbyFiles(context, event.items)
                is BrowserEvent.RequestDecrypt -> {
                    val activity = context as? FragmentActivity
                    if (activity == null) {
                        Toast.makeText(context, context.getString(DesignSystemR.string.biometrics_unavailable), Toast.LENGTH_SHORT).show()
                    } else {
                        securityEntryPoint.biometricHelper().showBiometricPrompt(
                            activity = activity,
                            title = context.getString(DesignSystemR.string.decrypt_files),
                            subtitle = context.getString(DesignSystemR.string.authenticate_to_decrypt),
                            onSuccess = { viewModel.decryptFiles(event.paths) },
                            onFailure = { reason ->
                                Toast.makeText(context, context.getString(DesignSystemR.string.decryption_cancelled, reason), Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                }
                is BrowserEvent.RequestVaultAdd -> {
                    val activity = context as? FragmentActivity
                    if (activity == null) {
                        Toast.makeText(context, context.getString(DesignSystemR.string.biometrics_unavailable), Toast.LENGTH_SHORT).show()
                    } else {
                        securityEntryPoint.biometricHelper().showBiometricPrompt(
                            activity = activity,
                            title = context.getString(DesignSystemR.string.add_to_vault),
                            subtitle = context.getString(DesignSystemR.string.authenticate_to_protect_selected),
                            onSuccess = { viewModel.addToVault(event.paths) },
                            onFailure = { reason ->
                                Toast.makeText(context, context.getString(DesignSystemR.string.vault_authentication_cancelled, reason), Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                }
            }
        }
    }

    BackHandler(enabled = state.selectionMode || state.insideArchive || state.currentPath != "/") {
        when {
            state.selectionMode -> viewModel.clearSelection()
            else -> viewModel.navigateUp()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            NavigationDrawerContent(
                volumes = state.volumes, usbDevices = state.usbDevices, usbRoots = state.usbRoots,
                bookmarks = state.bookmarks,
                recentLocations = state.recentLocations,
                savedSearches = state.savedSearches,
                rootState = state.rootState, rootEnabled = state.rootEnabled,
                pickerActive = pickerRequest.isPickerActive,
                onNavigate = { path -> viewModel.navigateTo(path); scope.launch { drawerState.close() } },
                onOpenUsbPicker = {
                    scope.launch { drawerState.close() }
                    usbTreePicker.launch(null)
                },
                onOpenCollections = { scope.launch { drawerState.close() }; onOpenCollections() },
                onOpenRecentLocation = { location: RecentLocationEntity ->
                    scope.launch { drawerState.close() }
                    viewModel.navigateTo(location.path)
                },
                onOpenSavedSearch = { savedSearch ->
                    scope.launch { drawerState.close() }
                    onOpenSavedSearch(savedSearch)
                },
                onOpenTags = { scope.launch { drawerState.close() }; onOpenTags() },
                onToggleRoot = { viewModel.toggleRootMode() },
                onOpenSettings = { scope.launch { drawerState.close() }; onOpenSettings() },
                onOpenNetwork = { scope.launch { drawerState.close() }; onOpenNetwork() },
                onOpenShizuku = { scope.launch { drawerState.close() }; onOpenShizuku() },
                onOpenServer = { scope.launch { drawerState.close() }; onOpenServer() },
                onOpenCloud = { scope.launch { drawerState.close() }; onOpenCloud() },
                onOpenSecurity = { scope.launch { drawerState.close() }; onOpenSecurity() },
                onOpenApps = { scope.launch { drawerState.close() }; onOpenApps() },
                onOpenRootModules = { scope.launch { drawerState.close() }; onOpenRootModules() },
                onOpenTrash = { scope.launch { drawerState.close() }; onOpenTrash() },
                onOpenAnalyzer = { scope.launch { drawerState.close() }; onOpenAnalyzer() },
                onOpenTransfers = { scope.launch { drawerState.close() }; onOpenTransfers() })
        },
    ) {
        val effectiveDualPane = state.dualPaneEnabled && !pickerRequest.isPickerActive
        Scaffold(
            topBar = {
                when {
                    pickerRequest.isPickerActive &&
                        pickerRequest.mode == PickerMode.PICK_FILE &&
                        pickerRequest.allowMultiple &&
                        state.selectionMode -> {
                        PickerSelectionTopBar(
                            selectedCount = state.selectedCount,
                            onClear = viewModel::clearSelection,
                            onSelectAll = {
                                viewModel.selectPaths(
                                    state.files
                                        .filter { !it.isDirectory && isItemEnabledInPicker(it) }
                                        .map { it.path }
                                        .toSet(),
                                )
                            },
                            onCancel = onCancelPicker,
                        )
                    }
                    !pickerRequest.isPickerActive && state.selectionMode -> {
                        SelectionTopBar(
                            selectedCount = state.selectedCount,
                            insideArchive = state.insideArchive,
                            onClear = viewModel::clearSelection, onSelectAll = viewModel::selectAll,
                            onCopy = viewModel::copySelected, onCut = viewModel::cutSelected,
                            canCopy = state.capabilityMatrix.isActionEnabled(RepositoryOperation.COPY),
                            canMove = state.capabilityMatrix.isActionEnabled(RepositoryOperation.MOVE),
                            canTrash = state.capabilityMatrix.isActionEnabled(RepositoryFeature.TRASH),
                            canDelete = state.capabilityMatrix.isActionEnabled(RepositoryOperation.DELETE),
                            canCompress = state.capabilityMatrix.isActionEnabled(RepositoryFeature.ARCHIVE_CREATION),
                            canWatchIntegrity = state.capabilityMatrix.isActionEnabled(RepositoryFeature.CHECKSUMS),
                            onDelete = viewModel::deleteSelected,
                            onPermanentDelete = viewModel::permanentlyDeleteSelected,
                            onShare = viewModel::shareSelected,
                            onSendNearby = viewModel::sendNearbySelected,
                            onCast = viewModel::castSelected,
                            onEncrypt = viewModel::encryptSelected,
                            onDecrypt = viewModel::requestDecryptSelected,
                            onAddToVault = viewModel::requestAddToVaultSelected,
                            onCompress = viewModel::showCompressDialog,
                            onWatchIntegrity = viewModel::watchSelectedIntegrity,
                            onTag = viewModel::showTagDialog,
                            onBatchRename = viewModel::showBatchRenameDialog,
                            onRename = { state.files.firstOrNull { it.path in state.selectedItems }?.let { viewModel.showRename(it) } },
                            onProperties = { state.files.firstOrNull { it.path in state.selectedItems }?.let { viewModel.showProperties(it) } },
                            onHexView = {
                                state.files.firstOrNull { it.path in state.selectedItems }
                                    ?.takeIf { !it.isDirectory }
                                    ?.let { onOpenHexEditor(it.path) }
                            })
                    }
                    else -> {
                        BrowserTopBar(
                            title = when (pickerRequest.mode) {
                                PickerMode.NONE -> stringResource(DesignSystemR.string.app_name)
                                PickerMode.PICK_FILE -> stringResource(
                                    if (pickerRequest.allowMultiple) DesignSystemR.string.select_files
                                    else DesignSystemR.string.select_file,
                                )
                                PickerMode.CREATE_FILE -> stringResource(DesignSystemR.string.save_file)
                                PickerMode.PICK_DIRECTORY -> stringResource(DesignSystemR.string.choose_folder)
                            },
                            pickerActive = pickerRequest.isPickerActive,
                            onCancelPicker = onCancelPicker,
                            onMenuClick = { scope.launch { drawerState.open() } },
                            onSearchClick = onOpenSearch, onSortClick = { showSortMenu = true },
                            onViewToggle = viewModel::toggleViewMode, onToggleHidden = viewModel::toggleHidden,
                            onToggleColumn = viewModel::toggleColumn,
                            onNewFolder = viewModel::showNewFolderDialog,
                            canCreateFolder = state.capabilityMatrix.isActionEnabled(RepositoryOperation.CREATE_DIRECTORY),
                            viewMode = state.viewMode, visibleColumns = state.visibleColumns, showHidden = state.showHidden,
                            canPaste = state.canPaste, onPaste = viewModel::paste,
                            rootEnabled = state.rootEnabled, isRootPath = state.isRootPath,
                            insideArchive = state.insideArchive,
                            canExtract = state.capabilityMatrix.isActionEnabled(RepositoryFeature.ARCHIVE_EXTRACTION),
                            dualPaneEnabled = effectiveDualPane,
                            onToggleDualPane = viewModel::toggleDualPane,
                            onExtractAll = { viewModel.extractArchive() })
                    }
                }
            },
            bottomBar = {
                when (pickerRequest.mode) {
                    PickerMode.NONE -> Unit
                    PickerMode.PICK_FILE -> {
                        PickerFileBottomBar(
                            allowMultiple = pickerRequest.allowMultiple,
                            selectedCount = state.selectedCount,
                            onCancel = onCancelPicker,
                            onConfirm = {
                                val files = state.selectedItems.filter { it.startsWith("/") }.map(::File)
                                if (files.isNotEmpty()) onPickFiles(files)
                            },
                        )
                    }
                    PickerMode.CREATE_FILE -> {
                        val canSave = state.currentPath.startsWith("/") &&
                            !state.insideArchive &&
                            PickerFilenamePolicy.isValidFileName(createFileName)
                        PickerCreateFileBottomBar(
                            currentPath = state.currentPath,
                            fileName = createFileName,
                            onFileNameChange = { createFileName = it },
                            canSave = canSave,
                            onCancel = onCancelPicker,
                            onSave = {
                                val trimmedName = createFileName.trim()
                                val target = File(state.currentPath, trimmedName)
                                when {
                                    target.exists() && target.isDirectory -> {
                                        Toast.makeText(
                                            context,
                                            context.getString(DesignSystemR.string.picker_folder_exists_error),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    target.exists() && target.isFile -> {
                                        pendingOverwriteTarget = state.currentPath to trimmedName
                                    }
                                    else -> onCreateFile(state.currentPath, trimmedName)
                                }
                            },
                        )
                    }
                    PickerMode.PICK_DIRECTORY -> {
                        val inLocalDir = state.currentPath.startsWith("/") && !state.insideArchive
                        val isSupportedRoot = !pickerRequest.requireLocalStorageRoot || isLocalStorageRootPath(state.currentPath)
                        PickerDirectoryBottomBar(
                            currentPath = state.currentPath,
                            canPick = inLocalDir && isSupportedRoot,
                            showLocalStorageHint = inLocalDir && !isSupportedRoot,
                            onCancel = onCancelPicker,
                            onUseFolder = { onPickDirectory(File(state.currentPath)) },
                        )
                    }
                }
            },
            floatingActionButton = {
                if (!state.selectionMode && !state.insideArchive &&
                    pickerRequest.mode != PickerMode.PICK_FILE &&
                    state.capabilityMatrix.isActionEnabled(RepositoryOperation.CREATE_DIRECTORY)) {
                    FloatingActionButton(onClick = viewModel::showNewFolderDialog,
                        containerColor = MaterialTheme.colorScheme.primary) {
                        Icon(Icons.Filled.CreateNewFolder, stringResource(DesignSystemR.string.new_folder))
                    }
                }
            },
        ) { padding ->
            BoxWithConstraints(modifier = Modifier.padding(padding).fillMaxSize()) {
                if (!effectiveDualPane && LargeScreenLayoutPolicy.useThreePane(maxWidth.value.toInt())) {
                    LargeScreenBrowserContent(
                        state = state,
                        isPickerActive = pickerRequest.isPickerActive,
                        isItemEnabled = ::isItemEnabledInPicker,
                        onNavigate = viewModel::navigateTo,
                        onOpenItem = ::handleItemClick,
                        onLongClick = ::handleItemLongClick,
                        onNavigateUp = viewModel::navigateUp,
                        onRefresh = viewModel::refresh,
                        onSelectAll = viewModel::selectAll,
                        onClearSelection = viewModel::clearSelection,
                        onDeleteSelected = viewModel::deleteSelected,
                        onShowProperties = viewModel::showProperties,
                        onSwipeLeft = { item -> if (!pickerRequest.isPickerActive) viewModel.applySwipe(item, state.swipeLeftAction) },
                        onSwipeRight = { item -> if (!pickerRequest.isPickerActive) viewModel.applySwipe(item, state.swipeRightAction) },
                        onSelectTab = { viewModel.selectTab(BrowserPane.PRIMARY, it) },
                        onCloseTab = { viewModel.closeTab(BrowserPane.PRIMARY, it) },
                        onAddTab = { viewModel.openTab(BrowserPane.PRIMARY) },
                        onReorderTabs = { from, to -> viewModel.reorderTabs(BrowserPane.PRIMARY, from, to) },
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                // Root mode banner
                if (state.rootEnabled && state.isRootPath) {
                    Surface(color = AccentOrange.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = AccentOrange, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(DesignSystemR.string.root_mode_active), style = MaterialTheme.typography.labelMedium, color = AccentOrange)
                            state.selinuxContext?.let { ctx ->
                                Spacer(Modifier.weight(1f))
                                Text(ctx, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }

                // Archive banner
                if (state.insideArchive) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.FolderZip, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(DesignSystemR.string.browsing_archive_read_only), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                if (!effectiveDualPane) {
                    BrowserTabsBar(
                        tabs = state.tabs,
                        selectedIndex = state.selectedTabIndex,
                        onSelect = { viewModel.selectTab(BrowserPane.PRIMARY, it) },
                        onClose = { viewModel.closeTab(BrowserPane.PRIMARY, it) },
                        onAdd = { viewModel.openTab(BrowserPane.PRIMARY) },
                        onReorder = { from, to -> viewModel.reorderTabs(BrowserPane.PRIMARY, from, to) },
                    )
                    // Breadcrumb
                    BreadcrumbBar(currentPath = state.currentPath, onNavigate = viewModel::navigateTo)
                    if (state.capabilityMatrix.hasNonVerifiedFeature &&
                        state.capabilityMatrix.featureSummary().isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = state.capabilityMatrix.featureSummary(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Sort menu
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    SortField.entries.forEach { field ->
                        DropdownMenuItem(
                            text = { Text(field.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            onClick = {
                                val newDir = if (state.sortOrder.field == field)
                                    if (state.sortOrder.direction == SortDirection.ASCENDING) SortDirection.DESCENDING else SortDirection.ASCENDING
                                else SortDirection.ASCENDING
                                viewModel.setSortOrder(state.sortOrder.copy(field = field, direction = newDir))
                                showSortMenu = false
                            },
                            trailingIcon = {
                                if (state.sortOrder.field == field) Icon(
                                    if (state.sortOrder.direction == SortDirection.ASCENDING) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                    null, modifier = Modifier.size(16.dp))
                            })
                    }
                }

                if (effectiveDualPane) {
                    DualPaneContent(
                        state = state,
                        onPrimaryNavigate = viewModel::navigateTo,
                        onPrimaryItemClick = viewModel::onItemClick,
                        onPrimaryItemLongClick = viewModel::onItemLongClick,
                        onPrimarySwipeLeft = { item -> viewModel.applySwipe(item, state.swipeLeftAction) },
                        onPrimarySwipeRight = { item -> viewModel.applySwipe(item, state.swipeRightAction) },
                        onSecondaryNavigate = viewModel::navigateSecondaryTo,
                        onSecondaryItemClick = viewModel::onSecondaryItemClick,
                        onSecondaryItemLongClick = viewModel::onSecondaryItemLongClick,
                        onSecondarySwipeLeft = { item -> viewModel.applySwipe(item, state.swipeLeftAction) },
                        onSecondarySwipeRight = { item -> viewModel.applySwipe(item, state.swipeRightAction) },
                        onPrimaryNavigateUp = viewModel::navigateUp,
                        onSecondaryNavigateUp = viewModel::navigateSecondaryUp,
                        onPrimaryRefresh = viewModel::refresh,
                        onSecondaryRefresh = viewModel::refreshSecondary,
                        onSelectTab = viewModel::selectTab,
                        onCloseTab = viewModel::closeTab,
                        onAddTab = viewModel::openTab,
                        onReorderTabs = viewModel::reorderTabs,
                        onRequestDrop = viewModel::requestDrop,
                    )
                } else {
                    // File list
                    PullToRefreshBox(isRefreshing = state.isLoading, onRefresh = viewModel::refresh,
                        modifier = Modifier.fillMaxSize()) {
                        if (state.files.isEmpty() && !state.isLoading) {
                            EmptyState(state.error)
                        } else {
                            if (state.viewMode == ViewMode.GRID) {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 140.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    gridItems(items = state.files, key = { it.path }) { item ->
                                        FileGridItem(
                                            item = item,
                                            isSelected = item.path in state.selectedItems,
                                            selectionMode = state.selectionMode,
                                            enabled = isItemEnabledInPicker(item),
                                            visibleColumns = state.visibleColumns,
                                            onClick = { handleItemClick(item) },
                                            onLongClick = { handleItemLongClick(item) },
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    items(items = state.files, key = { it.path }) { item ->
                                        FileListItem(
                                            item = item,
                                            isSelected = item.path in state.selectedItems,
                                            selectionMode = state.selectionMode,
                                            enabled = isItemEnabledInPicker(item),
                                            compact = state.compactDensity,
                                            visibleColumns = state.visibleColumns,
                                            showDirectorySizes = state.showDirectorySizes,
                                            directorySize = state.directorySizes[item.path],
                                            directorySizeUnavailable = item.path in state.directorySizesUnavailable,
                                            onClick = { handleItemClick(item) },
                                            onLongClick = { handleItemLongClick(item) },
                                            onSwipeLeft = if (pickerRequest.isPickerActive) null else {
                                                { viewModel.applySwipe(item, state.swipeLeftAction) }
                                            },
                                            onSwipeRight = if (pickerRequest.isPickerActive) null else {
                                                { viewModel.applySwipe(item, state.swipeRightAction) }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                    }
                }
            }
        }
    }

    // Dialogs
    if (state.showNewFolderDialog) {
        InputDialog(title = stringResource(DesignSystemR.string.new_folder), label = stringResource(DesignSystemR.string.folder_name), initial = "",
            confirmText = stringResource(DesignSystemR.string.create),
            onConfirm = viewModel::createFolder, onDismiss = viewModel::dismissNewFolderDialog)
    }
    state.renameItem?.let { item ->
        InputDialog(title = stringResource(DesignSystemR.string.rename), label = stringResource(DesignSystemR.string.new_name), initial = item.name,
            confirmText = stringResource(DesignSystemR.string.rename),
            onConfirm = { newName -> viewModel.rename(item.path, newName) }, onDismiss = viewModel::dismissRename)
    }
    if (state.showBatchRenameDialog) {
        BatchRenameDialog(
            items = state.files.filter { it.path in state.selectedItems },
            onConfirm = viewModel::batchRename,
            onDismiss = viewModel::dismissBatchRenameDialog,
        )
    }
    state.propertiesItem?.let { item ->
        PropertiesSheet(item = item, selinuxContext = state.selinuxContext,
            onDismiss = viewModel::dismissProperties,
            onBookmark = { viewModel.toggleBookmark(item.path, item.name) })
    }
    if (state.showCompressDialog) {
        CompressDialog(
            onConfirm = { name, format, password -> viewModel.compressSelected(name, format, password) },
            onDismiss = viewModel::dismissCompressDialog)
    }
    if (state.showTagDialog) {
        TagAssignmentDialog(
            tags = state.tags,
            selectedTags = state.tagDialogSelectedTags,
            onToggle = viewModel::toggleTagInDialog,
            onCreate = viewModel::createTagForDialog,
            onConfirm = viewModel::applyTags,
            onDismiss = viewModel::dismissTagDialog,
        )
    }
    state.deleteConfirmationItem?.let { item ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteConfirmation,
            title = { Text(stringResource(if (item.isDirectory) DesignSystemR.string.delete_folder_title else DesignSystemR.string.delete_file_title)) },
            text = { Text(stringResource(DesignSystemR.string.move_to_trash, item.name)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeleteGesture) { Text(stringResource(DesignSystemR.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeleteConfirmation) { Text(stringResource(DesignSystemR.string.cancel)) }
            },
        )
    }
    state.permanentDeleteConfirmation?.let { confirmation ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPermanentDeleteConfirmation,
            title = { Text(stringResource(DesignSystemR.string.delete_permanently)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            DesignSystemR.string.permanent_delete_warning,
                            confirmation.paths.size,
                        ),
                    )
                    if (confirmation.secureDeleteEnabled) {
                        Text(
                            stringResource(
                                if (confirmation.capabilities.secureDelete == SecureDeleteCapability.BEST_EFFORT) {
                                    DesignSystemR.string.permanent_delete_best_effort_warning
                                } else {
                                    DesignSystemR.string.permanent_delete_unsupported_warning
                                },
                            ),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPermanentDelete) {
                    Text(stringResource(DesignSystemR.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPermanentDeleteConfirmation) {
                    Text(stringResource(DesignSystemR.string.cancel))
                }
            },
        )
    }
    state.pendingDrop?.let { request ->
        DropConfirmationDialog(
            request = request,
            onCopy = { viewModel.confirmDrop(move = false) },
            onMove = { viewModel.confirmDrop(move = true) },
            onDismiss = viewModel::dismissDrop,
        )
    }
    pendingOverwriteTarget?.let { (dirPath, targetName) ->
        AlertDialog(
            onDismissRequest = { pendingOverwriteTarget = null },
            title = { Text(stringResource(DesignSystemR.string.replace_existing_file_title)) },
            text = { Text(stringResource(DesignSystemR.string.replace_existing_file_message, targetName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingOverwriteTarget = null
                        onCreateFile(dirPath, targetName)
                    },
                ) {
                    Text(stringResource(DesignSystemR.string.replace))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingOverwriteTarget = null }) {
                    Text(stringResource(DesignSystemR.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSelectionTopBar(
    selectedCount: Int,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(DesignSystemR.string.selected_count, selectedCount)) },
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(Icons.Filled.Close, stringResource(DesignSystemR.string.clear))
            }
        },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(Icons.Filled.SelectAll, stringResource(DesignSystemR.string.select_all))
            }
            TextButton(onClick = onCancel) {
                Text(stringResource(DesignSystemR.string.cancel))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    )
}

@Composable
private fun PickerFileBottomBar(
    allowMultiple: Boolean,
    selectedCount: Int,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = when {
                    allowMultiple && selectedCount > 0 -> stringResource(DesignSystemR.string.selected_count, selectedCount)
                    allowMultiple -> stringResource(DesignSystemR.string.tap_files_to_select)
                    else -> stringResource(DesignSystemR.string.tap_a_file_to_select)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) {
                Text(stringResource(DesignSystemR.string.cancel))
            }
            if (allowMultiple) {
                Button(
                    onClick = onConfirm,
                    enabled = selectedCount > 0,
                ) {
                    Text(stringResource(DesignSystemR.string.select_n_files, selectedCount))
                }
            }
        }
    }
}

@Composable
private fun PickerCreateFileBottomBar(
    currentPath: String,
    fileName: String,
    onFileNameChange: (String) -> Unit,
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val isNameInvalid = fileName.isNotEmpty() && !PickerFilenamePolicy.isValidFileName(fileName)
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = fileName,
                onValueChange = onFileNameChange,
                label = { Text(stringResource(DesignSystemR.string.file_name)) },
                singleLine = true,
                isError = isNameInvalid,
                supportingText = if (isNameInvalid) {
                    { Text(stringResource(DesignSystemR.string.picker_invalid_file_name)) }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = currentPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) {
                    Text(stringResource(DesignSystemR.string.cancel))
                }
                Button(
                    onClick = onSave,
                    enabled = canSave,
                ) {
                    Text(stringResource(DesignSystemR.string.save))
                }
            }
        }
    }
}

@Composable
private fun PickerDirectoryBottomBar(
    currentPath: String,
    canPick: Boolean,
    showLocalStorageHint: Boolean,
    onCancel: () -> Unit,
    onUseFolder: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = currentPath,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showLocalStorageHint) {
                Text(
                    text = stringResource(DesignSystemR.string.picker_local_storage_required),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(DesignSystemR.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onUseFolder,
                    enabled = canPick,
                ) {
                    Text(stringResource(DesignSystemR.string.use_this_folder))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTopBar(
    title: String,
    pickerActive: Boolean,
    onCancelPicker: () -> Unit,
    onMenuClick: () -> Unit, onSearchClick: () -> Unit, onSortClick: () -> Unit,
    onViewToggle: () -> Unit, onToggleHidden: () -> Unit, onToggleColumn: (FileColumn) -> Unit,
    onNewFolder: () -> Unit, canCreateFolder: Boolean, viewMode: ViewMode, visibleColumns: Set<FileColumn>, showHidden: Boolean,
    canPaste: Boolean, onPaste: () -> Unit,
    rootEnabled: Boolean, isRootPath: Boolean, insideArchive: Boolean,
    dualPaneEnabled: Boolean, canExtract: Boolean, onToggleDualPane: () -> Unit, onExtractAll: () -> Unit,
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onMenuClick) { Icon(Icons.Filled.Menu, stringResource(DesignSystemR.string.menu)) } },
        actions = {
            if (!pickerActive) {
                if (insideArchive) {
                    IconButton(onClick = onExtractAll, enabled = canExtract) { Icon(Icons.Filled.Unarchive, stringResource(DesignSystemR.string.extract_all)) }
                }
                if (canPaste) { IconButton(onClick = onPaste) { Icon(Icons.Filled.ContentPaste, stringResource(DesignSystemR.string.paste)) } }
                IconButton(onClick = onSearchClick) { Icon(Icons.Filled.Search, stringResource(DesignSystemR.string.search)) }
                CastRouteButton()
            }
            IconButton(onClick = onSortClick) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(DesignSystemR.string.sort)) }
            IconButton(onClick = onViewToggle) {
                Icon(if (viewMode == ViewMode.LIST) Icons.Filled.GridView else Icons.Filled.ViewList, stringResource(DesignSystemR.string.toggle_view))
            }
            if (!pickerActive) {
                IconButton(onClick = onToggleDualPane) {
                    Icon(
                        Icons.Filled.ViewColumn,
                        stringResource(if (dualPaneEnabled) DesignSystemR.string.close_dual_pane else DesignSystemR.string.open_dual_pane),
                    )
                }
            } else {
                IconButton(onClick = onCancelPicker) {
                    Icon(Icons.Filled.Close, stringResource(DesignSystemR.string.cancel))
                }
            }
            var moreExpanded by remember { mutableStateOf(false) }
            IconButton(onClick = { moreExpanded = true }) { Icon(Icons.Filled.MoreVert, stringResource(DesignSystemR.string.more)) }
            DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                DropdownMenuItem(text = { Text(stringResource(if (showHidden) DesignSystemR.string.hide_hidden_files else DesignSystemR.string.show_hidden_files_menu)) },
                    onClick = { onToggleHidden(); moreExpanded = false }, leadingIcon = { Icon(Icons.Filled.Visibility, null) })
                HorizontalDivider()
                Text(
                    stringResource(DesignSystemR.string.columns),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                FileColumn.entries.forEach { column ->
                    DropdownMenuItem(
                        text = { Text(column.label) },
                        onClick = { onToggleColumn(column) },
                        leadingIcon = { Icon(Icons.Filled.ViewColumn, null) },
                        trailingIcon = {
                            Checkbox(
                                checked = column in visibleColumns,
                                onCheckedChange = null,
                            )
                        },
                    )
                }
                if (!insideArchive) {
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.new_folder)) }, enabled = canCreateFolder,
                        onClick = { onNewFolder(); moreExpanded = false }, leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) })
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = if (rootEnabled && isRootPath) AccentOrange.copy(alpha = 0.05f)
            else MaterialTheme.colorScheme.surface))
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SelectionTopBar(
    selectedCount: Int, insideArchive: Boolean,
    onClear: () -> Unit, onSelectAll: () -> Unit,
    canCopy: Boolean, canMove: Boolean, canTrash: Boolean, canDelete: Boolean, canCompress: Boolean, canWatchIntegrity: Boolean,
    onCopy: () -> Unit, onCut: () -> Unit, onDelete: () -> Unit, onPermanentDelete: () -> Unit, onShare: () -> Unit,
    onSendNearby: () -> Unit,
    onCast: () -> Unit,
    onEncrypt: () -> Unit, onDecrypt: () -> Unit, onAddToVault: () -> Unit,
    onCompress: () -> Unit, onWatchIntegrity: () -> Unit, onTag: () -> Unit, onBatchRename: () -> Unit,
    onRename: () -> Unit, onProperties: () -> Unit,
    onHexView: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(DesignSystemR.string.selected_count, selectedCount)) },
        navigationIcon = { IconButton(onClick = onClear) { Icon(Icons.Filled.Close, stringResource(DesignSystemR.string.clear)) } },
        actions = {
            IconButton(onClick = onSelectAll) { Icon(Icons.Filled.SelectAll, stringResource(DesignSystemR.string.select_all)) }
            if (!insideArchive) {
                IconButton(onClick = onCopy, enabled = canCopy) { Icon(Icons.Filled.ContentCopy, stringResource(DesignSystemR.string.copy)) }
                IconButton(onClick = onCut, enabled = canMove) { Icon(Icons.Filled.ContentCut, stringResource(DesignSystemR.string.cut)) }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .combinedClickable(
                            enabled = canTrash || canDelete,
                            onClick = { if (canTrash) onDelete() },
                            onLongClick = onPermanentDelete,
                            role = Role.Button,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Delete, stringResource(DesignSystemR.string.delete))
                }
            }
            var moreExpanded by remember { mutableStateOf(false) }
            IconButton(onClick = { moreExpanded = true }) { Icon(Icons.Filled.MoreVert, stringResource(DesignSystemR.string.more)) }
            DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                if (!insideArchive) {
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.delete_permanently)) }, enabled = canDelete, onClick = { onPermanentDelete(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.DeleteForever, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.compress)) }, enabled = canCompress, onClick = { onCompress(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.FolderZip, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.watch_for_changes)) }, enabled = canWatchIntegrity, onClick = { onWatchIntegrity(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.VerifiedUser, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.set_tags)) }, onClick = { onTag(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.Label, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.share)) }, onClick = { onShare(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.Share, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.send_quick_share)) }, onClick = { onSendNearby(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.NearMe, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.cast_media)) }, onClick = { onCast(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.Cast, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.encrypt_files)) }, onClick = { onEncrypt(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.Lock, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.decrypt_files)) }, onClick = { onDecrypt(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.LockOpen, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.add_to_vault)) }, onClick = { onAddToVault(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.EnhancedEncryption, null) })
                    DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.batch_rename)) }, onClick = { onBatchRename(); moreExpanded = false },
                        leadingIcon = { Icon(Icons.Filled.EditNote, null) })
                    if (selectedCount == 1) {
                        DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.hex_view)) }, onClick = { onHexView(); moreExpanded = false },
                            leadingIcon = { Icon(Icons.Filled.Code, null) })
                        DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.rename)) }, onClick = { onRename(); moreExpanded = false },
                            leadingIcon = { Icon(Icons.Filled.Edit, null) })
                    }
                }
                DropdownMenuItem(text = { Text(stringResource(DesignSystemR.string.properties)) }, onClick = { onProperties(); moreExpanded = false },
                    leadingIcon = { Icon(Icons.Filled.Info, null) })
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer))
}

@Composable
private fun CastRouteButton() {
    AndroidView(
        factory = { viewContext ->
            runCatching {
                MediaRouteButton(viewContext).also { button ->
                    CastButtonFactory.setUpMediaRouteButton(viewContext.applicationContext, button)
                }
            }.getOrElse { View(viewContext) }
        },
        modifier = Modifier.size(48.dp),
    )
}

@Composable
private fun EmptyState(error: String?) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(16.dp))
            Text(error ?: "Empty folder", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InputDialog(title: String, label: String, initial: String, confirmText: String,
                        onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }) { Text(confirmText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DesignSystemR.string.cancel)) } })
}

@Composable
private fun TagAssignmentDialog(
    tags: List<TagEntity>,
    selectedTags: Set<String>,
    onToggle: (String) -> Unit,
    onCreate: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var newTag by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(DesignSystemR.string.set_tags)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(DesignSystemR.string.tag_replace_description),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (tags.isEmpty()) {
                    Text(stringResource(DesignSystemR.string.create_tag_prompt), style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                        items(tags, key = { it.name }) { tag ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggle(tag.name) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = tag.name in selectedTags,
                                    onCheckedChange = { onToggle(tag.name) },
                                )
                                Text("#${tag.name}")
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTag,
                        onValueChange = { newTag = it },
                        label = { Text(stringResource(DesignSystemR.string.new_tag)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            if (newTag.isNotBlank()) {
                                onCreate(newTag)
                                newTag = ""
                            }
                        },
                    ) { Text(stringResource(DesignSystemR.string.add)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(DesignSystemR.string.apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DesignSystemR.string.cancel)) } },
    )
}

@Composable
private fun CompressDialog(
    onConfirm: (String, ArchiveFormat, CharArray?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("archive") }
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var password by remember { mutableStateOf("") }

    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(DesignSystemR.string.compress)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(DesignSystemR.string.archive_name)) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArchiveFormat.entries.forEach { f ->
                        FilterChip(selected = format == f, onClick = { format = f },
                            label = { Text(f.extension.uppercase()) })
                    }
                }
                if (format == ArchiveFormat.ZIP) {
                    OutlinedTextField(value = password, onValueChange = { password = it },
                        label = { Text(stringResource(DesignSystemR.string.password_optional)) }, singleLine = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) onConfirm(name.trim(), format, password.ifEmpty { null }?.toCharArray())
            }) { Text(stringResource(DesignSystemR.string.compress)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DesignSystemR.string.cancel)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PropertiesSheet(item: FileItem, selinuxContext: String?, onDismiss: () -> Unit, onBookmark: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(24.dp)) {
            Text(item.name, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            PropRow(stringResource(DesignSystemR.string.file_path), item.path)
            PropRow(stringResource(DesignSystemR.string.file_size), item.displaySize)
            PropRow(stringResource(DesignSystemR.string.file_type), item.mimeType)
            if (item.lastModified > 0) PropRow(stringResource(DesignSystemR.string.modified), java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(java.util.Date(item.lastModified)))
            if (item.permissions.isNotEmpty()) PropRow(stringResource(DesignSystemR.string.permissions), item.permissions.joinToString(""))
            item.ownerName?.let { PropRow(stringResource(DesignSystemR.string.owner), it) }
            item.groupName?.let { PropRow(stringResource(DesignSystemR.string.group), it) }
            item.symlinkTarget?.let { PropRow(stringResource(DesignSystemR.string.link_target), it) }
            selinuxContext?.let { PropRow(stringResource(DesignSystemR.string.selinux), it) }
            Spacer(Modifier.height(16.dp))
            if (item.isDirectory) {
                OutlinedButton(onClick = onBookmark, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.BookmarkAdd, null); Spacer(Modifier.width(8.dp)); Text(stringResource(DesignSystemR.string.toggle_bookmark))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PropRow(label: String, value: String) {
    Row(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(100.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun openFile(context: android.content.Context, item: FileItem) {
    try {
        val uri = item.uri ?: FileProvider.getUriForFile(context, "${context.packageName}.provider", File(item.path))
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, context.getString(DesignSystemR.string.open_with)))
    } catch (_: Exception) { Toast.makeText(context, context.getString(DesignSystemR.string.no_app_found), Toast.LENGTH_SHORT).show() }
}

private fun shareFiles(context: android.content.Context, items: List<FileItem>) {
    launchShare(context, items, "Share")
}

private fun sendNearbyFiles(context: android.content.Context, items: List<FileItem>) {
    launchShare(context, items, "Send with Quick Share")
}

private fun launchShare(context: android.content.Context, items: List<FileItem>, chooserTitle: String) {
    try {
        val shareItems = items.mapNotNull { item ->
            try {
                (item.uri ?: FileProvider.getUriForFile(context, "${context.packageName}.provider", File(item.path)))
                    .let { uri -> item to uri }
            }
            catch (_: Exception) { null }
        }
        if (shareItems.isEmpty()) return
        val uris = shareItems.map { it.second }
        val intent = if (shareItems.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uris.first())
                type = shareItems.first().first.mimeType
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                type = "*/*"
            }
        }
        intent.clipData = ClipData.newUri(context.contentResolver, shareItems.first().first.name, uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.putExtra(Intent.EXTRA_TITLE, chooserTitle)
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(DesignSystemR.string.share_failed), Toast.LENGTH_SHORT).show()
    }
}

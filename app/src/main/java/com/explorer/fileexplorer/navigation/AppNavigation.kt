package com.explorer.fileexplorer.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.explorer.fileexplorer.feature.apps.AppsScreen
import com.explorer.fileexplorer.feature.browser.BrowserScreen
import com.explorer.fileexplorer.feature.browser.CollectionsScreen
import com.explorer.fileexplorer.feature.browser.PickerRequest
import com.explorer.fileexplorer.feature.browser.TrashScreen
import com.explorer.fileexplorer.feature.browser.StorageAnalyzerScreen
import com.explorer.fileexplorer.feature.cloud.CloudScreen
import com.explorer.fileexplorer.feature.editor.EditorScreen
import com.explorer.fileexplorer.feature.editor.HexEditorScreen
import com.explorer.fileexplorer.feature.editor.DocumentPreviewScreen
import com.explorer.fileexplorer.feature.editor.MediaGalleryScreen
import com.explorer.fileexplorer.feature.network.NetworkScreen
import com.explorer.fileexplorer.feature.network.ShareServerScreen
import com.explorer.fileexplorer.feature.search.SearchScreen
import com.explorer.fileexplorer.feature.search.TagsScreen
import com.explorer.fileexplorer.feature.security.SecurityScreen
import com.explorer.fileexplorer.feature.settings.SettingsScreen
import com.explorer.fileexplorer.feature.transfer.TransferQueueScreen
import com.explorer.fileexplorer.feature.browser.ShizukuScreen
import com.explorer.fileexplorer.feature.browser.RootModulesScreen
import java.io.File

object Routes {
    /** Percent-encodes one route argument; Navigation decodes it once when the screen opens. */
    private fun routeArg(value: String): String = Uri.encode(value)

    const val BROWSER = "browser"
    const val BROWSER_AT_PATH = "browser/{path}"
    const val SEARCH = "search"
    const val SAVED_SEARCH = "search/saved/{query}/{scopePath}/{useRegex}"
    const val TAGS = "tags"
    const val COLLECTIONS = "collections"
    const val SETTINGS = "settings"
    const val NETWORK = "network"
    const val SHIZUKU = "shizuku"
    const val SHARE_SERVER = "share-server"
    const val CLOUD = "cloud"
    const val SECURITY = "security"
    const val EDITOR = "editor/{filePath}"
    const val HEX_EDITOR = "hex/{filePath}"
    const val PREVIEW = "preview/{filePath}"
    const val GALLERY = "gallery/{filePath}"
    const val APPS = "apps"
    const val TRASH = "trash"
    const val ANALYZER = "analyzer"
    const val TRANSFERS = "transfers"
    const val ROOT_MODULES = "root-modules"

    fun editorRoute(filePath: String) = "editor/${routeArg(filePath)}"
    fun hexEditorRoute(filePath: String) = "hex/${routeArg(filePath)}"
    fun previewRoute(filePath: String) = "preview/${routeArg(filePath)}"
    fun galleryRoute(filePath: String) = "gallery/${routeArg(filePath)}"
    fun browserAtPath(path: String) = "browser/${routeArg(path)}"
    fun savedSearchRoute(query: String, scopePath: String, useRegex: Boolean) =
        "search/saved/${routeArg(query)}/${routeArg(scopePath)}/$useRegex"
}

@Composable
fun AppNavigation(
    navController: NavHostController = rememberNavController(),
    initialPath: String? = null,
    pickerRequest: PickerRequest = PickerRequest(),
    isLocalStorageRootPath: (String) -> Boolean = { true },
    onPickFiles: (List<File>) -> Unit = {},
    onCreateFile: (String, String) -> Unit = { _, _ -> },
    onPickDirectory: (File) -> Unit = {},
    onCancelPicker: () -> Unit = {},
) {
    NavHost(navController = navController, startDestination = Routes.BROWSER) {
        composable(Routes.BROWSER) {
            BrowserScreen(
                initialPath = initialPath,
                pickerRequest = pickerRequest,
                isLocalStorageRootPath = isLocalStorageRootPath,
                onPickFiles = onPickFiles,
                onCreateFile = onCreateFile,
                onPickDirectory = onPickDirectory,
                onCancelPicker = onCancelPicker,
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenSavedSearch = { search ->
                    navController.navigate(Routes.savedSearchRoute(search.query, search.scopePath, search.useRegex))
                },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenNetwork = { navController.navigate(Routes.NETWORK) },
                onOpenShizuku = { navController.navigate(Routes.SHIZUKU) },
                onOpenServer = { navController.navigate(Routes.SHARE_SERVER) },
                onOpenCloud = { navController.navigate(Routes.CLOUD) },
                onOpenCollections = { navController.navigate(Routes.COLLECTIONS) },
                onOpenTags = { navController.navigate(Routes.TAGS) },
                onOpenSecurity = { navController.navigate(Routes.SECURITY) },
                onOpenApps = { navController.navigate(Routes.APPS) },
                onOpenRootModules = { navController.navigate(Routes.ROOT_MODULES) },
                onOpenTrash = { navController.navigate(Routes.TRASH) },
                onOpenAnalyzer = { navController.navigate(Routes.ANALYZER) },
                onOpenTransfers = { navController.navigate(Routes.TRANSFERS) },
                onOpenEditor = { path -> navController.navigate(Routes.editorRoute(path)) },
                onOpenHexEditor = { path -> navController.navigate(Routes.hexEditorRoute(path)) },
                onOpenPreview = { path -> navController.navigate(Routes.previewRoute(path)) },
                onOpenGallery = { path -> navController.navigate(Routes.galleryRoute(path)) },
            )
        }
        composable(
            route = Routes.BROWSER_AT_PATH,
            arguments = listOf(navArgument("path") { type = NavType.StringType }),
        ) { backStackEntry ->
            BrowserScreen(
                initialPath = backStackEntry.arguments?.getString("path") ?: "",
                pickerRequest = pickerRequest,
                isLocalStorageRootPath = isLocalStorageRootPath,
                onPickFiles = onPickFiles,
                onCreateFile = onCreateFile,
                onPickDirectory = onPickDirectory,
                onCancelPicker = onCancelPicker,
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenSavedSearch = { search ->
                    navController.navigate(Routes.savedSearchRoute(search.query, search.scopePath, search.useRegex))
                },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenNetwork = { navController.navigate(Routes.NETWORK) },
                onOpenShizuku = { navController.navigate(Routes.SHIZUKU) },
                onOpenServer = { navController.navigate(Routes.SHARE_SERVER) },
                onOpenCloud = { navController.navigate(Routes.CLOUD) },
                onOpenCollections = { navController.navigate(Routes.COLLECTIONS) },
                onOpenTags = { navController.navigate(Routes.TAGS) },
                onOpenSecurity = { navController.navigate(Routes.SECURITY) },
                onOpenApps = { navController.navigate(Routes.APPS) },
                onOpenRootModules = { navController.navigate(Routes.ROOT_MODULES) },
                onOpenTrash = { navController.navigate(Routes.TRASH) },
                onOpenAnalyzer = { navController.navigate(Routes.ANALYZER) },
                onOpenTransfers = { navController.navigate(Routes.TRANSFERS) },
                onOpenEditor = { path -> navController.navigate(Routes.editorRoute(path)) },
                onOpenHexEditor = { path -> navController.navigate(Routes.hexEditorRoute(path)) },
                onOpenPreview = { path -> navController.navigate(Routes.previewRoute(path)) },
                onOpenGallery = { path -> navController.navigate(Routes.galleryRoute(path)) },
            )
        }

        composable(Routes.SEARCH) {
            SearchScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToFolder = { navController.popBackStack() },
            )
        }

        composable(
            route = Routes.SAVED_SEARCH,
            arguments = listOf(
                navArgument("query") { type = NavType.StringType },
                navArgument("scopePath") { type = NavType.StringType },
                navArgument("useRegex") { type = NavType.BoolType },
            ),
        ) { backStackEntry ->
            SearchScreen(
                currentPath = backStackEntry.arguments?.getString("scopePath") ?: "",
                initialQuery = backStackEntry.arguments?.getString("query") ?: "",
                initialUseRegex = backStackEntry.arguments?.getBoolean("useRegex") ?: false,
                onNavigateBack = { navController.popBackStack() },
                onNavigateToFolder = { navController.popBackStack() },
            )
        }

        composable(Routes.TAGS) {
            TagsScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(Routes.COLLECTIONS) {
            CollectionsScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(Routes.SETTINGS) { SettingsScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.NETWORK) { NetworkScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.SHIZUKU) {
            ShizukuScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenAndroidData = { path -> navController.navigate(Routes.browserAtPath(path)) },
            )
        }
        composable(Routes.SHARE_SERVER) { ShareServerScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.CLOUD) { CloudScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.SECURITY) { SecurityScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.APPS) { AppsScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.ROOT_MODULES) { RootModulesScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.TRASH) { TrashScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.ANALYZER) { StorageAnalyzerScreen(onNavigateBack = { navController.popBackStack() }) }
        composable(Routes.TRANSFERS) { TransferQueueScreen(onNavigateBack = { navController.popBackStack() }) }

        composable(
            route = Routes.EDITOR,
            arguments = listOf(navArgument("filePath") { type = NavType.StringType }),
        ) { backStackEntry ->
            val filePath = backStackEntry.arguments?.getString("filePath") ?: ""
            EditorScreen(filePath = filePath, onNavigateBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.HEX_EDITOR,
            arguments = listOf(navArgument("filePath") { type = NavType.StringType }),
        ) { backStackEntry ->
            val filePath = backStackEntry.arguments?.getString("filePath") ?: ""
            HexEditorScreen(filePath = filePath, onNavigateBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.PREVIEW,
            arguments = listOf(navArgument("filePath") { type = NavType.StringType }),
        ) { backStackEntry ->
            val filePath = backStackEntry.arguments?.getString("filePath") ?: ""
            DocumentPreviewScreen(filePath = filePath, onNavigateBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.GALLERY,
            arguments = listOf(navArgument("filePath") { type = NavType.StringType }),
        ) { backStackEntry ->
            val filePath = backStackEntry.arguments?.getString("filePath") ?: ""
            MediaGalleryScreen(filePath = filePath, onBack = { navController.popBackStack() })
        }
    }
}

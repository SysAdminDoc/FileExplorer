package com.explorer.fileexplorer.feature.editor

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PdfSearchState(
    val active: Boolean = false,
    val query: String = "",
    val running: Boolean = false,
    val finished: Boolean = false,
    val matches: List<PdfMatch> = emptyList(),
    val current: Int = -1,
)

data class DocumentPreviewUiState(
    val filePath: String = "",
    val fileName: String = "",
    val type: PreviewDocumentType? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
    val pdfPageCount: Int = 0,
    val pdfFirstAspect: Float = 1.4142f,
    val pdfCanSearch: Boolean = false,
    val document: DocumentPreviewData? = null,
    val search: PdfSearchState = PdfSearchState(),
)

@HiltViewModel
class DocumentPreviewViewModel @Inject constructor() : ViewModel() {
    private val _state = MutableStateFlow(DocumentPreviewUiState())
    val state: StateFlow<DocumentPreviewUiState> = _state.asStateFlow()

    private var session: PdfSession? = null
    private var loadJob: Job? = null
    private var searchJob: Job? = null

    fun loadFile(path: String) {
        val current = _state.value
        if (path == current.filePath && current.error == null && (current.isLoading || current.document != null || current.pdfPageCount > 0)) return
        loadJob?.cancel()
        searchJob?.cancel()
        session?.close()
        session = null
        val type = PreviewDocumentType.fromExtension(File(path).extension)
        _state.value = DocumentPreviewUiState(
            filePath = path,
            fileName = path.substringAfterLast('/'),
            type = type,
            isLoading = true,
        )
        loadJob = viewModelScope.launch {
            var opened: PdfSession? = null
            try {
                when (type) {
                    null -> error("Unsupported preview format")
                    PreviewDocumentType.PDF -> {
                        val aspect = withContext(Dispatchers.IO) {
                            val created = PdfSession(File(path))
                            opened = created
                            require(created.pageCount > 0) { "This PDF has no pages" }
                            created.aspect(0)
                        }
                        val ready = opened!!
                        session = ready
                        opened = null
                        _state.update {
                            it.copy(
                                isLoading = false,
                                pdfPageCount = ready.pageCount,
                                pdfFirstAspect = aspect,
                                pdfCanSearch = ready.canSearch,
                            )
                        }
                    }
                    else -> {
                        val document = withContext(Dispatchers.IO) { DocumentPreviewParser.parse(path) }
                        _state.update { it.copy(isLoading = false, document = document) }
                    }
                }
            } catch (cancelled: CancellationException) {
                opened?.close()
                throw cancelled
            } catch (error: Exception) {
                opened?.close()
                _state.update { it.copy(isLoading = false, error = error.message ?: "Unable to preview file") }
            } catch (error: OutOfMemoryError) {
                opened?.close()
                _state.update { it.copy(isLoading = false, error = "This file is too large to preview") }
            }
        }
    }

    fun cachedPdfPage(index: Int): Bitmap? = session?.cached(index)

    fun pdfAspect(index: Int): Float = session?.cachedAspect(index) ?: _state.value.pdfFirstAspect

    suspend fun renderPdfPage(index: Int, widthPx: Int): Bitmap? {
        val current = session ?: return null
        return try {
            withContext(Dispatchers.IO) { current.render(index, widthPx.coerceAtLeast(64)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    fun openSearch() {
        _state.update { it.copy(search = it.search.copy(active = true)) }
    }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update { it.copy(search = PdfSearchState()) }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(search = it.search.copy(query = query)) }
    }

    fun runSearch() {
        val query = _state.value.search.query.trim()
        val current = session ?: return
        if (query.isEmpty()) return
        searchJob?.cancel()
        _state.update {
            it.copy(search = it.search.copy(running = true, finished = false, matches = emptyList(), current = -1))
        }
        searchJob = viewModelScope.launch {
            for (page in 0 until current.pageCount) {
                val found = try {
                    withContext(Dispatchers.IO) { current.search(page, query) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                if (found.isNotEmpty()) {
                    _state.update {
                        val matches = it.search.matches + found
                        it.copy(search = it.search.copy(matches = matches, current = if (it.search.current < 0) 0 else it.search.current))
                    }
                }
            }
            _state.update { it.copy(search = it.search.copy(running = false, finished = true)) }
        }
    }

    fun nextMatch() = moveMatch(1)

    fun previousMatch() = moveMatch(-1)

    private fun moveMatch(step: Int) {
        _state.update {
            val count = it.search.matches.size
            if (count == 0) it else it.copy(search = it.search.copy(current = Math.floorMod(it.search.current + step, count)))
        }
    }

    override fun onCleared() {
        loadJob?.cancel()
        searchJob?.cancel()
        session?.close()
        session = null
        super.onCleared()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentPreviewScreen(
    filePath: String,
    viewModel: DocumentPreviewViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(filePath) { viewModel.loadFile(filePath) }
    var showGoTo by rememberSaveable { mutableStateOf(false) }
    val pdfListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isPdf = state.type == PreviewDocumentType.PDF && state.pdfPageCount > 0

    BackHandler(enabled = state.search.active, onBack = viewModel::closeSearch)

    LaunchedEffect(state.search.current) {
        val match = state.search.matches.getOrNull(state.search.current) ?: return@LaunchedEffect
        pdfListState.animateScrollToItem(match.page)
    }

    Scaffold(
        topBar = {
            if (state.search.active) {
                PdfSearchBar(state.search, viewModel)
            } else {
                TopAppBar(
                    title = {
                        Text(
                            state.fileName.ifBlank { stringResource(DesignSystemR.string.preview) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DesignSystemR.string.back))
                        }
                    },
                    actions = {
                        if (isPdf && state.pdfCanSearch) {
                            IconButton(onClick = viewModel::openSearch) {
                                Icon(Icons.Filled.Search, stringResource(DesignSystemR.string.search_in_document))
                            }
                        }
                        if (isPdf && state.pdfPageCount > 1) {
                            IconButton(onClick = { showGoTo = true }) {
                                Icon(Icons.Filled.Tag, stringResource(DesignSystemR.string.go_to_page))
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            val document = state.document
            when {
                state.isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                state.error != null -> Text(
                    state.error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
                isPdf -> PdfReader(
                    pageCount = state.pdfPageCount,
                    search = state.search,
                    listState = pdfListState,
                    aspect = viewModel::pdfAspect,
                    cached = viewModel::cachedPdfPage,
                    render = viewModel::renderPdfPage,
                    onPageIndicatorClick = { if (state.pdfPageCount > 1) showGoTo = true },
                )
                document == null -> Unit
                document.type.kind == PreviewKind.TEXT_DOCUMENT -> TextDocumentContent(document, state.filePath)
                document.type.kind == PreviewKind.SPREADSHEET -> SpreadsheetContent(document)
                document.type.kind == PreviewKind.PRESENTATION -> PresentationContent(document, state.filePath)
                document.type.kind == PreviewKind.EBOOK -> EpubPreviewContent(document)
            }
        }
    }

    if (showGoTo) {
        GoToPageDialog(
            pageCount = state.pdfPageCount,
            onDismiss = { showGoTo = false },
            onGo = { page ->
                showGoTo = false
                scope.launch { pdfListState.scrollToItem(page - 1) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfSearchBar(search: PdfSearchState, viewModel: DocumentPreviewViewModel) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = viewModel::closeSearch) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DesignSystemR.string.close))
            }
        },
        title = {
            TextField(
                value = search.query,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text(stringResource(DesignSystemR.string.find_text_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    viewModel.runSearch()
                }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        },
        actions = {
            when {
                search.running && search.matches.isEmpty() ->
                    CircularProgressIndicator(modifier = Modifier.padding(horizontal = 8.dp).size(20.dp), strokeWidth = 2.dp)
                search.matches.isNotEmpty() -> Text(
                    stringResource(DesignSystemR.string.position_of_total, search.current + 1, search.matches.size),
                    style = MaterialTheme.typography.labelLarge,
                )
                search.finished -> Text(
                    stringResource(DesignSystemR.string.no_matches),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            IconButton(onClick = viewModel::previousMatch, enabled = search.matches.isNotEmpty()) {
                Icon(Icons.Filled.KeyboardArrowUp, stringResource(DesignSystemR.string.previous_match))
            }
            IconButton(onClick = viewModel::nextMatch, enabled = search.matches.isNotEmpty()) {
                Icon(Icons.Filled.KeyboardArrowDown, stringResource(DesignSystemR.string.next_match))
            }
        },
    )
}

@Composable
private fun GoToPageDialog(pageCount: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val page = text.toIntOrNull()?.takeIf { it in 1..pageCount }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(DesignSystemR.string.go_to_page)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter(Char::isDigit).take(6) },
                label = { Text(stringResource(DesignSystemR.string.page_number_range, pageCount)) },
                singleLine = true,
                isError = text.isNotEmpty() && page == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { page?.let(onGo) }),
                modifier = Modifier.focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(onClick = { page?.let(onGo) }, enabled = page != null) {
                Text(stringResource(DesignSystemR.string.go))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(DesignSystemR.string.cancel)) }
        },
    )
}

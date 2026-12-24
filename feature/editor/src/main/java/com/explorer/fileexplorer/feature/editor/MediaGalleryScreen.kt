package com.explorer.fileexplorer.feature.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.annotation.OptIn as AndroidOptIn
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.video.VideoFrameDecoder
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_IMAGE_ZOOM = 5f
private const val DOUBLE_TAP_IMAGE_ZOOM = 2.5f
private const val DETAIL_IMAGE_SIZE = 3072
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private val BAR_COLOR = Color.Black.copy(alpha = 0.55f)

data class MediaGalleryUiState(
    val isLoading: Boolean = true,
    val items: List<File> = emptyList(),
    val initialIndex: Int = 0,
    /** Bumped each time a file is rotated on disk, so its picture reloads. */
    val versions: Map<String, Int> = emptyMap(),
    /** Turns shown on screen only, for formats that can't be saved rotated. */
    val viewRotations: Map<String, Int> = emptyMap(),
)

@HiltViewModel
class MediaGalleryViewModel @Inject constructor() : ViewModel() {
    private val _state = MutableStateFlow(MediaGalleryUiState())
    val state: StateFlow<MediaGalleryUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    private val rotationLock = Mutex()
    private var loadedPath: String? = null

    fun load(path: String) {
        if (loadedPath == path) return
        loadedPath = path
        viewModelScope.launch {
            val file = File(path)
            val items = withContext(Dispatchers.IO) { MediaFiles.galleryItems(file) }
            _state.value = MediaGalleryUiState(
                isLoading = false,
                items = items,
                initialIndex = items.indexOfFirst { it.path == file.path }.coerceAtLeast(0),
            )
        }
    }

    fun rotate(file: File) {
        viewModelScope.launch {
            val result = rotationLock.withLock { withContext(Dispatchers.IO) { ImageRotation.rotateClockwise(file) } }
            when (result) {
                RotationResult.SAVED -> _state.update { it.copy(versions = it.versions + (file.path to (it.versions[file.path] ?: 0) + 1)) }
                RotationResult.VIEW_ONLY, RotationResult.FAILED -> {
                    _state.update { it.copy(viewRotations = it.viewRotations + (file.path to ((it.viewRotations[file.path] ?: 0) + 90) % 360)) }
                    _messages.tryEmit(
                        if (result == RotationResult.VIEW_ONLY) DesignSystemR.string.gallery_rotated_view_only else DesignSystemR.string.gallery_rotate_failed,
                    )
                }
            }
        }
    }

    suspend fun details(file: File): List<MediaDetail> = withContext(Dispatchers.IO) { MediaDetailsReader.read(file) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaGalleryScreen(
    filePath: String,
    onBack: () -> Unit,
    viewModel: MediaGalleryViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    LaunchedEffect(filePath) { viewModel.load(filePath) }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { Toast.makeText(context, context.getString(it), Toast.LENGTH_SHORT).show() }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (state.isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else if (state.items.isEmpty()) {
            Text(
                stringResource(DesignSystemR.string.gallery_no_media),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        } else {
            GalleryPager(state = state, viewModel = viewModel, onBack = onBack)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryPager(state: MediaGalleryUiState, viewModel: MediaGalleryViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = state.initialIndex) { state.items.size }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var zoomedPath by remember { mutableStateOf<String?>(null) }
    var detailsFor by remember { mutableStateOf<File?>(null) }
    val playerState = remember { GalleryPlayerState(context.applicationContext) }
    DisposableEffect(playerState) { onDispose { playerState.release() } }
    LifecycleStartEffect(playerState) { onStopOrDispose { playerState.pause() } }
    SystemBarsVisibility(visible = chromeVisible)

    val current = state.items.getOrNull(pagerState.currentPage)
    val settled = state.items.getOrNull(pagerState.settledPage)
    LaunchedEffect(settled?.path) {
        if (settled != null && MediaFiles.isVideo(settled.name)) {
            val names = withContext(Dispatchers.IO) { settled.parentFile?.list()?.toList().orEmpty() }
            playerState.open(settled, MediaFiles.sidecarSubtitles(settled, names))
        } else {
            playerState.clear()
        }
    }
    LaunchedEffect(playerState.mediaId, chromeVisible) {
        if (playerState.mediaId == null || !chromeVisible) return@LaunchedEffect
        while (true) {
            playerState.refresh()
            delay(250)
        }
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        userScrollEnabled = zoomedPath == null || zoomedPath != current?.path,
        key = { state.items[it].path },
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val file = state.items[page]
        if (MediaFiles.isVideo(file.name)) {
            VideoPage(
                file = file,
                playerState = playerState,
                active = page == pagerState.settledPage && playerState.mediaId == file.path,
                onTap = { chromeVisible = !chromeVisible },
            )
        } else {
            ZoomableImagePage(
                file = file,
                version = state.versions[file.path] ?: 0,
                viewRotation = state.viewRotations[file.path] ?: 0,
                onZoomChanged = { zoomed ->
                    zoomedPath = if (zoomed) file.path else zoomedPath.takeUnless { it == file.path }
                },
                onTap = { chromeVisible = !chromeVisible },
            )
        }
    }

    AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxWidth()) {
        TopAppBar(
            title = {
                Column {
                    Text(current?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(DesignSystemR.string.gallery_position, pagerState.currentPage + 1, state.items.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.75f),
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(DesignSystemR.string.back))
                }
            },
            actions = {
                if (current != null && MediaFiles.isImage(current.name)) {
                    IconButton(onClick = { viewModel.rotate(current) }) {
                        Icon(Icons.Filled.RotateRight, contentDescription = stringResource(DesignSystemR.string.gallery_rotate))
                    }
                }
                if (current != null) {
                    IconButton(onClick = { detailsFor = current }) {
                        Icon(Icons.Filled.Info, contentDescription = stringResource(DesignSystemR.string.details))
                    }
                    IconButton(onClick = {
                        playerState.pause()
                        openWith(context, current)
                    }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(DesignSystemR.string.open_with))
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = BAR_COLOR,
                titleContentColor = Color.White,
                navigationIconContentColor = Color.White,
                actionIconContentColor = Color.White,
            ),
        )
    }

    val showControls = chromeVisible && settled != null && MediaFiles.isVideo(settled.name) && playerState.mediaId == settled.path
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            VideoControls(playerState)
        }
        val error = playerState.error
        if (error != null && settled != null && playerState.mediaId == settled.path) {
            Surface(
                color = BAR_COLOR,
                contentColor = Color.White,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(DesignSystemR.string.gallery_video_error, error))
                    TextButton(onClick = { openWith(context, settled) }) {
                        Text(stringResource(DesignSystemR.string.open_with), color = Color.White)
                    }
                }
            }
        }
    }

    detailsFor?.let { file ->
        MediaDetailsSheet(
            file = file,
            version = state.versions[file.path] ?: 0,
            load = viewModel::details,
            onDismiss = { detailsFor = null },
        )
    }
}

/** Pinch and double-tap zoom for one photo. Offsets are in screen pixels around the page center. */
@Stable
internal class MediaZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var container = Size.Zero
    private var content = Size.Zero

    val isZoomed: Boolean get() = scale > 1.01f

    fun setBounds(containerSize: Size, contentSize: Size) {
        container = containerSize
        content = contentSize
        offset = clamp(offset)
    }

    fun transform(zoomChange: Float, pan: Offset, centroid: Offset) {
        val newScale = (scale * zoomChange).coerceIn(1f, MAX_IMAGE_ZOOM)
        val factor = newScale / scale
        val center = Offset(container.width / 2f, container.height / 2f)
        val wanted = (centroid - center) - (centroid - center - offset) * factor + pan
        scale = newScale
        offset = if (isZoomed) clamp(wanted) else Offset.Zero
        if (!isZoomed) scale = 1f
    }

    fun toggle(tap: Offset) {
        if (isZoomed) {
            scale = 1f
            offset = Offset.Zero
            return
        }
        scale = DOUBLE_TAP_IMAGE_ZOOM
        val center = Offset(container.width / 2f, container.height / 2f)
        offset = clamp((tap - center) * (1f - scale))
    }

    private fun clamp(value: Offset): Offset {
        val bounds = if (content.width > 0f && content.height > 0f) content else container
        val maxX = ((bounds.width * scale - container.width) / 2f).coerceAtLeast(0f)
        val maxY = ((bounds.height * scale - container.height) / 2f).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }
}

@Composable
private fun ZoomableImagePage(
    file: File,
    version: Int,
    viewRotation: Int,
    onZoomChanged: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    val zoom = remember(file.path, version) { MediaZoomState() }
    var imageSize by remember(file.path, version) { mutableStateOf(Size.Zero) }
    var screenKey by remember(file.path, version) { mutableStateOf<MemoryCache.Key?>(null) }
    var failed by remember(file.path, version) { mutableStateOf(false) }
    val zoomed = zoom.isZoomed
    LaunchedEffect(zoomed) { onZoomChanged(zoomed) }
    DisposableEffect(file.path) { onDispose { onZoomChanged(false) } }

    val extension = file.extension.lowercase()
    val animated = extension == "gif" || (extension == "webp" && Build.VERSION.SDK_INT >= 28)
    val wantDetail by remember(zoom) { derivedStateOf { zoom.scale > 1.5f } }
    val detail = wantDetail && !animated && screenKey != null
    val request = remember(file.path, version, detail) {
        ImageRequest.Builder(context)
            .data(file)
            .memoryCacheKeyExtra("rotation", version.toString())
            .apply {
                if (detail) {
                    size(DETAIL_IMAGE_SIZE)
                    precision(Precision.INEXACT)
                    memoryCacheKeyExtra("detail", "1")
                    placeholderMemoryCacheKey(screenKey)
                }
                if (extension == "gif") {
                    decoderFactory(if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
                } else if (animated) {
                    decoderFactory(AnimatedImageDecoder.Factory())
                }
            }
            .build()
    }
    val turn by animateFloatAsState(targetValue = viewRotation.toFloat(), label = "viewRotation")

    BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
        val container = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val fitted = fittedSize(imageSize, container)
        val quarterTurn = (viewRotation / 90) % 2 != 0
        val turnFit = if (quarterTurn && fitted.width > 0f && fitted.height > 0f) {
            min(container.width / fitted.height, container.height / fitted.width)
        } else {
            1f
        }
        val bounds = if (quarterTurn) Size(fitted.height * turnFit, fitted.width * turnFit) else fitted
        SideEffect { zoom.setBounds(container, bounds) }

        AsyncImage(
            model = request,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onSuccess = { success ->
                failed = false
                imageSize = Size(success.result.image.width.toFloat(), success.result.image.height.toFloat())
                if (!detail) screenKey = success.result.memoryCacheKey
            },
            onError = { failed = true },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(zoom) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2 || zoom.isZoomed) {
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (centroid != Offset.Unspecified) {
                                    zoom.transform(
                                        zoomChange = if (pressed >= 2) event.calculateZoom() else 1f,
                                        pan = event.calculatePan(),
                                        centroid = centroid,
                                    )
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(zoom) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = { zoom.toggle(it) })
                }
                .graphicsLayer {
                    scaleX = zoom.scale * turnFit
                    scaleY = zoom.scale * turnFit
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                    rotationZ = turn
                },
        )
        if (failed) {
            Text(
                stringResource(DesignSystemR.string.gallery_image_error),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
    }
}

private fun fittedSize(image: Size, container: Size): Size {
    if (image.width <= 0f || image.height <= 0f || container.width <= 0f || container.height <= 0f) return Size.Zero
    val scale = min(container.width / image.width, container.height / image.height)
    return Size(image.width * scale, image.height * scale)
}

@AndroidOptIn(UnstableApi::class)
@Composable
private fun VideoPage(file: File, playerState: GalleryPlayerState, active: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    val thumbnail = remember(file.path) {
        ImageRequest.Builder(context).data(file).decoderFactory(VideoFrameDecoder.Factory()).build()
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (!(active && playerState.firstFrameShown)) {
            AsyncImage(
                model = thumbnail,
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (active) {
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setKeepContentOnPlayerReset(false)
                        player = playerState.player
                    }
                },
                update = { view -> view.keepScreenOn = playerState.isPlaying },
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Surface(
                shape = CircleShape,
                color = BAR_COLOR,
                contentColor = Color.White,
                modifier = Modifier.align(Alignment.Center).size(64.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.padding(12.dp))
            }
        }
        // Taps toggle the bars; drags fall through to the pager.
        Box(modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) })
    }
}

@Composable
private fun VideoControls(state: GalleryPlayerState) {
    Surface(color = BAR_COLOR, contentColor = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            var dragging by remember { mutableStateOf<Float?>(null) }
            val duration = state.duration.toFloat().coerceAtLeast(1f)
            Slider(
                value = (dragging ?: state.position.toFloat()).coerceIn(0f, duration),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { state.seekTo(it.toLong()) }
                    dragging = null
                },
                valueRange = 0f..duration,
                enabled = state.duration > 0,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                ),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = state::togglePlay) {
                    when {
                        state.isPlaying -> Icon(Icons.Filled.Pause, contentDescription = stringResource(DesignSystemR.string.pause))
                        state.ended -> Icon(Icons.Filled.Replay, contentDescription = stringResource(DesignSystemR.string.gallery_replay))
                        else -> Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(DesignSystemR.string.gallery_play))
                    }
                }
                val shownPosition = dragging?.toLong() ?: state.position
                Text(
                    "${MediaDetailText.duration(shownPosition)} / ${MediaDetailText.duration(state.duration)}",
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.weight(1f))
                SpeedMenu(state)
                TrackMenu(
                    state = state,
                    trackType = C.TRACK_TYPE_AUDIO,
                    icon = { Icon(Icons.Filled.Audiotrack, contentDescription = stringResource(DesignSystemR.string.gallery_audio_track)) },
                    showWhen = { it.size > 1 },
                )
                TrackMenu(
                    state = state,
                    trackType = C.TRACK_TYPE_TEXT,
                    icon = { Icon(Icons.Filled.ClosedCaption, contentDescription = stringResource(DesignSystemR.string.gallery_subtitles)) },
                    showWhen = { it.isNotEmpty() },
                )
            }
        }
    }
}

@Composable
private fun SpeedMenu(state: GalleryPlayerState) {
    var open by remember { mutableStateOf(false) }
    val check: @Composable () -> Unit = { Text(Char(0x2713).toString()) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(MediaDetailText.speed(state.speed), color = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                stringResource(DesignSystemR.string.gallery_speed),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SPEEDS.forEach { speed ->
                DropdownMenuItem(
                    text = { Text(MediaDetailText.speed(speed)) },
                    onClick = {
                        state.setPlaybackSpeed(speed)
                        open = false
                    },
                    trailingIcon = if (speed == state.speed) check else null,
                )
            }
        }
    }
}

@Composable
private fun TrackMenu(
    state: GalleryPlayerState,
    trackType: Int,
    icon: @Composable () -> Unit,
    showWhen: (List<TrackOption>) -> Boolean,
) {
    val options = remember(state.tracks, trackType) { state.options(trackType) }
    if (!showWhen(options)) return
    var open by remember { mutableStateOf(false) }
    val check: @Composable () -> Unit = { Text(Char(0x2713).toString()) }
    Box {
        IconButton(onClick = { open = true }, content = icon)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (trackType == C.TRACK_TYPE_TEXT) {
                DropdownMenuItem(
                    text = { Text(stringResource(DesignSystemR.string.gallery_subtitles_off)) },
                    onClick = {
                        state.turnOffSubtitles()
                        open = false
                    },
                    trailingIcon = if (state.subtitlesOff || options.none { it.selected }) check else null,
                )
            }
            options.forEachIndexed { number, option ->
                val name = option.displayName() ?: stringResource(DesignSystemR.string.gallery_track_number, number + 1)
                val channels = if (trackType == C.TRACK_TYPE_AUDIO && option.channels > 0) {
                    " " + stringResource(DesignSystemR.string.gallery_channels, option.channels)
                } else {
                    ""
                }
                DropdownMenuItem(
                    text = { Text(name + channels) },
                    onClick = {
                        state.select(option)
                        open = false
                    },
                    trailingIcon = if (option.selected && !(trackType == C.TRACK_TYPE_TEXT && state.subtitlesOff)) check else null,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaDetailsSheet(
    file: File,
    version: Int,
    load: suspend (File) -> List<MediaDetail>,
    onDismiss: () -> Unit,
) {
    val details by produceState<List<MediaDetail>?>(initialValue = null, file.path, version) { value = load(file) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(DesignSystemR.string.details),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        val rows = details
        if (rows == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
                items(rows) { row -> DetailRow(row.label, row.value) }
            }
        }
    }
}

@Composable
private fun DetailRow(@StringRes label: Int, value: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Hides the status and navigation bars while the gallery's own bars are hidden. */
@Composable
private fun SystemBarsVisibility(visible: Boolean) {
    val view = LocalView.current
    val window = remember(view) { view.context.findActivity()?.window }
    DisposableEffect(window, visible) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) controller?.show(WindowInsetsCompat.Type.systemBars()) else controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

private fun openWith(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(view, context.getString(DesignSystemR.string.open_with)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (error: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(DesignSystemR.string.no_app_found), Toast.LENGTH_SHORT).show()
    } catch (error: IllegalArgumentException) {
        Toast.makeText(context, context.getString(DesignSystemR.string.no_app_found), Toast.LENGTH_SHORT).show()
    }
}

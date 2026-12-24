package com.explorer.fileexplorer.feature.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR

private const val MAX_PDF_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private val MATCH_COLOR = Color(0x66FFD54F)
private val CURRENT_MATCH_COLOR = Color(0x99FF9800)

/** Pinch zoom for the page list: the list scrolls pages, this scales and pans what it draws. */
@Stable
internal class PdfZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set

    val isZoomed: Boolean get() = scale > 1.01f

    /** Applies a pinch or drag, keeping the content under [centroid] in place. Returns vertical drag the list should scroll. */
    fun transform(zoomChange: Float, pan: Offset, centroid: Offset, width: Float, height: Float): Float {
        val newScale = (scale * zoomChange).coerceIn(1f, MAX_PDF_ZOOM)
        val factor = newScale / scale
        val centerX = width / 2f
        val centerY = height / 2f
        val wantedX = (centroid.x - centerX) - (centroid.x - centerX - offsetX) * factor + pan.x
        val wantedY = (centroid.y - centerY) - (centroid.y - centerY - offsetY) * factor + pan.y
        scale = newScale
        if (!isZoomed) {
            reset()
            return -pan.y
        }
        val maxX = (scale - 1f) * width / 2f
        val maxY = (scale - 1f) * height / 2f
        offsetX = wantedX.coerceIn(-maxX, maxX)
        val clampedY = wantedY.coerceIn(-maxY, maxY)
        val overflow = wantedY - clampedY
        offsetY = clampedY
        return -overflow / scale
    }

    fun toggle(tap: Offset, width: Float, height: Float) {
        if (isZoomed) {
            reset()
            return
        }
        scale = DOUBLE_TAP_ZOOM
        val maxX = (scale - 1f) * width / 2f
        val maxY = (scale - 1f) * height / 2f
        offsetX = ((tap.x - width / 2f) * (1f - scale)).coerceIn(-maxX, maxX)
        offsetY = ((tap.y - height / 2f) * (1f - scale)).coerceIn(-maxY, maxY)
    }

    private fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }
}

@Composable
internal fun PdfReader(
    pageCount: Int,
    search: PdfSearchState,
    listState: LazyListState,
    aspect: (Int) -> Float,
    cached: (Int) -> Bitmap?,
    render: suspend (Int, Int) -> Bitmap?,
    onPageIndicatorClick: () -> Unit,
) {
    val zoom = remember { PdfZoomState() }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val renderScale by remember {
            derivedStateOf {
                when {
                    zoom.scale > 3f -> 3
                    zoom.scale > 1.5f -> 2
                    else -> 1
                }
            }
        }
        val matchesByPage = remember(search.matches) { search.matches.groupBy(PdfMatch::page) }
        val currentMatch = search.matches.getOrNull(search.current)

        LazyColumn(
            state = listState,
            userScrollEnabled = !zoom.isZoomed,
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(width, height) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2 || zoom.isZoomed) {
                                val scroll = zoom.transform(
                                    zoomChange = if (pressed >= 2) event.calculateZoom() else 1f,
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = true),
                                    width = width,
                                    height = height,
                                )
                                if (zoom.isZoomed && scroll != 0f) listState.dispatchRawDelta(scroll)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(width, height) {
                    detectTapGestures(onDoubleTap = { tap -> zoom.toggle(tap, width, height) })
                }
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offsetX
                    translationY = zoom.offsetY
                },
        ) {
            items(count = pageCount, key = { it }) { index ->
                PdfPage(
                    index = index,
                    targetWidth = (width * renderScale).toInt(),
                    aspect = aspect,
                    cached = cached,
                    render = render,
                    matches = matchesByPage[index].orEmpty(),
                    currentMatch = currentMatch,
                )
            }
        }

        val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }
        Surface(
            onClick = onPageIndicatorClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        ) {
            Text(
                stringResource(DesignSystemR.string.pdf_page_count, currentPage, pageCount),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun PdfPage(
    index: Int,
    targetWidth: Int,
    aspect: (Int) -> Float,
    cached: (Int) -> Bitmap?,
    render: suspend (Int, Int) -> Bitmap?,
    matches: List<PdfMatch>,
    currentMatch: PdfMatch?,
) {
    val bitmap by produceState(initialValue = cached(index), index, targetWidth) {
        render(index, targetWidth)?.let { value = it }
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    val ratio = bitmap?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: (1f / aspect(index).coerceAtLeast(0.05f))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .aspectRatio(ratio)
            .background(Color.White),
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = stringResource(DesignSystemR.string.pdf_page, index + 1),
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (matches.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                matches.forEach { match ->
                    val color = if (match == currentMatch) CURRENT_MATCH_COLOR else MATCH_COLOR
                    match.boxes.forEach { box ->
                        drawRect(
                            color = color,
                            topLeft = Offset(box.left * size.width, box.top * size.height),
                            size = Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height),
                        )
                    }
                }
            }
        }
    }
}

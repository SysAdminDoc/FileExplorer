package com.explorer.fileexplorer.feature.editor

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SLIDE_TEXT_COLOR = Color(0xFF202124)
private val SLIDE_GRID_COLOR = Color(0xFFBDBDBD)
private const val POINTS_PER_INDENT = 27f

internal fun List<TextSpan>.toAnnotatedString(fontSize: ((Float) -> TextUnit)? = null): AnnotatedString = buildAnnotatedString {
    this@toAnnotatedString.forEach { span ->
        val size = span.sizePt?.let { points -> fontSize?.invoke(points) } ?: TextUnit.Unspecified
        withStyle(
            SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                textDecoration = if (span.underline) TextDecoration.Underline else null,
                fontSize = size,
            ),
        ) {
            append(span.text)
        }
    }
}

@Composable
internal fun EmptyPreviewMessage(message: String) {
    Text(message, modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------------------------------------------------------------- Text documents

@Composable
internal fun TextDocumentContent(document: DocumentPreviewData, filePath: String) {
    val blocks = document.blocks
    if (blocks.isEmpty()) {
        EmptyPreviewMessage(stringResource(DesignSystemR.string.document_no_text))
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(blocks) { block ->
            when (block) {
                is DocBlock.Heading -> SelectionContainer {
                    Text(
                        block.spans.toAnnotatedString(),
                        style = headingStyle(block.level),
                        modifier = Modifier.semantics { heading() },
                    )
                }
                is DocBlock.Paragraph -> SelectionContainer {
                    val marker = block.listMarker
                    if (marker == null) {
                        Text(block.spans.toAnnotatedString(), style = MaterialTheme.typography.bodyLarge)
                    } else {
                        Row(modifier = Modifier.padding(start = (16 * block.listLevel).dp)) {
                            Text(marker, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(32.dp))
                            Text(block.spans.toAnnotatedString(), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                is DocBlock.Table -> TableGrid(block.rows)
                is DocBlock.Image -> PackageImage(
                    filePath = filePath,
                    entry = block.entry,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                )
            }
        }
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> MaterialTheme.typography.headlineSmall
    2 -> MaterialTheme.typography.titleLarge
    3 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleSmall
}

@Composable
private fun TableGrid(rows: List<List<String>>) {
    val columns = rows.maxOfOrNull { it.size } ?: return
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    SelectionContainer {
        Column(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .border(1.dp, lineColor),
        ) {
            rows.forEach { row ->
                Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                    repeat(columns) { column ->
                        Text(
                            row.getOrElse(column) { "" },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .width(150.dp)
                                .fillMaxHeight()
                                .border(0.5.dp, lineColor)
                                .padding(8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageImage(filePath: String, entry: String, contentScale: ContentScale, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(initialValue = null, filePath, entry) {
        value = withContext(Dispatchers.IO) { decodePackageImage(filePath, entry) }
    }
    image?.let {
        Image(
            bitmap = it,
            contentDescription = stringResource(DesignSystemR.string.embedded_image),
            contentScale = contentScale,
            modifier = modifier,
        )
    }
}

private fun decodePackageImage(filePath: String, entry: String, maxDimension: Int = 1600): ImageBitmap? = try {
    val bytes = DocumentPreviewParser.readPackageEntry(filePath, entry)
    if (bytes == null) {
        null
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }
    }
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

// ---------------------------------------------------------------- Spreadsheets

@Composable
internal fun SpreadsheetContent(document: DocumentPreviewData) {
    val sheets = document.sheets
    var selected by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        if (sheets.size > 1) {
            PrimaryScrollableTabRow(selectedTabIndex = selected.coerceIn(0, sheets.lastIndex), edgePadding = 8.dp) {
                sheets.forEachIndexed { index, sheet ->
                    Tab(
                        selected = index == selected,
                        onClick = { selected = index },
                        text = { Text(sheet.name.ifBlank { (index + 1).toString() }, maxLines = 1) },
                    )
                }
            }
        }
        val sheet = sheets.getOrNull(selected)
        if (sheet == null || sheet.rows.isEmpty()) {
            EmptyPreviewMessage(stringResource(DesignSystemR.string.spreadsheet_no_cells))
        } else {
            SheetGrid(sheet)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SheetGrid(sheet: Sheet) {
    val columns = sheet.rows.maxOf { it.cells.size }.coerceAtLeast(1)
    val horizontal = rememberScrollState()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val headerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        stickyHeader {
            Row(modifier = Modifier.background(headerColor)) {
                HeaderCell("", Modifier.width(52.dp), lineColor)
                Row(modifier = Modifier.horizontalScroll(horizontal)) {
                    repeat(columns) { column ->
                        HeaderCell(SpreadsheetValues.columnName(column), Modifier.width(132.dp), lineColor)
                    }
                }
            }
        }
        items(sheet.rows, key = { it.number }) { row ->
            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                HeaderCell(row.number.toString(), Modifier.width(52.dp).background(headerColor).fillMaxHeight(), lineColor)
                Row(modifier = Modifier.horizontalScroll(horizontal).height(IntrinsicSize.Min)) {
                    repeat(columns) { column ->
                        Text(
                            row.cells.getOrElse(column) { "" },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(132.dp)
                                .fillMaxHeight()
                                .border(0.5.dp, lineColor)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier, lineColor: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = modifier.border(0.5.dp, lineColor).padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

// ---------------------------------------------------------------- Presentations

@Composable
internal fun PresentationContent(document: DocumentPreviewData, filePath: String) {
    val slides = document.slides
    if (slides.isEmpty()) {
        EmptyPreviewMessage(stringResource(DesignSystemR.string.presentation_no_slides))
        return
    }
    val pager = rememberPagerState { slides.size }
    val scope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        HorizontalPager(
            state = pager,
            key = { slides[it].number },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                SlideView(slides[page], document.slideAspectRatio, document.slideWidthPt, filePath)
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                enabled = pager.currentPage > 0,
            ) {
                Icon(Icons.Filled.ChevronLeft, stringResource(DesignSystemR.string.previous_slide))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(DesignSystemR.string.slide_count, pager.currentPage + 1, slides.size),
                    style = MaterialTheme.typography.labelLarge,
                )
                val title = slides.getOrNull(pager.currentPage)?.title.orEmpty()
                if (title.isNotBlank()) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                enabled = pager.currentPage < slides.lastIndex,
            ) {
                Icon(Icons.Filled.ChevronRight, stringResource(DesignSystemR.string.next_slide))
            }
        }
    }
}

@Composable
private fun SlideView(slide: Slide, aspectRatio: Float, slideWidthPt: Float, filePath: String) {
    Surface(
        color = Color.White,
        shadowElevation = 4.dp,
        modifier = Modifier.aspectRatio(aspectRatio.coerceIn(0.2f, 5f)),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val pixelsPerPoint = widthPx / slideWidthPt.coerceAtLeast(1f)
            val density = LocalDensity.current
            slide.elements.forEach { element ->
                val x = (element.x * widthPx).roundToInt()
                val y = (element.y * heightPx).roundToInt()
                val width = with(density) { (element.width * widthPx).coerceAtLeast(1f).toDp() }
                val height = with(density) { (element.height * heightPx).coerceAtLeast(1f).toDp() }
                Box(modifier = Modifier.offset { IntOffset(x, y) }.size(width, height)) {
                    when {
                        element.imageEntry != null -> PackageImage(
                            filePath = filePath,
                            entry = element.imageEntry,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                        element.table.isNotEmpty() -> SlideTable(element.table, pixelsPerPoint, density)
                        else -> SlideText(element, pixelsPerPoint, density)
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideText(element: SlideElement, pixelsPerPoint: Float, density: Density) {
    val fontSize: (Float) -> TextUnit = { points -> with(density) { (points * pixelsPerPoint).toSp() } }
    Column(
        verticalArrangement = if (element.isTitle) Arrangement.Center else Arrangement.Top,
        modifier = Modifier
            .fillMaxSize()
            .wrapContentHeight(align = if (element.isTitle) Alignment.CenterVertically else Alignment.Top, unbounded = true)
            .padding(horizontal = with(density) { (7f * pixelsPerPoint).toDp() }),
    ) {
        element.paragraphs.forEach { paragraph ->
            val fallbackSize = fontSize(paragraph.spans.firstOrNull()?.sizePt ?: element.defaultSizePt)
            val text = paragraph.spans.toAnnotatedString(fontSize)
            val indent = with(density) { (paragraph.level * POINTS_PER_INDENT * pixelsPerPoint).toDp() }
            Row(modifier = Modifier.padding(start = indent)) {
                if (paragraph.bullet) {
                    Text(
                        bullet(paragraph.level) + " ",
                        color = SLIDE_TEXT_COLOR,
                        fontSize = fallbackSize,
                    )
                }
                Text(
                    if (text.isEmpty()) AnnotatedString(" ") else text,
                    color = SLIDE_TEXT_COLOR,
                    fontSize = fallbackSize,
                    lineHeight = fallbackSize * 1.15f,
                )
            }
        }
    }
}

@Composable
private fun SlideTable(rows: List<List<String>>, pixelsPerPoint: Float, density: Density) {
    val columns = rows.maxOfOrNull { it.size } ?: return
    val fontSize = with(density) { (14f * pixelsPerPoint).toSp() }
    Column(modifier = Modifier.fillMaxSize().border(1.dp, SLIDE_GRID_COLOR)) {
        rows.forEach { row ->
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                repeat(columns) { column ->
                    Text(
                        row.getOrElse(column) { "" },
                        color = SLIDE_TEXT_COLOR,
                        fontSize = fontSize,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .border(0.5.dp, SLIDE_GRID_COLOR)
                            .padding(2.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- EPUB

@Composable
internal fun EpubPreviewContent(document: DocumentPreviewData) {
    val chapters = document.epubChapters
    if (chapters.isEmpty()) {
        EmptyPreviewMessage(stringResource(DesignSystemR.string.epub_no_text))
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        document.title.takeIf(String::isNotBlank)?.let { title ->
            item {
                Text(title, style = MaterialTheme.typography.headlineSmall)
            }
        }
        chapters.forEach { chapter ->
            item {
                Text(chapter.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            items(chapter.paragraphs) { paragraph ->
                Text(paragraph, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

package com.explorer.fileexplorer.feature.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import java.io.Closeable
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One match of a text search, with its highlight boxes as fractions of the page size. */
data class PdfMatch(
    val page: Int,
    val boxes: List<RectF>,
)

/**
 * An open PDF. PdfRenderer allows one open page at a time and isn't thread safe,
 * so every call goes through one lock.
 */
internal class PdfSession(private val file: File) : Closeable {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = try {
        PdfRenderer(descriptor)
    } catch (error: SecurityException) {
        descriptor.close()
        throw ProtectedDocumentException()
    } catch (error: Exception) {
        descriptor.close()
        throw error
    }
    private val lock = Mutex()
    private val aspects = java.util.concurrent.ConcurrentHashMap<Int, Float>()
    private val cache = object : LruCache<Int, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    private var closed = false

    val pageCount: Int = renderer.pageCount

    /** Height divided by width for a page, read once and remembered. */
    suspend fun aspect(index: Int): Float = lock.withLock {
        aspects[index] ?: run {
            check(!closed) { "PDF is closed" }
            renderer.openPage(index).use { page -> (page.height.toFloat() / page.width.coerceAtLeast(1)).also { aspects[index] = it } }
        }
    }

    fun cachedAspect(index: Int): Float? = aspects[index]

    fun cached(index: Int): Bitmap? = cache.get(index)

    /** Renders a page [targetWidth] pixels wide, reusing the cached copy when it's at least that sharp. */
    suspend fun render(index: Int, targetWidth: Int): Bitmap = lock.withLock {
        check(!closed) { "PDF is closed" }
        cache.get(index)?.takeIf { it.width >= targetWidth * 0.95f }?.let { return@withLock it }
        renderer.openPage(index).use { page ->
            aspects[index] = page.height.toFloat() / page.width.coerceAtLeast(1)
            var scale = targetWidth.toFloat() / page.width.coerceAtLeast(1)
            val pixels = page.width * scale * page.height * scale
            if (pixels > MAX_PIXELS) scale *= kotlin.math.sqrt(MAX_PIXELS / pixels)
            val width = (page.width * scale).roundToInt().coerceAtLeast(1)
            val height = (page.height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            cache.put(index, bitmap)
            bitmap
        }
    }

    /** Whether this Android version can search PDF text. */
    val canSearch: Boolean
        get() = Build.VERSION.SDK_INT >= 35 ||
            (Build.VERSION.SDK_INT >= 31 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13)

    suspend fun search(index: Int, query: String): List<PdfMatch> = lock.withLock {
        check(!closed) { "PDF is closed" }
        when {
            Build.VERSION.SDK_INT >= 35 -> searchPlatform(index, query)
            canSearch -> searchPreV(index, query)
            else -> emptyList()
        }
    }

    @RequiresApi(35)
    private fun searchPlatform(index: Int, query: String): List<PdfMatch> =
        renderer.openPage(index).use { page ->
            page.searchText(query).map { match -> PdfMatch(index, match.bounds.map { it.normalized(page.width, page.height) }) }
        }

    private var preV: Pair<ParcelFileDescriptor, PdfRendererPreV>? = null

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    private fun searchPreV(index: Int, query: String): List<PdfMatch> {
        val renderer = preV?.second ?: run {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val opened = try {
                PdfRendererPreV(descriptor)
            } catch (error: Exception) {
                descriptor.close()
                throw error
            }
            preV = descriptor to opened
            opened
        }
        return renderer.openPage(index).use { page ->
            page.searchText(query).map { match -> PdfMatch(index, match.bounds.map { it.normalized(page.width, page.height) }) }
        }
    }

    private fun RectF.normalized(width: Int, height: Int) = RectF(
        left / width.coerceAtLeast(1),
        top / height.coerceAtLeast(1),
        right / width.coerceAtLeast(1),
        bottom / height.coerceAtLeast(1),
    )

    override fun close() {
        if (!lock.tryLock()) {
            closeLater()
            return
        }
        try {
            closeNow()
        } finally {
            lock.unlock()
        }
    }

    private fun closeLater() {
        Thread({
            kotlinx.coroutines.runBlocking { lock.withLock { closeNow() } }
        }, "pdf-session-close").start()
    }

    private fun closeNow() {
        if (closed) return
        closed = true
        cache.evictAll()
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        preV?.let { (descriptor, renderer) ->
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
        preV = null
    }

    companion object {
        private const val CACHE_BYTES = 48 * 1024 * 1024
        private const val MAX_PIXELS = 12_000_000f
    }
}

package com.explorer.fileexplorer.feature.editor

import com.explorer.fileexplorer.core.model.BuiltInViewers
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class SubtitleFormat { SRT, VTT, SSA, TTML }

data class SidecarSubtitle(
    val fileName: String,
    val format: SubtitleFormat,
    val language: String?,
)

/** File rules for the media gallery: what counts as media, sibling order and sidecar subtitles. */
object MediaFiles {
    val imageExtensions = BuiltInViewers.IMAGE_EXTENSIONS
    val videoExtensions = BuiltInViewers.VIDEO_EXTENSIONS
    private val subtitleExtensions = mapOf(
        "srt" to SubtitleFormat.SRT,
        "vtt" to SubtitleFormat.VTT,
        "ass" to SubtitleFormat.SSA,
        "ssa" to SubtitleFormat.SSA,
        "ttml" to SubtitleFormat.TTML,
        "dfxp" to SubtitleFormat.TTML,
    )
    private val LANGUAGE = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?")

    fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in imageExtensions

    fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in videoExtensions

    fun isGalleryMedia(name: String) = isImage(name) || isVideo(name)

    /**
     * The photos and videos next to [file], in natural name order, always including [file] itself.
     * Hidden files only show up when the opened file is hidden too.
     */
    fun galleryItems(file: File): List<File> {
        val includeHidden = file.name.startsWith(".")
        val siblings = file.parentFile?.listFiles()?.filter { sibling ->
            sibling.isFile && isGalleryMedia(sibling.name) && (includeHidden || !sibling.name.startsWith("."))
        }.orEmpty()
        val withSelf = if (siblings.any { it.path == file.path }) siblings else siblings + file
        return withSelf.sortedWith(compareBy(naturalOrder) { it.name })
    }

    /** Case-insensitive order that sorts "IMG_2" before "IMG_10". */
    val naturalOrder: Comparator<String> = Comparator { left, right ->
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val a = left[i]
            val b = right[j]
            if (a.isDigit() && b.isDigit()) {
                val startA = i
                val startB = j
                while (i < left.length && left[i].isDigit()) i++
                while (j < right.length && right[j].isDigit()) j++
                val numberA = left.substring(startA, i).trimStart('0')
                val numberB = right.substring(startB, j).trimStart('0')
                if (numberA.length != numberB.length) return@Comparator numberA.length - numberB.length
                val compared = numberA.compareTo(numberB)
                if (compared != 0) return@Comparator compared
            } else {
                val compared = a.lowercaseChar().compareTo(b.lowercaseChar())
                if (compared != 0) return@Comparator compared
                i++
                j++
            }
        }
        val remaining = (left.length - i) - (right.length - j)
        if (remaining != 0) remaining else left.compareTo(right)
    }

    /**
     * Subtitle files that belong to [video]: same base name, then an optional language tag,
     * like "Movie.srt", "Movie.en.srt" or "Movie.pt-BR.forced.vtt".
     */
    fun sidecarSubtitles(video: File, siblingNames: List<String>): List<SidecarSubtitle> {
        val base = video.name.substringBeforeLast('.')
        return siblingNames.mapNotNull { name ->
            val format = subtitleExtensions[name.substringAfterLast('.', "").lowercase()] ?: return@mapNotNull null
            val stem = name.substringBeforeLast('.')
            if (!stem.startsWith(base, ignoreCase = true)) return@mapNotNull null
            val rest = stem.substring(base.length)
            if (rest.isNotEmpty() && !rest.startsWith(".") && !rest.startsWith("_") && !rest.startsWith("-")) return@mapNotNull null
            val language = rest.trimStart('.', '_', '-').split('.').firstOrNull()?.takeIf { LANGUAGE.matches(it) }
            SidecarSubtitle(name, format, language)
        }.sortedWith(compareBy({ it.language != null }, { it.fileName.lowercase() }))
    }

    /**
     * Which of [subtitles] starts switched on: one in the device's language, else one with no
     * language tag, else the first. -1 when there are none.
     */
    fun defaultSubtitleIndex(subtitles: List<SidecarSubtitle>, deviceLanguage: String): Int {
        if (subtitles.isEmpty()) return -1
        val matching = subtitles.indexOfFirst { it.language?.substringBefore('-').equals(deviceLanguage, ignoreCase = true) }
        if (matching >= 0) return matching
        val untagged = subtitles.indexOfFirst { it.language == null }
        return if (untagged >= 0) untagged else 0
    }
}

/** Plain text for photo and video details. */
object MediaDetailText {
    fun exposure(seconds: Double): String {
        if (seconds <= 0) return ""
        if (seconds >= 1) return "${trim(seconds)} s"
        return "1/${(1 / seconds).roundToLong()} s"
    }

    fun aperture(fNumber: Double): String = if (fNumber > 0) "f/${trim(fNumber)}" else ""

    fun focalLength(millimeters: Double): String = if (millimeters > 0) "${trim(millimeters)} mm" else ""

    fun coordinates(latitude: Double, longitude: Double): String = String.format(Locale.US, "%.5f, %.5f", latitude, longitude)

    fun duration(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1000).coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun dimensions(width: Int, height: Int): String = if (width > 0 && height > 0) "$width × $height" else ""

    /** Decimal units, the way Android's own file sizes read. */
    fun size(bytes: Long): String {
        if (bytes < 1000) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes / 1000.0
        var unit = 0
        while (value >= 1000 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        return String.format(Locale.US, if (value < 10) "%.2f %s" else if (value < 100) "%.1f %s" else "%.0f %s", value, units[unit])
    }

    fun bitrate(bitsPerSecond: Long): String = when {
        bitsPerSecond <= 0 -> ""
        bitsPerSecond >= 1_000_000 -> String.format(Locale.US, "%.1f Mbps", bitsPerSecond / 1_000_000.0)
        else -> "${(bitsPerSecond / 1000.0).roundToLong()} kbps"
    }

    fun speed(speed: Float): String = "${trim(speed.toDouble(), 100)}x"

    /** Video files store places as ISO 6709, like "+37.4219-122.0840/". */
    fun iso6709(value: String?): Pair<Double, Double>? {
        val match = ISO_6709.find(value ?: return null) ?: return null
        val latitude = match.groupValues[1].toDoubleOrNull() ?: return null
        val longitude = match.groupValues[2].toDoubleOrNull() ?: return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return latitude to longitude
    }

    private val ISO_6709 = Regex("^([+-][0-9]+(?:\\.[0-9]+)?)([+-][0-9]+(?:\\.[0-9]+)?)")

    /** EXIF writes dates as "2024:05:01 13:45:10"; show them as "2024-05-01 13:45:10". */
    fun exifDate(value: String?): String {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.length >= 10 && trimmed[4] == ':' && trimmed[7] == ':') {
            return trimmed.substring(0, 4) + "-" + trimmed.substring(5, 7) + "-" + trimmed.substring(8)
        }
        return trimmed
    }

    fun camera(make: String?, model: String?): String {
        val cleanMake = make?.trim().orEmpty()
        val cleanModel = model?.trim().orEmpty()
        return when {
            cleanModel.isEmpty() -> cleanMake
            cleanMake.isEmpty() || cleanModel.startsWith(cleanMake, ignoreCase = true) -> cleanModel
            else -> "$cleanMake $cleanModel"
        }
    }

    private fun trim(value: Double, precision: Int = 10): String {
        val rounded = (value * precision).roundToLong() / precision.toDouble()
        return if (abs(rounded - rounded.toLong()) < 1e-9) rounded.toLong().toString() else rounded.toString()
    }
}

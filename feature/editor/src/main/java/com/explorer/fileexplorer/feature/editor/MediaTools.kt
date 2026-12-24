package com.explorer.fileexplorer.feature.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.annotation.StringRes
import androidx.exifinterface.media.ExifInterface
import com.explorer.fileexplorer.core.designsystem.R as DesignSystemR
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.DateFormat
import java.util.Date

data class MediaDetail(@param:StringRes val label: Int, val value: String)

internal enum class RotationResult { SAVED, VIEW_ONLY, FAILED }

/** Turns a photo a quarter turn clockwise on disk, when its format allows it without losing quality. */
internal object ImageRotation {
    private const val MAX_REENCODE_PIXELS = 40_000_000L

    fun rotateClockwise(file: File): RotationResult {
        val extension = file.extension.lowercase()
        return when {
            extension == "jpg" || extension == "jpeg" -> rotateJpeg(file)
            extension == "png" -> reencode(file, Bitmap.CompressFormat.PNG)
            extension == "webp" && Build.VERSION.SDK_INT >= 30 && !isAnimatedWebp(file) -> reencode(file, Bitmap.CompressFormat.WEBP_LOSSLESS)
            else -> RotationResult.VIEW_ONLY
        }
    }

    /** JPEGs only change their orientation tag, so the picture itself is never recompressed. */
    private fun rotateJpeg(file: File): RotationResult = try {
        val exif = ExifInterface(file)
        val current = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientationAfterClockwiseTurn(current).toString())
        exif.saveAttributes()
        RotationResult.SAVED
    } catch (error: IOException) {
        RotationResult.FAILED
    } catch (error: SecurityException) {
        RotationResult.FAILED
    }

    /**
     * The EXIF orientation a quarter turn clockwise from [current]. A missing or undefined (0) tag means
     * the picture is shown as stored, so it turns to 90 degrees; ExifInterface.rotate() would write 0 back
     * and the picture would never turn.
     */
    fun orientationAfterClockwiseTurn(current: Int): Int {
        val plain = intArrayOf(
            ExifInterface.ORIENTATION_NORMAL,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_ROTATE_270,
        )
        val mirrored = intArrayOf(
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
            ExifInterface.ORIENTATION_TRANSPOSE,
        )
        plain.indexOf(current).takeIf { it >= 0 }?.let { return plain[(it + 1) % 4] }
        mirrored.indexOf(current).takeIf { it >= 0 }?.let { return mirrored[(it + 1) % 4] }
        return ExifInterface.ORIENTATION_ROTATE_90
    }

    private fun reencode(file: File, format: Bitmap.CompressFormat): RotationResult {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return RotationResult.FAILED
        if (bounds.outWidth.toLong() * bounds.outHeight > MAX_REENCODE_PIXELS) return RotationResult.VIEW_ONLY
        val temp = File(file.parentFile, ".${file.name}.rotating")
        var source: Bitmap? = null
        var rotated: Bitmap? = null
        return try {
            val decoded = BitmapFactory.decodeFile(file.path) ?: return RotationResult.FAILED
            source = decoded
            val turned = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(90f) }, true)
            rotated = turned
            val written = FileOutputStream(temp).use { output ->
                turned.compress(format, 100, output).also { if (it) output.fd.sync() }
            }
            if (!written) return RotationResult.FAILED
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
            }
            RotationResult.SAVED
        } catch (error: IOException) {
            RotationResult.FAILED
        } catch (error: SecurityException) {
            RotationResult.FAILED
        } catch (error: OutOfMemoryError) {
            RotationResult.VIEW_ONLY
        } finally {
            if (rotated !== source) rotated?.recycle()
            source?.recycle()
            if (temp.exists()) temp.delete()
        }
    }

    /** Animated WebP would lose its frames on re-encode. The VP8X header flags animation at bit 1 of byte 20. */
    private fun isAnimatedWebp(file: File): Boolean = try {
        val header = ByteArray(21)
        val read = file.inputStream().use { it.read(header) }
        read == 21 && String(header, 12, 4, Charsets.US_ASCII) == "VP8X" && (header[20].toInt() and 0x02) != 0
    } catch (error: IOException) {
        true
    }
}

/** Reads the rows for the details sheet. Runs on a background thread. */
internal object MediaDetailsReader {
    fun read(file: File): List<MediaDetail> {
        val rows = mutableListOf<MediaDetail>()
        fun add(@StringRes label: Int, value: String?) {
            if (!value.isNullOrBlank()) rows += MediaDetail(label, value)
        }
        add(DesignSystemR.string.media_detail_name, file.name)
        add(DesignSystemR.string.media_detail_folder, file.parent)
        add(DesignSystemR.string.media_detail_size, MediaDetailText.size(file.length()))
        add(DesignSystemR.string.media_detail_modified, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(file.lastModified())))
        if (MediaFiles.isVideo(file.name)) readVideo(file, ::add) else readImage(file, ::add)
        return rows
    }

    private fun readImage(file: File, add: (Int, String?) -> Unit) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        bounds.outMimeType?.let { add(DesignSystemR.string.media_detail_type, it) }
        val exif = try {
            ExifInterface(file)
        } catch (error: IOException) {
            null
        } catch (error: SecurityException) {
            null
        }
        val turned = exif?.rotationDegrees == 90 || exif?.rotationDegrees == 270
        val width = bounds.outWidth.takeIf { it > 0 } ?: exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0) ?: 0
        val height = bounds.outHeight.takeIf { it > 0 } ?: exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0) ?: 0
        add(DesignSystemR.string.media_detail_dimensions, if (turned) MediaDetailText.dimensions(height, width) else MediaDetailText.dimensions(width, height))
        if (exif == null) return
        add(DesignSystemR.string.media_detail_taken, MediaDetailText.exifDate(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)))
        add(DesignSystemR.string.media_detail_camera, MediaDetailText.camera(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)))
        add(DesignSystemR.string.media_detail_lens, exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim())
        add(DesignSystemR.string.media_detail_exposure, MediaDetailText.exposure(exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)))
        add(DesignSystemR.string.media_detail_aperture, MediaDetailText.aperture(exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)))
        exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { add(DesignSystemR.string.media_detail_iso, it.toString()) }
        add(DesignSystemR.string.media_detail_focal_length, MediaDetailText.focalLength(exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)))
        exif.latLong?.let { (latitude, longitude) -> add(DesignSystemR.string.media_detail_location, MediaDetailText.coordinates(latitude, longitude)) }
    }

    private fun readVideo(file: File, add: (Int, String?) -> Unit) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            fun value(key: Int) = retriever.extractMetadata(key)
            add(DesignSystemR.string.media_detail_type, value(MediaMetadataRetriever.METADATA_KEY_MIMETYPE))
            value(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { add(DesignSystemR.string.media_detail_duration, MediaDetailText.duration(it)) }
            val width = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            add(DesignSystemR.string.media_detail_dimensions, if (rotation == 90 || rotation == 270) MediaDetailText.dimensions(height, width) else MediaDetailText.dimensions(width, height))
            value(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { add(DesignSystemR.string.media_detail_bitrate, MediaDetailText.bitrate(it)) }
            add(DesignSystemR.string.media_detail_taken, value(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::videoDate))
            MediaDetailText.iso6709(value(MediaMetadataRetriever.METADATA_KEY_LOCATION))?.let { (latitude, longitude) ->
                add(DesignSystemR.string.media_detail_location, MediaDetailText.coordinates(latitude, longitude))
            }
        } catch (error: RuntimeException) {
            // MediaMetadataRetriever throws IllegalArgumentException or RuntimeException for files it can't open;
            // the file rows above still show.
        } finally {
            try {
                retriever.release()
            } catch (error: IOException) {
                // Nothing left to release.
            }
        }
    }

    /** Videos store "20240501T134510.000Z"; show "2024-05-01 13:45:10". */
    private fun videoDate(value: String): String {
        if (value.length < 15 || value[8] != 'T' || value.startsWith("1904")) return ""
        return "${value.substring(0, 4)}-${value.substring(4, 6)}-${value.substring(6, 8)} ${value.substring(9, 11)}:${value.substring(11, 13)}:${value.substring(13, 15)}"
    }
}

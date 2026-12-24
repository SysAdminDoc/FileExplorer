package com.explorer.fileexplorer.feature.editor

import com.explorer.fileexplorer.core.model.BuiltInViewers
import com.explorer.fileexplorer.core.model.FileItem
import com.explorer.fileexplorer.core.model.ViewerTarget
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaFilesTest {
    @Test
    fun galleryListsPhotosAndVideosInNaturalOrder() {
        val folder = Files.createTempDirectory("gallery").toFile()
        try {
            listOf("IMG_10.jpg", "IMG_2.JPG", "clip.mp4", "notes.txt", ".hidden.png", "IMG_1.heic", "Movie.srt").forEach {
                File(folder, it).writeText("x")
            }
            File(folder, "album.jpg").mkdir()

            val items = MediaFiles.galleryItems(File(folder, "IMG_2.JPG")).map(File::getName)

            assertEquals(listOf("clip.mp4", "IMG_1.heic", "IMG_2.JPG", "IMG_10.jpg"), items)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun hiddenFilesShowWhenTheOpenedFileIsHidden() {
        val folder = Files.createTempDirectory("gallery").toFile()
        try {
            listOf("a.png", ".b.png").forEach { File(folder, it).writeText("x") }

            assertEquals(listOf(".b.png", "a.png"), MediaFiles.galleryItems(File(folder, ".b.png")).map(File::getName))
            assertEquals(listOf("a.png"), MediaFiles.galleryItems(File(folder, "a.png")).map(File::getName))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun naturalOrderComparesNumbersByValue() {
        val sorted = listOf("b", "a10", "a2", "A1", "a02x", "a2x").sortedWith(MediaFiles.naturalOrder)
        assertEquals(listOf("A1", "a2", "a02x", "a2x", "a10", "b"), sorted)
    }

    @Test
    fun defaultSubtitleFollowsTheDeviceLanguageThenAnUntaggedFile() {
        val tagged = listOf(
            SidecarSubtitle("clip.de.vtt", SubtitleFormat.VTT, "de"),
            SidecarSubtitle("clip.en.srt", SubtitleFormat.SRT, "en"),
            SidecarSubtitle("clip.pt-BR.srt", SubtitleFormat.SRT, "pt-BR"),
        )
        val withUntagged = listOf(SidecarSubtitle("clip.srt", SubtitleFormat.SRT, null)) + tagged

        assertEquals(1, MediaFiles.defaultSubtitleIndex(tagged, "en"))
        assertEquals(2, MediaFiles.defaultSubtitleIndex(tagged, "pt"))
        assertEquals(0, MediaFiles.defaultSubtitleIndex(withUntagged, "fr"))
        assertEquals(0, MediaFiles.defaultSubtitleIndex(tagged, "fr"))
        assertEquals(-1, MediaFiles.defaultSubtitleIndex(emptyList(), "en"))
    }

    @Test
    fun sidecarSubtitlesMatchTheVideoNameAndReadTheLanguage() {
        val video = File("/videos/Movie.Night.mkv")
        val names = listOf(
            "Movie.Night.srt",
            "Movie.Night.en.srt",
            "Movie.Night.pt-BR.forced.vtt",
            "movie.night_de.ass",
            "Movie.Nightly.srt",
            "Other.srt",
            "Movie.Night.mkv",
            "Movie.Night.notes.txt",
        )

        val subtitles = MediaFiles.sidecarSubtitles(video, names)

        assertEquals(
            listOf(
                SidecarSubtitle("Movie.Night.srt", SubtitleFormat.SRT, null),
                SidecarSubtitle("Movie.Night.en.srt", SubtitleFormat.SRT, "en"),
                SidecarSubtitle("Movie.Night.pt-BR.forced.vtt", SubtitleFormat.VTT, "pt-BR"),
                SidecarSubtitle("movie.night_de.ass", SubtitleFormat.SSA, "de"),
            ),
            subtitles,
        )
    }

    @Test
    fun detailTextReadsLikeACameraWould() {
        assertEquals("1/250 s", MediaDetailText.exposure(0.004))
        assertEquals("2 s", MediaDetailText.exposure(2.0))
        assertEquals("f/1.8", MediaDetailText.aperture(1.8))
        assertEquals("f/2", MediaDetailText.aperture(2.0))
        assertEquals("26 mm", MediaDetailText.focalLength(26.0))
        assertEquals("Samsung SM-S901U", MediaDetailText.camera("Samsung", "SM-S901U"))
        assertEquals("Canon EOS R5", MediaDetailText.camera("Canon", "Canon EOS R5"))
        assertEquals("2024-05-01 13:45:10", MediaDetailText.exifDate("2024:05:01 13:45:10"))
        assertEquals("1:05", MediaDetailText.duration(65_000))
        assertEquals("1:01:01", MediaDetailText.duration(3_661_000))
        assertEquals("", MediaDetailText.dimensions(0, 10))
        assertEquals("999 B", MediaDetailText.size(999))
        assertEquals("2.40 MB", MediaDetailText.size(2_400_000))
        assertEquals("125 MB", MediaDetailText.size(125_000_000))
        assertEquals("12.0 Mbps", MediaDetailText.bitrate(12_000_000))
        assertEquals("640 kbps", MediaDetailText.bitrate(640_000))
        assertEquals("0.5x", MediaDetailText.speed(0.5f))
        assertEquals("1x", MediaDetailText.speed(1f))
        assertEquals("1.25x", MediaDetailText.speed(1.25f))
    }

    @Test
    fun tapsOpenTheBuiltInViewerForEveryFormatItReads() {
        fun target(name: String, path: String = "/storage/emulated/0/Download/$name", directory: Boolean = false) =
            BuiltInViewers.targetFor(FileItem(name = name, path = path, isDirectory = directory))

        assertEquals(BuiltInViewers.DOCUMENT_EXTENSIONS, PreviewDocumentType.extensions)
        PreviewDocumentType.extensions.forEach { assertEquals(ViewerTarget.DOCUMENT, target("file.${it.uppercase()}"), it) }
        listOf("IMG_1.JPG", "shot.png", "anim.gif", "photo.heic", "clip.mp4", "movie.MKV", "call.3gp").forEach {
            assertEquals(ViewerTarget.GALLERY, target(it), it)
        }
        assertEquals(ViewerTarget.EDITOR, target("app.ts"))
        assertEquals(ViewerTarget.EDITOR, target("notes.txt"))
        assertEquals(ViewerTarget.EXTERNAL, target("song.mp3"))
        assertEquals(ViewerTarget.EXTERNAL, target("photo.jpg", path = "content://media/external/images/1"))
        assertEquals(ViewerTarget.EXTERNAL, target("Camera.jpg", directory = true))
    }

    @Test
    fun videoLocationsParseIso6709() {
        assertEquals(37.4219 to -122.084, MediaDetailText.iso6709("+37.4219-122.0840/"))
        assertEquals(-33.8688 to 151.2093, MediaDetailText.iso6709("-33.8688+151.2093+012.000/"))
        assertNull(MediaDetailText.iso6709("not a place"))
        assertNull(MediaDetailText.iso6709("+97.0+010.0/"))
    }
}

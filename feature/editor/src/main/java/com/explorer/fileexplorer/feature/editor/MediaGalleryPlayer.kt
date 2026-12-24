package com.explorer.fileexplorer.feature.editor

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn as AndroidOptIn
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.util.Locale

/** One choice in the audio or subtitle menu. */
internal data class TrackOption(
    val group: Tracks.Group,
    val index: Int,
    val language: String?,
    val label: String?,
    val channels: Int,
    val selected: Boolean,
)

/**
 * The gallery's single video player and what the controls show. One player serves every video page;
 * the settled page loads its file into it.
 */
@Stable
internal class GalleryPlayerState(context: Context) : Player.Listener {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    var mediaId by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var subtitlesOff by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var firstFrameShown by mutableStateOf(false)
        private set

    init {
        player.addListener(this)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        this.isPlaying = isPlaying
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        ended = playbackState == Player.STATE_ENDED
        refresh()
    }

    override fun onTracksChanged(tracks: Tracks) {
        this.tracks = tracks
    }

    override fun onPlayerError(error: PlaybackException) {
        this.error = error.cause?.message ?: error.errorCodeName
    }

    override fun onRenderedFirstFrame() {
        firstFrameShown = true
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        speed = playbackParameters.speed
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        subtitlesOff = C.TRACK_TYPE_TEXT in parameters.disabledTrackTypes
    }

    fun refresh() {
        position = player.currentPosition.coerceAtLeast(0L)
        duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
    }

    @AndroidOptIn(UnstableApi::class)
    fun open(file: File, subtitles: List<SidecarSubtitle>) {
        val folder = file.parentFile
        val defaultSubtitle = MediaFiles.defaultSubtitleIndex(subtitles, Locale.getDefault().language)
        val item = MediaItem.Builder()
            .setUri(Uri.fromFile(file))
            .setMediaId(file.path)
            .setSubtitleConfigurations(
                subtitles.mapIndexed { index, subtitle ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(File(folder, subtitle.fileName)))
                        .setMimeType(subtitle.format.mimeType())
                        .setLanguage(subtitle.language)
                        .setLabel(subtitle.fileName)
                        .setSelectionFlags(if (index == defaultSubtitle) C.SELECTION_FLAG_DEFAULT else 0)
                        .build()
                },
            )
            .build()
        error = null
        firstFrameShown = false
        ended = false
        position = 0L
        duration = 0L
        mediaId = file.path
        player.setMediaItem(item)
        player.prepare()
        player.play()
    }

    fun clear() {
        if (mediaId == null && player.mediaItemCount == 0) return
        player.stop()
        player.clearMediaItems()
        mediaId = null
        error = null
        firstFrameShown = false
    }

    fun togglePlay() {
        when {
            player.isPlaying -> player.pause()
            ended -> {
                player.seekTo(0L)
                player.play()
            }
            else -> {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    fun pause() = player.pause()

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        position = positionMs
    }

    fun setPlaybackSpeed(value: Float) = player.setPlaybackSpeed(value)

    fun options(trackType: Int): List<TrackOption> = tracks.groups
        .filter { it.type == trackType }
        .flatMap { group ->
            (0 until group.length).filter(group::isTrackSupported).map { index ->
                val format = group.getTrackFormat(index)
                TrackOption(
                    group = group,
                    index = index,
                    language = format.language?.takeUnless { it == C.LANGUAGE_UNDETERMINED || it.isBlank() },
                    label = format.label?.takeUnless { it.isBlank() },
                    channels = format.channelCount,
                    selected = group.isTrackSelected(index),
                )
            }
        }

    fun select(option: TrackOption) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.group.type, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
            .build()
    }

    fun turnOffSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun release() {
        player.removeListener(this)
        player.release()
    }

    private fun SubtitleFormat.mimeType() = when (this) {
        SubtitleFormat.SRT -> MimeTypes.APPLICATION_SUBRIP
        SubtitleFormat.VTT -> MimeTypes.TEXT_VTT
        SubtitleFormat.SSA -> MimeTypes.TEXT_SSA
        SubtitleFormat.TTML -> MimeTypes.APPLICATION_TTML
    }
}

/** A readable name for a track: its own label, else its language, else nothing (the menu numbers it). */
internal fun TrackOption.displayName(locale: Locale = Locale.getDefault()): String? {
    val languageName = language?.let { Locale.forLanguageTag(it).getDisplayName(locale) }?.takeIf { it.isNotBlank() }
    return when {
        label != null && languageName != null && !label.contains(languageName, ignoreCase = true) -> "$label ($languageName)"
        label != null -> label
        else -> languageName
    }
}

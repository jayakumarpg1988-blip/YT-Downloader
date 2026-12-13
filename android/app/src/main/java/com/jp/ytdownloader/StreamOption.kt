package com.jp.ytdownloader

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo

/** One playable quality for the in-app preview: a video stream plus (usually) a separate audio stream. */
data class StreamOption(
    val height: Int,
    val label: String,
    val videoUrl: String,
    val audioUrl: String?,
    val headers: Map<String, String>,
)

object Streams {

    /** Every distinct resolution YouTube offers for this video, highest first (up to 8K). */
    fun fromInfo(info: VideoInfo): List<StreamOption> {
        val formats = info.formats ?: return emptyList()
        fun usable(f: VideoFormat) = !f.url.isNullOrBlank() &&
            !f.url!!.contains(".m3u8") && !f.url!!.contains("/manifest/")
        fun hasVideo(f: VideoFormat) = f.vcodec != null && f.vcodec != "none"
        fun hasAudio(f: VideoFormat) = f.acodec != null && f.acodec != "none"

        val bestAudio = formats
            .filter { usable(it) && hasAudio(it) && !hasVideo(it) }
            .maxWithOrNull(compareBy<VideoFormat>({ it.abr }, { it.tbr }, { if (it.ext == "m4a") 1 else 0 }))

        fun codecRank(f: VideoFormat): Int {
            val c = f.vcodec ?: ""
            return when {
                c.startsWith("avc1") -> 3   // H.264: plays on every phone
                c.startsWith("vp9") || c.startsWith("vp09") -> 2   // VP9: 1440p/4K/8K, most phones
                c.startsWith("av01") -> 1   // AV1: newest phones only
                else -> 0
            }
        }

        val options = mutableListOf<StreamOption>()
        if (bestAudio != null) {
            formats.filter { usable(it) && hasVideo(it) && !hasAudio(it) && it.height > 0 }
                .groupBy { it.height }
                .forEach { (height, list) ->
                    val best = list.maxWithOrNull(compareBy<VideoFormat>({ codecRank(it) }, { it.fps }, { it.tbr }))!!
                    options += StreamOption(
                        height = height,
                        label = label(height, best.fps),
                        videoUrl = best.url!!,
                        audioUrl = bestAudio.url,
                        headers = best.httpHeaders ?: info.httpHeaders ?: emptyMap(),
                    )
                }
        }
        // Fallback: formats that already contain both picture and sound (e.g. 360p).
        formats.filter { usable(it) && hasVideo(it) && hasAudio(it) && it.height > 0 }
            .filter { muxed -> options.none { it.height == muxed.height } }
            .groupBy { it.height }
            .forEach { (height, list) ->
                val best = list.maxBy { it.tbr }
                options += StreamOption(height, label(height, best.fps), best.url!!, null,
                    best.httpHeaders ?: info.httpHeaders ?: emptyMap())
            }
        return options.sortedByDescending { it.height }
    }

    private fun label(height: Int, fps: Int): String {
        val base = when {
            height >= 4320 -> "8K"
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            else -> "${height}p"
        }
        return if (fps > 30) "$base $fps" else base
    }

    @OptIn(UnstableApi::class)
    fun mediaSource(option: StreamOption): MediaSource {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(option.headers)
        option.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { http.setUserAgent(it.value) }
        val factory = ProgressiveMediaSource.Factory(http)
        val video = factory.createMediaSource(MediaItem.fromUri(option.videoUrl))
        val audioUrl = option.audioUrl ?: return video
        return MergingMediaSource(video, factory.createMediaSource(MediaItem.fromUri(audioUrl)))
    }
}

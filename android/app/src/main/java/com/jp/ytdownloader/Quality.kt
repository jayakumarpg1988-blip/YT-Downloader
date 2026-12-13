package com.jp.ytdownloader

/** The download choices shown in the app, mapped to yt-dlp format options. */
enum class Quality(
    val label: String,
    val hint: String,
    val audioOnly: Boolean = false,
    val maxHeight: Int? = null,
    val audioFormat: String? = null,
    val audioKbps: Int? = null,
) {
    BEST("Top quality", "The best the video has, up to 8K"),
    P2160("4K", "2160p MP4. Large file", maxHeight = 2160),
    P1440("2K", "1440p MP4", maxHeight = 1440),
    P1080("1080p", "Full HD MP4", maxHeight = 1080),
    P720("720p", "HD MP4. Good balance of quality and size", maxHeight = 720),
    P480("480p", "MP4. Small file", maxHeight = 480),
    P360("360p", "MP4. Smallest file", maxHeight = 360),
    MP3_320("MP3 320k", "Highest MP3 bitrate. Works everywhere", audioOnly = true, audioFormat = "mp3", audioKbps = 320),
    MP3_256("MP3 256k", "High quality MP3", audioOnly = true, audioFormat = "mp3", audioKbps = 256),
    MP3_192("MP3 192k", "Good quality MP3, smaller file", audioOnly = true, audioFormat = "mp3", audioKbps = 192),
    MP3_128("MP3 128k", "Smallest MP3", audioOnly = true, audioFormat = "mp3", audioKbps = 128),
    M4A_256("M4A 256k", "AAC audio at 256 kbps", audioOnly = true, audioFormat = "m4a", audioKbps = 256),
    M4A("M4A original", "YouTube's AAC audio as-is, no re-encoding", audioOnly = true, audioFormat = "m4a"),
    OPUS("Opus original", "YouTube's best audio as-is, no re-encoding", audioOnly = true, audioFormat = "opus");

    /** yt-dlp arguments that select the streams for this choice. */
    fun ytDlpArgs(): List<String> = when {
        audioOnly -> {
            // Pick the best source audio: AAC for M4A original (copied without re-encoding),
            // otherwise the best stream of any codec (usually Opus ~160 kbps).
            val source = when {
                this == M4A -> "ba[ext=m4a]/ba/b"
                audioFormat == "opus" -> "ba[acodec=opus]/ba/b"
                else -> "ba/b"
            }
            val args = mutableListOf("-f", source, "-x", "--audio-format", audioFormat ?: "mp3")
            args += listOf("--audio-quality", audioKbps?.let { "${it}K" } ?: "0")
            args
        }
        maxHeight != null && maxHeight > 1080 -> {
            // YouTube serves 1440p and 4K only as VP9/AV1, so take the highest stream up to this
            // height (any codec) and merge it with AAC audio into an MP4.
            val h = maxHeight
            listOf(
                "-f", "bv*[height<=$h]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b",
                "-S", "res:$h,fps",
                "--merge-output-format", "mp4",
            )
        }
        maxHeight != null -> {
            val h = maxHeight
            listOf(
                "-f",
                "bv*[height<=$h][ext=mp4]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b",
                "--merge-output-format", "mp4",
            )
        }
        // Top quality: highest resolution, then frame rate, then bitrate, whatever the codec.
        else -> listOf(
            "-f", "bv*+ba[ext=m4a]/bv*+ba/b",
            "-S", "res,fps,vbr",
            "--merge-output-format", "mp4",
        )
    }

    companion object {
        val video = entries.filter { !it.audioOnly }
        val audio = entries.filter { it.audioOnly }
    }
}

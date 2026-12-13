package com.jp.ytdownloader

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class VideoDetails(
    val title: String,
    val uploader: String?,
    val durationSec: Int,
    val thumbnail: String?,
    /** Playable qualities for the in-app preview, highest first. */
    val streams: List<StreamOption> = emptyList(),
)

sealed interface Status {
    data object Preparing : Status
    data object Idle : Status
    data object FetchingInfo : Status
    data class Downloading(val percent: Float, val etaSec: Long, val line: String) : Status
    data object Saving : Status
    data class Done(val message: String, val file: SavedFile? = null) : Status
    data class Error(val message: String) : Status
}

class DownloadViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var url by mutableStateOf("")
        private set
    /** 4K is pre-selected every time the app opens. */
    var quality by mutableStateOf(Quality.P2160)
        private set
    var details by mutableStateOf<VideoDetails?>(null)
        private set
    /** Screen-only state (engine start-up, looking up a video). */
    private var localStatus by mutableStateOf<Status>(Status.Preparing)

    /** What the screen shows: a running or just-finished download wins over local state. */
    val status: Status
        get() = DownloadEngine.status ?: localStatus
    var engineVersion by mutableStateOf<String?>(null)
        private set

    /** The folder the user picked, or null for the default Downloads/YTDownloader. */
    var saveFolder by mutableStateOf(prefs.getString("folder", null)?.let { Uri.parse(it) })
        private set
    val saveFolderLabel: String
        get() = saveFolder?.let { MediaSaver.folderLabel(it) } ?: MediaSaver.DEFAULT_LABEL

    /** Whether the user has signed in to YouTube in the app (fixes "confirm you're not a bot"). */
    var signedIn by mutableStateOf(YouTubeCookies.isSignedIn(app))
        private set

    fun refreshSignIn() {
        signedIn = YouTubeCookies.isSignedIn(getApplication())
    }

    fun signOut() {
        YouTubeCookies.signOut(getApplication())
        signedIn = false
    }

    private var ready = false
    private var job: Job? = null
    private var pendingInfoFetch = false

    init {
        // Forget a picked folder whose permission was lost (e.g. folder deleted, app data cleared).
        saveFolder?.let { uri ->
            val stillAllowed = app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            if (!stillAllowed) resetSaveFolder()
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ctx = getApplication<Application>()
                YoutubeDL.getInstance().init(ctx)
                FFmpeg.getInstance().init(ctx)
                ready = true
                updateStatus(Status.Idle)
                if (pendingInfoFetch) fetchInfo()
                // YouTube changes often; keep the yt-dlp engine current in the background.
                runCatching { YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE) }
                engineVersion = runCatching { YoutubeDL.getInstance().version(ctx) }.getOrNull()
            } catch (e: Exception) {
                updateStatus(Status.Error("Could not start the download engine: ${e.message}"))
            }
        }
    }

    val busy: Boolean
        get() = status is Status.FetchingInfo || status is Status.Downloading ||
            status is Status.Saving || status is Status.Preparing

    fun onUrlChanged(value: String) {
        url = value
        details = null
        DownloadEngine.clear()
        if (localStatus is Status.Done || localStatus is Status.Error) localStatus = Status.Idle
    }

    fun clearUrl() = onUrlChanged("")

    /** Accepts pasted or shared text (which may have extra words around the link) and looks the video up. */
    fun onSharedText(text: String) {
        onUrlChanged(extractUrl(text) ?: text.trim())
        if (url.startsWith("http")) {
            if (ready) fetchInfo() else pendingInfoFetch = true
        }
    }

    fun selectQuality(q: Quality) {
        quality = q
    }

    fun chooseSaveFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags) }
        saveFolder = uri
        prefs.edit().putString("folder", uri.toString()).apply()
    }

    fun resetSaveFolder() {
        saveFolder?.let { old ->
            runCatching {
                getApplication<Application>().contentResolver.releasePersistableUriPermission(
                    old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        saveFolder = null
        prefs.edit().remove("folder").apply()
    }

    fun fetchInfo() {
        pendingInfoFetch = false
        val link = url.trim()
        if (!validate(link)) return
        job = viewModelScope.launch(Dispatchers.IO) {
            updateStatus(Status.FetchingInfo)
            try {
                val req = YoutubeDLRequest(link).addOption("--no-playlist")
                    .addCommands(YouTubeCookies.args(getApplication()))
                val info = YoutubeDL.getInstance().getInfo(req)
                val streams = runCatching { Streams.fromInfo(info) }.getOrDefault(emptyList())
                details = VideoDetails(info.title ?: "Untitled", info.uploader, info.duration, info.thumbnail, streams)
                updateStatus(Status.Idle)
            } catch (e: Exception) {
                updateStatus(Status.Error(friendly(e)))
            }
        }
    }

    fun download() {
        val link = url.trim()
        if (!validate(link)) return
        if (DownloadEngine.active) {
            localStatus = Status.Error("A download is already running. Wait for it to finish or cancel it.")
            return
        }
        DownloadEngine.start(getApplication(), link, quality, saveFolder, details?.title)
    }

    fun cancel() {
        DownloadEngine.cancel()
        if (localStatus !is Status.Done) localStatus = Status.Idle
    }

    fun dismissStatus() {
        DownloadEngine.clear()
        if (localStatus is Status.Done || localStatus is Status.Error) localStatus = Status.Idle
    }

    fun updateEngine() {
        if (!ready) return
        viewModelScope.launch(Dispatchers.IO) {
            updateStatus(Status.FetchingInfo)
            try {
                val ctx = getApplication<Application>()
                val result = YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
                engineVersion = YoutubeDL.getInstance().version(ctx)
                updateStatus(
                    if (result == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) Status.Done("Download engine is already up to date")
                    else Status.Done("Download engine updated to $engineVersion")
                )
            } catch (e: Exception) {
                updateStatus(Status.Error("Update failed: ${e.message}"))
            }
        }
    }

    private fun validate(link: String): Boolean {
        if (!ready) return false
        if (link.isBlank()) {
            localStatus = Status.Error("Paste a YouTube link first")
            return false
        }
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            localStatus = Status.Error("That doesn't look like a link")
            return false
        }
        return true
    }

    // Compose state can be written from any thread; the UI picks it up on the next frame.
    private fun updateStatus(s: Status) {
        localStatus = s
    }

    private fun friendly(e: Exception): String = DownloadEngine.friendly(e)

    companion object {
        private val URL_REGEX = Regex("""https?://\S+""")
        fun extractUrl(text: String): String? = URL_REGEX.find(text)?.value
    }
}

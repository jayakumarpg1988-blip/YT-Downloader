package com.jp.ytdownloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * Runs downloads outside the screen's lifetime, so they keep going when the app is closed.
 * [DownloadService] keeps the app alive and shows the progress notification while one runs.
 */
object DownloadEngine {

    /** The current download's state, or null when nothing is running or waiting to be seen. */
    var status by mutableStateOf<Status?>(null)
        private set

    /** Title of the video being downloaded, for the notification. */
    var title by mutableStateOf<String?>(null)
        private set

    val active: Boolean get() = status is Status.Downloading || status is Status.Saving

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processId: String? = null
    @Volatile private var cancelled = false

    fun start(context: Context, url: String, quality: Quality, folder: Uri?, videoTitle: String?) {
        if (active) return
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        processId = id
        cancelled = false
        title = videoTitle
        status = Status.Downloading(0f, -1, "Starting…")
        ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))

        scope.launch {
            val dir = File(File(app.cacheDir, "downloads"), id).apply { mkdirs() }
            try {
                val req = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("-o", "${dir.absolutePath}/%(title).150B.%(ext)s")
                    addCommands(quality.ytDlpArgs())
                    addCommands(YouTubeCookies.args(app))
                }
                YoutubeDL.getInstance().execute(req, id) { progress, eta, line ->
                    if (!cancelled) status = Status.Downloading(progress.coerceIn(0f, 100f), eta, line)
                }
                if (cancelled) throw YoutubeDL.CanceledException()
                val file = dir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.maxByOrNull { it.length() }
                    ?: throw IllegalStateException("Download finished but no file was produced")
                if (title == null) title = file.nameWithoutExtension
                status = Status.Saving
                val saved = if (folder != null) MediaSaver.saveToFolder(app, folder, file)
                else MediaSaver.saveToDownloads(app, file)
                status = Status.Done("Saved to ${saved.location}", saved)
            } catch (e: Exception) {
                status = if (cancelled || e is YoutubeDL.CanceledException) null else Status.Error(friendly(e))
            } finally {
                dir.deleteRecursively()
                processId = null
            }
        }
    }

    fun cancel() {
        cancelled = true
        processId?.let { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
        status = null
    }

    /** Hides a finished result (Done/Error) once the user has seen it. */
    fun clear() {
        if (!active) status = null
    }

    fun friendly(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        val errorLine = msg.lines().lastOrNull { it.contains("ERROR") } ?: msg.lines().firstOrNull() ?: msg
        return errorLine.removePrefix("ERROR:").trim().take(300)
    }
}

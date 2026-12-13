@file:OptIn(ExperimentalLayoutApi::class)

package com.jp.ytdownloader

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage

private val BrandRed = Color(0xFFE53935)
private val BrandDark = Color(0xFFB71C1C)
private val SuccessGreen = Color(0xFF2E7D32)

class MainActivity : ComponentActivity() {

    private val vm: DownloadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // White status-bar icons on the red header.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFFFF8A80), secondary = Color(0xFFB0BEC5))
                else lightColorScheme(primary = BrandRed, secondary = Color(0xFF455A64))
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { DownloaderScreen(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.onSharedText(it) }
        }
    }
}

@Composable
fun DownloaderScreen(vm: DownloadViewModel) {
    val context = LocalContext.current
    val status = vm.status

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.download()
        else Toast.makeText(context, "Storage permission is needed to save to Downloads", Toast.LENGTH_LONG).show()
    }
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.refreshSignIn()
        if (vm.signedIn) {
            Toast.makeText(context, "Signed in to YouTube", Toast.LENGTH_SHORT).show()
            vm.dismissStatus()
            if (result.resultCode == android.app.Activity.RESULT_OK && vm.url.isNotBlank() && vm.details == null) vm.fetchInfo()
        }
    }
    fun openLogin() = loginLauncher.launch(Intent(context, LoginActivity::class.java))

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseSaveFolder(uri)
    }

    // Android 13+: ask once to show the progress notification. The download runs either way.
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.download()
    }

    fun startDownload() {
        val needsStorage = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && vm.saveFolder == null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        val needsNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        when {
            needsStorage -> permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            needsNotifications -> notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> vm.download()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        Header()

        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Link
            Section(step = "1", title = "Video link") {
                OutlinedTextField(
                    value = vm.url,
                    onValueChange = vm::onUrlChanged,
                    placeholder = { Text("https://youtu.be/…") },
                    singleLine = true,
                    enabled = !vm.busy,
                    shape = RoundedCornerShape(14.dp),
                    trailingIcon = {
                        if (vm.url.isNotEmpty() && !vm.busy) {
                            IconButton(onClick = vm::clearUrl) { Icon(Icons.Filled.Clear, "Clear link") }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.fetchInfo() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        enabled = !vm.busy,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (text.isNullOrBlank()) {
                                Toast.makeText(context, "Clipboard is empty. Copy a YouTube link first.", Toast.LENGTH_SHORT).show()
                            } else vm.onSharedText(text)
                        }
                    ) { Text("📋  Paste link") }
                    if (vm.details == null) {
                        OutlinedButton(enabled = !vm.busy && vm.url.isNotBlank(), onClick = vm::fetchInfo) {
                            Text("Preview")
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Tip: in the YouTube app tap Share, then pick YT Downloader.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Preview
            if (status is Status.FetchingInfo && vm.details == null && vm.url.isNotBlank()) {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(14.dp))
                        Text("Looking up the video…")
                    }
                }
            }
            vm.details?.let { VideoPreview(it) }

            // 2. Format
            Section(step = "2", title = "Format & quality") {
                QualityPicker(selected = vm.quality, enabled = !vm.busy, onSelect = vm::selectQuality)
            }

            // 3. Location
            Section(step = "3", title = "Save to") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📁", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(vm.saveFolderLabel, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (vm.saveFolder == null) "Default folder" else "Your chosen folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(enabled = !vm.busy, onClick = { folderPicker.launch(vm.saveFolder) }) { Text("Change") }
                }
                if (vm.saveFolder != null) {
                    TextButton(enabled = !vm.busy, onClick = vm::resetSaveFolder) { Text("Use default (${MediaSaver.DEFAULT_LABEL})") }
                }
            }

            // Action + status
            if (status is Status.Downloading || status is Status.Saving) {
                ProgressCard(status, onCancel = vm::cancel)
            } else {
                Button(
                    onClick = { startDownload() },
                    enabled = !vm.busy && vm.url.isNotBlank(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandRed, contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                ) {
                    Text(
                        if (vm.quality.audioOnly) "⬇  Download audio" else "⬇  Download video",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            when (status) {
                is Status.Done -> ResultCard(status, onDismiss = vm::dismissStatus)
                is Status.Error -> ErrorCard(
                    status.message,
                    onDismiss = vm::dismissStatus,
                    onSignIn = if (status.message.contains("not a bot", ignoreCase = true) ||
                        status.message.contains("Sign in", ignoreCase = true)
                    ) ({ openLogin() }) else null
                )
                Status.Preparing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Getting ready (the first launch takes a few seconds)…", style = MaterialTheme.typography.bodyMedium)
                }
                else -> {}
            }

            // YouTube account
            Section(step = "4", title = "YouTube account (optional)") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vm.signedIn) "✅" else "👤", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (vm.signedIn) "Signed in" else "Not signed in",
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            if (vm.signedIn) "Downloads use your YouTube sign-in."
                            else "Sign in if YouTube says \"confirm you're not a bot\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (vm.signedIn) TextButton(enabled = !vm.busy, onClick = vm::signOut) { Text("Sign out") }
                    else TextButton(enabled = !vm.busy, onClick = { openLogin() }) { Text("Sign in") }
                }
            }

            // Footer
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Download engine: yt-dlp ${vm.engineVersion ?: "…"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = !vm.busy, onClick = vm::updateEngine) {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Update")
                }
            }
            Text(
                "Only download videos you own or have permission to save.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Header() {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(Brush.linearGradient(listOf(BrandRed, BrandDark)))
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 22.dp)
    ) {
        Column {
            Text("▶ YT Downloader", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Save videos and music to your phone in up to 8K",
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun Section(step: String, title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) { Text(step, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun VideoPreview(d: VideoDetails) {
    var playing by remember(d) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(3.dp)) {
        Column {
            if (playing && d.streams.isNotEmpty()) {
                PreviewPlayer(d.streams)
            } else {
                Box(Modifier.clickable(enabled = d.streams.isNotEmpty()) { playing = true }) {
                    AsyncImage(
                        model = d.thumbnail,
                        contentDescription = "Video thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .background(Color.Black)
                    )
                    if (d.streams.isNotEmpty()) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(64.dp)
                                .clip(RoundedCornerShape(50))
                                .background(BrandRed.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) { Text("▶", color = Color.White, fontSize = 28.sp) }
                        Text(
                            "Watch up to ${d.streams.first().label}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.75f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    formatDuration(d.durationSec)?.let {
                        Text(
                            it,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.75f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Column(Modifier.padding(14.dp)) {
                Text(d.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                d.uploader?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun QualityPicker(selected: Quality, enabled: Boolean, onSelect: (Quality) -> Unit) {
    var tab by remember { mutableIntStateOf(if (selected.audioOnly) 1 else 0) }
    TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
        Tab(selected = tab == 0, enabled = enabled, onClick = {
            tab = 0
            if (selected.audioOnly) onSelect(Quality.P2160)
        }, text = { Text("🎬  Video") })
        Tab(selected = tab == 1, enabled = enabled, onClick = {
            tab = 1
            if (!selected.audioOnly) onSelect(Quality.MP3_320)
        }, text = { Text("🎵  Audio") })
    }
    Spacer(Modifier.height(12.dp))
    val options = if (tab == 0) Quality.video else Quality.audio
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { q ->
            FilterChip(
                selected = q == selected,
                enabled = enabled,
                onClick = { onSelect(q) },
                label = { Text(q.label) },
                leadingIcon = if (q == selected) {
                    { Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }
                } else null,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                )
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        selected.hint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ProgressCard(status: Status, onCancel: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (status is Status.Downloading) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${status.percent.toInt()}%", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    val eta = formatDuration(status.etaSec.toInt())
                    Text(
                        if (eta != null) "about $eta left" else "Downloading…",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
                if (status.percent > 0f) {
                    LinearProgressIndicator(
                        progress = { status.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                }
                Text(
                    status.line.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text("Saving the file…", fontWeight = FontWeight.Medium)
                LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
            }
            Text(
                "You can leave the app. The download keeps going in the background and shows in your notifications.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

@Composable
private fun ResultCard(status: Status.Done, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val file = status.file
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = SuccessGreen.copy(alpha = 0.12f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (file != null) "✅  Download complete" else "✅  Done",
                fontWeight = FontWeight.Bold,
                color = SuccessGreen
            )
            Spacer(Modifier.height(4.dp))
            Text(status.message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val uri = file?.uri
                if (file != null && uri != null) {
                    Button(onClick = {
                        val view = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, file.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        try {
                            context.startActivity(Intent.createChooser(view, "Open with"))
                        } catch (e: ActivityNotFoundException) {
                            Toast.makeText(context, "No app found to open this file", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("▶  Open") }
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType(file.mime)
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(send, "Share"))
                    }) {
                        Icon(Icons.Filled.Share, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                }
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String, onDismiss: () -> Unit, onSignIn: (() -> Unit)? = null) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("⚠️  Something went wrong", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.height(4.dp))
            Text(
                if (onSignIn != null) "YouTube wants you to sign in. Tap \"Sign in to YouTube\", log in once, and try again."
                else "If downloads keep failing, tap Update at the bottom to refresh the download engine.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSignIn != null) Button(onClick = onSignIn) { Text("Sign in to YouTube") }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

private fun formatDuration(totalSec: Int): String? {
    if (totalSec <= 0) return null
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

package com.jp.ytdownloader

import android.content.Intent
import android.os.Build
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Full-screen landscape playback of the quality chosen in the preview. */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val videoUrl = intent.getStringExtra(EXTRA_VIDEO) ?: return finish()
        @Suppress("UNCHECKED_CAST", "DEPRECATION")
        val headers = (intent.getSerializableExtra(EXTRA_HEADERS) as? HashMap<String, String>) ?: hashMapOf()
        val option = StreamOption(0, "", videoUrl, intent.getStringExtra(EXTRA_AUDIO), headers)
        val start = savedInstanceState?.getLong(EXTRA_POSITION) ?: intent.getLongExtra(EXTRA_POSITION, 0L)

        val exo = ExoPlayer.Builder(this).build().also { player = it }
        val view = PlayerView(this).apply {
            this.player = exo
            keepScreenOn = true
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        val density = resources.displayMetrics.density
        // "Exit full screen" button in the top-left corner; it shows and hides with the player controls.
        val exit = TextView(this).apply {
            text = "✕  Exit full screen"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 15f
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(0xB3000000.toInt())
                cornerRadius = 20 * density
            }
            isClickable = true
            setOnClickListener { finish() }
        }
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            exit.visibility = visibility
        })
        // The player's own full-screen icon also exits.
        view.setFullscreenButtonClickListener { finish() }
        val root = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(exit, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START
            ).apply { setMargins((16 * density).toInt(), (16 * density).toInt(), 0, 0) })
        }
        setContentView(root)
        hideSystemBars(root)

        exo.setMediaSource(Streams.mediaSource(option), start)
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun hideSystemBars(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            view.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    /** Hands the current position back to the preview so it resumes from the same spot. */
    override fun finish() {
        player?.let { setResult(RESULT_OK, Intent().putExtra(EXTRA_POSITION, it.currentPosition)) }
        super.finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong(EXTRA_POSITION, it.currentPosition) }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO = "video"
        const val EXTRA_AUDIO = "audio"
        const val EXTRA_HEADERS = "headers"
        const val EXTRA_POSITION = "position"
    }
}
